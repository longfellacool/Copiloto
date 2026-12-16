package com.christian.copiloto

import android.app.Notification
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

/**
 * Watches the notification shade for new WhatsApp and SMS messages
 * and saves them in MessageStore. Nothing is read aloud here; that only
 * happens when you ask ("read my messages").
 */
class MessageListenerService : NotificationListenerService() {

    companion object {
        private const val TAG = "MessageListener"

        /** The running service, so we can dismiss a notification after replying. */
        @Volatile var instance: MessageListenerService? = null

        /** Package name -> name spoken aloud. Add more apps here. */
        val SUPPORTED_APPS = mapOf(
            "com.whatsapp" to "WhatsApp",
            "com.whatsapp.w4b" to "WhatsApp Business",
            "com.google.android.apps.messaging" to "Messages",
            "com.samsung.android.messaging" to "Messages",
        )

        /** Most lines read from one chat at once, so a long thread doesn't go on forever. */
        private const val MAX_LINES = 5
    }

    private val main = Handler(Looper.getMainLooper())
    private var rescanning = false

    /** Fallback reader for when Android won't start the background service: read only. */
    private var backupReader: VoiceAssistant? = null

    private val autoRead = Runnable {
        if (!MessageStore.hasUnannounced()) return@Runnable
        if (AssistantService.startAuto(this)) return@Runnable
        val r = backupReader ?: VoiceAssistant(this, { Log.i(TAG, it) }).also { backupReader = it }
        r.start(auto = true, canListen = false)
    }

    override fun onDestroy() {
        backupReader?.shutdown(); backupReader = null
        super.onDestroy()
    }

    override fun onListenerConnected() {
        instance = this
        rescan()
    }

    override fun onListenerDisconnected() {
        instance = null
    }

    /**
     * Picks up messages already sitting in the shade, e.g. ones that arrived
     * before the service started or while Android had it paused.
     */
    fun rescan() {
        rescanning = true
        try {
            activeNotifications?.forEach { onNotificationPosted(it) }
        } catch (e: Exception) {
            Log.w(TAG, "rescan failed: ${e.message}")
        } finally {
            rescanning = false
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val appName = SUPPORTED_APPS[sbn.packageName] ?: return
        val n = sbn.notification

        // WhatsApp posts a "summary" notification for groups of chats; skip it.
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return

        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return
        if (title == appName) return // "checking for new messages" etc.
        val conversationId = sbn.packageName + "|" + (n.shortcutId ?: title)

        // Everything they wrote since your last reply. After you reply,
        // WhatsApp/Messages re-post the chat with YOUR reply as the newest line,
        // so this comes back empty and nothing is read back to you.
        val lines = linesSinceMyLastReply(n).filter { it.text.isNotBlank() }
        if (lines.isEmpty()) return

        // Each line gets an id from its time and text, so a re-posted
        // notification isn't read twice but "ok" sent again tomorrow still is.
        val ids = lines.map { "$conversationId|${it.time}|${it.text}" }
        val fresh = MessageStore.unread(ids).toSet()
        val newLines = lines.filterIndexed { i, _ -> ids[i] in fresh }.takeLast(MAX_LINES)
        if (newLines.isEmpty()) return

        // In a group chat the title is the group name; say who wrote each line.
        val isGroup = newLines.any { it.sender != null && it.sender != title }
        val manySenders = newLines.map { it.sender }.distinct().size > 1
        val sender = when {
            isGroup && !manySenders -> "${newLines.last().sender} in $title"
            else -> title
        }
        val text = newLines.joinToString(". ") { line ->
            if (isGroup && manySenders && line.sender != null) "${line.sender}: ${line.text}" else line.text
        }

        MessageStore.put(
            conversationId,
            IncomingMessage(
                key = sbn.key,
                appName = appName,
                sender = sender,
                text = text,
                replyAction = findReplyAction(n),
                lineIds = ids.filter { it in fresh },
            )
        )

        // Real time: read it out as soon as it arrives. Waits a moment because
        // apps often post the same chat two or three times in a row.
        if (!rescanning && Prefs.autoRead(this)) {
            main.removeCallbacks(autoRead)
            main.postDelayed(autoRead, 2500)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        // If you read it on the phone, don't read it again in the car.
        if (sbn.packageName in SUPPORTED_APPS) MessageStore.removeByKey(sbn.key)
    }

    private class Line(val text: String, val sender: String?, val time: Long)

    /**
     * Messaging apps keep the chat lines, oldest first, in EXTRA_MESSAGES.
     * Returns the lines after your own most recent one.
     */
    private fun linesSinceMyLastReply(n: Notification): List<Line> {
        val bundles = n.extras.getParcelableArray(Notification.EXTRA_MESSAGES)?.mapNotNull { it as? Bundle }
        if (bundles.isNullOrEmpty()) {
            val text = n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim() ?: return emptyList()
            return listOf(Line(text, null, 0L))
        }
        val selfName = n.extras.getCharSequence(Notification.EXTRA_SELF_DISPLAY_NAME)?.toString()
        val all = bundles.mapNotNull { b ->
            val text = b.getCharSequence("text")?.toString()?.trim() ?: return@mapNotNull null
            // Messages from others carry a sender name or Person; yours usually don't.
            val person = if (android.os.Build.VERSION.SDK_INT >= 28)
                b.getParcelable<android.app.Person>("sender_person")?.name?.toString() else null
            val senderName = b.getCharSequence("sender")?.toString() ?: person
            // Only call it "yours" when we're sure: it's labelled as you, or it has
            // no sender AND it's a reply Copiloto just sent. Otherwise we'd risk
            // silently dropping real messages from apps that leave the sender out.
            val fromMe = (selfName != null && senderName == selfName) ||
                (senderName == null && ReplySender.wasJustSent(text))
            Line(text, senderName, b.getLong("time")) to fromMe
        }
        val lastMine = all.indexOfLast { it.second }
        return all.drop(lastMine + 1).map { it.first }
    }

    /** The "Reply" button: an action that accepts free-typed text. */
    private fun findReplyAction(n: Notification): Notification.Action? {
        val candidates = (n.actions?.toList() ?: emptyList()) +
            Notification.WearableExtender(n).actions
        return candidates.firstOrNull { action ->
            action.remoteInputs?.any { it.allowFreeFormInput } == true
        }
    }
}
