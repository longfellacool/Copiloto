package com.christian.copiloto

import android.app.Notification

/** One unread conversation, as the app saw it in the notification shade. */
data class IncomingMessage(
    val key: String,              // notification key, used to dismiss it after replying
    val appName: String,          // "WhatsApp" or "Messages"
    val sender: String,
    val text: String,
    val replyAction: Notification.Action?, // null if this notification can't be replied to
    val receivedAt: Long = System.currentTimeMillis(),
)

/**
 * Holds unread messages in memory until you ask to hear them.
 * One entry per conversation: a newer message replaces the older one,
 * so you hear the latest thing each person said.
 */
object MessageStore {
    private val messages = LinkedHashMap<String, IncomingMessage>()

    @Synchronized
    fun put(conversationId: String, message: IncomingMessage) {
        messages.remove(conversationId)
        messages[conversationId] = message
    }

    @Synchronized
    fun removeByKey(key: String) {
        messages.entries.removeAll { it.value.key == key }
    }

    @Synchronized
    fun takeAll(): List<IncomingMessage> {
        val all = messages.values.toList()
        messages.clear()
        return all
    }

    @Synchronized
    fun count(): Int = messages.size
}
