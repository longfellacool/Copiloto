package com.christian.copiloto

import android.app.Notification

/** One unread conversation, as the app saw it in the notification shade. */
data class IncomingMessage(
    val key: String,              // notification key, used to dismiss it after replying
    val appName: String,          // "WhatsApp" or "Messages"
    val sender: String,
    val text: String,
    val replyAction: Notification.Action?, // null if this notification can't be replied to
    val lineIds: List<String> = emptyList(), // one id per chat line, so each is read only once
    val announced: Boolean = false, // read out automatically, but not answered yet
    val receivedAt: Long = System.currentTimeMillis(),
)

/**
 * Holds unread messages in memory until you ask to hear them.
 * One entry per conversation. If someone sent three texts in a row you hear
 * all three (it used to read only the last one), and each line is read once.
 */
object MessageStore {
    private val messages = LinkedHashMap<String, IncomingMessage>()

    /** Chat lines already read aloud, so a rescan of the shade doesn't repeat them. */
    private val alreadyRead = LinkedHashSet<String>()

    /** Keeps only the line ids that haven't been read aloud yet. */
    @Synchronized
    fun unread(lineIds: List<String>): List<String> = lineIds.filter { it !in alreadyRead }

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
    fun takeAll(): List<IncomingMessage> = take(onlyNew = false, keep = false)

    /**
     * Messages to read now.
     *  onlyNew: skip ones already announced automatically.
     *  keep:    leave them waiting (marked announced) so you can still answer
     *           them later by opening Copiloto, e.g. when the mic isn't allowed.
     */
    @Synchronized
    fun take(onlyNew: Boolean, keep: Boolean): List<IncomingMessage> {
        val picked = messages.filterValues { !onlyNew || !it.announced }
        if (keep) {
            picked.forEach { (id, m) -> messages[id] = m.copy(announced = true) }
        } else {
            picked.forEach { (id, m) -> alreadyRead += m.lineIds; messages.remove(id) }
            while (alreadyRead.size > 1000) alreadyRead.remove(alreadyRead.first())
        }
        return picked.values.toList()
    }

    @Synchronized
    fun count(): Int = messages.size

    @Synchronized
    fun hasUnannounced(): Boolean = messages.values.any { !it.announced }
}
