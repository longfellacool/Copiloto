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
import android.os.Bundle
import android.util.Log

/** Sends a reply through the message's own notification "Reply" button. */
object ReplySender {
    private const val TAG = "ReplySender"

    /** Returns true if the reply was handed to WhatsApp / Messages. */
    fun send(context: Context, message: IncomingMessage, replyText: String): Boolean {
        val action = message.replyAction ?: return false
        val input = action.remoteInputs?.firstOrNull { it.allowFreeFormInput } ?: return false

        val fillIn = Intent().addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        val results = Bundle().apply { putCharSequence(input.resultKey, replyText) }
        RemoteInput.addResultsToIntent(arrayOf(input), fillIn, results)

        return try {
            action.actionIntent.send(context, 0, fillIn)
            MessageListenerService.instance?.cancelNotification(message.key)
            true
        } catch (e: PendingIntent.CanceledException) {
            // Happens if the notification was dismissed or the app updated it.
            Log.e(TAG, "Reply failed: ${e.message}")
            false
        }
    }
}
