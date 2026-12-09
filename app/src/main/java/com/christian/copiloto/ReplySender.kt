/*
 * Reply logic adapted from Watomatic (NotificationService.sendActualReply),
 * Copyright (C) Watomatic contributors, https://github.com/adeekshith/watomatic
 *
 * This program is free software: you can redistribute it and/or modify it under
 * the terms of the GNU General Public License as published by the Free Software
 * Foundation, either version 3 of the License, or (at your option) any later version.
 * See the LICENSE file in the project root.
 */
package com.christian.copiloto

import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Log

/** Sends a reply through the message's own notification "Reply" button. */
object ReplySender {
    private const val TAG = "ReplySender"

    /** Replies sent in the last few minutes, so we don't read them back as new messages. */
    private val recent = ArrayDeque<Pair<String, Long>>()

    @Synchronized
    fun wasJustSent(text: String): Boolean {
        val cutoff = System.currentTimeMillis() - 10 * 60_000
        while (recent.isNotEmpty() && recent.first().second < cutoff) recent.removeFirst()
        return recent.any { it.first.trim() == text.trim() }
    }

    @Synchronized
    private fun remember(text: String) {
        recent.addLast(text to System.currentTimeMillis())
        while (recent.size > 20) recent.removeFirst()
    }

    /** Returns null on success, or a short reason it failed. */
    fun send(context: Context, message: IncomingMessage, replyText: String): String? {
        val action = message.replyAction ?: return "this message has no reply button"
        val inputs = action.remoteInputs ?: return "no reply box"
        val input = inputs.firstOrNull { it.allowFreeFormInput } ?: return "no reply box"

        val fillIn = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        val results = Bundle().apply { putCharSequence(input.resultKey, replyText) }
        // Pass every input the app declared; some apps reject a partial set.
        RemoteInput.addResultsToIntent(inputs, fillIn, results)
        if (Build.VERSION.SDK_INT >= 28) {
            RemoteInput.setResultsSource(fillIn, RemoteInput.SOURCE_FREE_FORM_INPUT)
        }

        return try {
            remember(replyText)
            action.actionIntent.send(context, 0, fillIn)
            MessageListenerService.instance?.cancelNotification(message.key)
            null
        } catch (e: PendingIntent.CanceledException) {
            // The app replaced or dismissed that notification since we saw it.
            Log.e(TAG, "Reply failed: ${e.message}")
            "the message notification was gone"
        } catch (e: Exception) {
            Log.e(TAG, "Reply failed", e)
            e.message ?: "unknown error"
        }
    }
}
