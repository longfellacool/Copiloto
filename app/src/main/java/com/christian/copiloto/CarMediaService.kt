package com.christian.copiloto

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.media.MediaDescription
import android.media.MediaMetadata
import android.media.browse.MediaBrowser
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.media.MediaBrowserService
import android.util.Log

/**
 * Puts Copiloto on the Android Auto screen, next to Spotify and the radio.
 *
 * Android Auto only lists certain kinds of apps; an audio app is the one that
 * fits a sideloaded app. So Copiloto shows up as one, with a single
 * "Read my messages" item. That also makes these work in the car:
 *   "Hey Google, open Copiloto"  -> opens it on the car screen
 *   "Hey Google, play Copiloto"  -> starts reading right away
 * and the Stop button on the car screen stops reading.
 */
class CarMediaService : MediaBrowserService() {

    companion object {
        private const val TAG = "CopilotoCar"
        private const val ROOT = "root"
        private const val READ = "read"
    }

    private lateinit var session: MediaSession
    private val main = Handler(Looper.getMainLooper())

    /** Used only if Android won't start the normal reader from the background: reads aloud only. */
    private var backupReader: VoiceAssistant? = null

    override fun onCreate() {
        super.onCreate()
        session = MediaSession(this, "Copiloto").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = startReading()
                override fun onPlayFromMediaId(mediaId: String?, extras: Bundle?) = startReading()
                override fun onPlayFromSearch(query: String?, extras: Bundle?) = startReading()
                override fun onStop() = stopReading()
                override fun onPause() = stopReading()
            })
        }
        sessionToken = session.sessionToken
        showState(AssistantService.running, if (AssistantService.running) "Reading your messages" else "")

        AssistantService.carWatcher = { reading, status -> main.post { showState(reading, status) } }
    }

    override fun onDestroy() {
        AssistantService.carWatcher = null
        backupReader?.shutdown(); backupReader = null
        session.release()
        super.onDestroy()
    }

    override fun onGetRoot(clientPackageName: String, clientUid: Int, rootHints: Bundle?): BrowserRoot {
        session.isActive = true
        return BrowserRoot(ROOT, null)
    }

    override fun onLoadChildren(parentId: String, result: Result<MutableList<MediaBrowser.MediaItem>>) {
        if (parentId != ROOT) { result.sendResult(mutableListOf()); return }
        val waiting = MessageStore.count()
        val item = MediaBrowser.MediaItem(
            MediaDescription.Builder()
                .setMediaId(READ)
                .setTitle("Read my messages")
                .setSubtitle(when (waiting) {
                    0 -> "WhatsApp and texts, read out loud"
                    1 -> "1 conversation waiting"
                    else -> "$waiting conversations waiting"
                })
                .setIconBitmap(micArt(256))
                .build(),
            MediaBrowser.MediaItem.FLAG_PLAYABLE,
        )
        result.sendResult(mutableListOf(item))
    }

    // ---- Reading ----

    private fun startReading() {
        session.isActive = true
        if (AssistantService.startFromCar(this)) return
        // Android wouldn't let the background service start. Read aloud from
        // here instead; the messages stay waiting so you can answer them later.
        Log.i(TAG, "Background start refused, reading aloud only")
        val r = backupReader ?: VoiceAssistant(this, { status -> main.post { showState(true, status) } }) {
            main.post { showState(false, "") }
        }.also { backupReader = it }
        showState(true, "Reading your messages")
        r.start(auto = false, canListen = false)
    }

    private fun stopReading() {
        backupReader?.stop()
        if (AssistantService.running) AssistantService.stop(this)
        showState(false, "")
    }

    /** What the car screen shows: Playing (with a Stop button) while reading. */
    private fun showState(reading: Boolean, status: String) {
        val actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_FROM_MEDIA_ID or
            PlaybackState.ACTION_PLAY_FROM_SEARCH or PlaybackState.ACTION_STOP or PlaybackState.ACTION_PAUSE
        session.setPlaybackState(PlaybackState.Builder()
            .setActions(actions)
            .setState(if (reading) PlaybackState.STATE_PLAYING else PlaybackState.STATE_STOPPED,
                PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
            .build())
        session.setMetadata(MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, if (reading) "Copiloto" else "Read my messages")
            .putString(MediaMetadata.METADATA_KEY_ARTIST, status.ifEmpty { "Tap play to hear your messages" })
            .putBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON, micArt(256))
            .build())
        // When done, step aside so the steering-wheel play button goes back to your music.
        if (!reading) main.postDelayed({ if (!AssistantService.running) session.isActive = false }, 1500)
    }

    private var art: Bitmap? = null

    /** The app's mic on a blue circle, drawn once for the car screen. */
    private fun micArt(size: Int): Bitmap = art ?: run {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, size.toFloat(), size.toFloat(),
                0xFF22C3E6.toInt(), 0xFF2F6BFF.toInt(), Shader.TileMode.CLAMP)
        }
        c.drawCircle(size / 2f, size / 2f, size / 2f, paint)
        getDrawable(R.drawable.ic_mic)?.mutate()?.let { d ->
            val pad = size / 4
            d.setBounds(pad, pad, size - pad, size - pad)
            d.setTint(0xFFFFFFFF.toInt())
            d.draw(c)
        }
        bmp.also { art = it }
    }
}
