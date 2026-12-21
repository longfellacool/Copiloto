package com.christian.copiloto

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/**
 * Runs the voice loop as a foreground service, the way car apps do it.
 *
 * Before, the reading lived inside the screen: the moment you switched to
 * Maps, the screen locked or Android Auto took over, it stopped mid-message.
 * Now it keeps going until it's done or you say "stop", with a small
 * "Copiloto is reading" notification that has a Stop button.
 */
class AssistantService : Service() {

    companion object {
        private const val ACTION_START = "com.christian.copiloto.START"
        private const val ACTION_STOP = "com.christian.copiloto.STOP"
        private const val EXTRA_AUTO = "auto"
        private const val CHANNEL = "reading"
        private const val NOTIFICATION_ID = 1

        @Volatile var running = false
            private set

        /** The screen listens here for the live log while it's open. */
        @Volatile var listener: ((String) -> Unit)? = null

        /** The Android Auto screen watches here: (reading?, latest status). */
        @Volatile var carWatcher: ((Boolean, String) -> Unit)? = null

        /** Last few log lines, so reopening the screen shows what happened. */
        val history = ArrayDeque<String>()

        fun start(context: Context) {
            val i = Intent(context, AssistantService::class.java).setAction(ACTION_START)
            context.startForegroundService(i)
        }

        /**
         * A message just came in and "Read new messages as they arrive" is on.
         * Returns false if Android wouldn't let the app start from the background.
         */
        fun startAuto(context: Context): Boolean = if (running) true else try {
            // (Already talking? The new message is picked up at the end of the current one.)
            val i = Intent(context, AssistantService::class.java)
                .setAction(ACTION_START).putExtra(EXTRA_AUTO, true)
            context.startForegroundService(i)
            true
        } catch (e: Exception) {
            false
        }

        /**
         * Started from the car screen or "Hey Google, play Copiloto" (not from the
         * phone screen). Returns false if Android wouldn't allow it from the background.
         */
        fun startFromCar(context: Context): Boolean = try {
            context.startForegroundService(Intent(context, AssistantService::class.java).setAction(ACTION_START))
            true
        } catch (e: Exception) {
            false
        }

        fun stop(context: Context) {
            val i = Intent(context, AssistantService::class.java).setAction(ACTION_STOP)
            context.startService(i)
        }
    }

    private var assistant: VoiceAssistant? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            assistant?.stop()
            stopSelf()
            return START_NOT_STICKY
        }
        // Must call startForeground right away after startForegroundService.
        val canListen = goForeground()
        val a = assistant ?: VoiceAssistant(this, ::log) { stopSelf() }.also { assistant = it }
        running = true
        carWatcher?.invoke(true, "Reading your messages")
        a.start(auto = intent?.getBooleanExtra(EXTRA_AUTO, false) == true, canListen = canListen)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        assistant?.shutdown()
        assistant = null
        listener?.invoke("") // let the screen refresh its button
        carWatcher?.invoke(false, "")
        super.onDestroy()
    }

    private fun log(text: String) {
        if (text.isNotEmpty()) {
            val time = java.text.SimpleDateFormat("h:mm:ss", java.util.Locale.US).format(java.util.Date())
            synchronized(history) {
                history.addLast("$time  $text")
                while (history.size > 12) history.removeFirst()
            }
        }
        listener?.invoke(text)
        if (text.isNotEmpty()) carWatcher?.invoke(running, text)
    }

    /** Returns true if the mic may be used; false means read aloud only. */
    private fun goForeground(): Boolean {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Reading messages", NotificationManager.IMPORTANCE_LOW))

        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags)
        val stop = PendingIntent.getService(this, 1,
            Intent(this, AssistantService::class.java).setAction(ACTION_STOP), flags)

        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Copiloto is reading your messages")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT < 30) {
            startForeground(NOTIFICATION_ID, n)
            return true
        }
        return try {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            true
        } catch (e: Exception) {
            // Android 14+ only allows the mic when Copiloto's screen is open (or
            // was just opened). In the background it can still read aloud.
            try {
                startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } catch (_: Exception) {}
            false
        }
    }
}
