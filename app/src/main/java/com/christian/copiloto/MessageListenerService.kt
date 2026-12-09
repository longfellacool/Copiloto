package com.christian.copiloto

import android.app.Notification
import android.os.Bundle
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
        try {
            activeNotifications?.forEach { onNotificationPosted(it) }
        } catch (e: Exception) {
            Log.w(TAG, "rescan failed: ${e.message}")
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val appName = SUPPORTED_APPS[sbn.packageName] ?: return
        val n = sbn.notification

        // WhatsApp posts a "summary" notification for groups of chats; skip it.
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return

        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return
        val latest = latestMessage(n) ?: return

        // After you reply, WhatsApp/Messages re-post the chat with YOUR reply as
        // the newest line. Without this check Copiloto read your own reply back
        // to you as if it were a new message from them.
        if (latest.fromMe) return

        val text = latest.text.trim()
        if (text.isBlank() || title == appName) return // "checking for new messages" etc.

        // In a group chat the title is the group name; say who wrote it.
        val sender = when {
            latest.sender != null && latest.sender != title -> "${latest.sender} in $title"
            else -> title
        }

        val conversationId = sbn.packageName + "|" + (n.shortcutId ?: title)
        MessageStore.put(
            conversationId,
            IncomingMessage(
                key = sbn.key,
                appName = appName,
                sender = sender,
                text = text,
                replyAction = findReplyAction(n),
            )
        )
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        // If you read it on the phone, don't read it again in the car.
        if (sbn.packageName in SUPPORTED_APPS) MessageStore.removeByKey(sbn.key)
    }

    private class Latest(val text: String, val sender: String?, val fromMe: Boolean)

    /** Messaging apps keep the newest line at the end of EXTRA_MESSAGES. */
    private fun latestMessage(n: Notification): Latest? {
        val messages = n.extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        val last = messages?.lastOrNull() as? Bundle
        if (last != null) {
            val text = last.getCharSequence("text")?.toString() ?: return null
            // Messages from others carry a sender name or Person; yours usually don't.
            val person = if (android.os.Build.VERSION.SDK_INT >= 28)
                last.getParcelable<android.app.Person>("sender_person")?.name?.toString() else null
            val senderName = last.getCharSequence("sender")?.toString() ?: person
            val selfName = n.extras.getCharSequence(Notification.EXTRA_SELF_DISPLAY_NAME)?.toString()
            // Only call it "yours" when we're sure: it's labelled as you, or it has
            // no sender AND it's a reply Copiloto just sent. Otherwise we'd risk
            // silently dropping real messages from apps that leave the sender out.
            val fromMe = (selfName != null && senderName == selfName) ||
                (senderName == null && ReplySender.wasJustSent(text))
            return Latest(text, senderName, fromMe)
        }
        val text = n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: return null
        return Latest(text, null, fromMe = false)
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
