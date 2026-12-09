package com.christian.copiloto

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Watches the notification shade for new WhatsApp and SMS messages
 * and saves them in MessageStore. Nothing is read aloud here; that only
 * happens when you ask ("read my messages").
 */
class MessageListenerService : NotificationListenerService() {

    companion object {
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
    }

    override fun onListenerDisconnected() {
        instance = null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val appName = SUPPORTED_APPS[sbn.packageName] ?: return
        val n = sbn.notification

        // WhatsApp posts a "summary" notification for groups of chats; skip it.
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return

        val extras = n.extras
        val sender = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: return
        val text = latestMessageText(n) ?: return

        // Ignore WhatsApp's "checking for new messages" style notices.
        if (text.isBlank() || sender == appName) return

        val conversationId = sbn.packageName + "|" + (n.shortcutId ?: sender)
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

    /** Messaging apps keep the newest line at the end of EXTRA_MESSAGES. */
    private fun latestMessageText(n: Notification): String? {
        val messages = n.extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        val last = messages?.lastOrNull() as? android.os.Bundle
        val fromMessages = last?.getCharSequence("text")?.toString()
        return fromMessages ?: n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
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
