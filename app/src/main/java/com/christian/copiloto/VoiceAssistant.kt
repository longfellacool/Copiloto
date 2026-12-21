package com.christian.copiloto

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * The hands-free loop, one message at a time:
 *   read message -> "Want to reply?" -> listen -> "What should I say?" -> listen
 *   -> "Sending: ... Send it?" -> listen -> send
 * Prompts follow the language of each message (English or Spanish).
 *
 * Every run gets a session number. Any callback from an older run (a late TTS
 * "done", a late recognizer result) is ignored, so two runs can never talk over
 * each other or send twice. That was the cause of a lot of the flakiness.
 */
/**
 * How Copiloto's voice is played: as a navigation voice, like Google Maps
 * directions. Android Auto sends that through the car speakers even when the
 * car is on the radio, and lowers or pauses music while it talks. Over plain
 * Bluetooth and on the phone speaker it behaves like normal media sound.
 */
val VOICE_AUDIO: AudioAttributes = AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
    .build()

class VoiceAssistant(
    private val context: Context,
    private val log: (String) -> Unit,
    /** Called when a run ends on its own ("That's all", no messages, "stop"). */
    private val onIdle: () -> Unit = {},
) {
    private val main = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(AudioManager::class.java)
    private var focus: AudioFocusRequest? = null

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var recognizer: SpeechRecognizer? = null

    private var session = 0
    var running = false
        private set

    private var queue = ArrayDeque<IncomingMessage>()
    private var current: IncomingMessage? = null
    private var lang = Lang.EN
    private var draft = ""
    private var draftLang = Lang.EN
    private var spokenText = "" // the message as read aloud (translated if that's on)
    private var retries = 0

    /** True when started because a message just came in, not because you asked. */
    private var auto = false
    /** False when Android won't let us use the mic right now: read only, reply later. */
    private var canListen = true

    /** Starts reading. If already running, this does nothing (no double runs). */
    fun start(auto: Boolean = false, canListen: Boolean = true) {
        if (running) return
        this.auto = auto
        this.canListen = canListen
        running = true
        session++
        if (tts == null) {
            tts = TextToSpeech(context) { status ->
                main.post {
                    ttsReady = status == TextToSpeech.SUCCESS
                    if (!running) return@post // stopped while the voice engine was loading
                    if (ttsReady) readMessages() else finish("Text-to-speech isn't working on this phone")
                }
            }
        } else if (ttsReady) {
            readMessages()
        }
    }

    /** Stops the current run right away (button press or leaving the app). */
    fun stop(reason: String = "Stopped") {
        session++
        running = false
        main.removeCallbacksAndMessages(null)
        recognizer?.cancel()
        tts?.stop()
        releaseFocus()
        if (reason.isNotEmpty()) log(reason)
    }

    fun shutdown() {
        stop("")
        recognizer?.destroy(); recognizer = null
        tts?.shutdown(); tts = null
        ttsReady = false
    }

    private fun finish(status: String) {
        running = false
        releaseFocus()
        log(status)
        onIdle()
    }

    // ---- Flow ----

    // When the mic isn't allowed, messages stay waiting so you can answer them later.
    private fun takeMessages(): List<IncomingMessage> =
        MessageStore.take(onlyNew = auto, keep = !canListen)

    private fun readMessages() {
        MessageListenerService.instance?.rescan()
        queue = ArrayDeque(takeMessages())
        log("Found ${queue.size} new message(s)")
        if (queue.isEmpty()) {
            if (auto) finish("") else speak(Lang.EN, "No new messages.") { finish("No new messages") }
            return
        }
        requestFocus()
        val n = queue.size
        val intro = when {
            auto && n == 1 -> "New message."
            n == 1 -> "You have one new message."
            else -> "You have $n new messages."
        }
        speak(Lang.EN, intro) { nextMessage() }
    }

    private fun nextMessage() {
        // Anything that came in while we were talking gets read too.
        if (queue.isEmpty()) queue.addAll(takeMessages())
        val msg = queue.removeFirstOrNull()
        current = msg
        retries = 0
        if (msg == null) {
            when {
                !canListen -> speak(lang, t("Open Copiloto to reply.", "Abre Copiloto para responder.")) { finish("Done") }
                auto -> finish("Done")
                else -> speak(lang, t("That's all.", "Es todo.")) { finish("Done") }
            }
            return
        }
        log("${msg.sender} (${msg.appName}): ${msg.text}")
        val hearIn = Prefs.hearIn(context)
        if (hearIn == null || Language.guess(msg.text) == hearIn) {
            readAloud(msg, msg.text, Language.guess(msg.text), translated = false)
            return
        }
        val mySession = session
        Translator.translate(msg.text, hearIn) { result ->
            main.post {
                if (mySession != session) return@post
                if (result == null) log("Couldn't translate, reading the original")
                else log("Translated: $result")
                if (result == null) readAloud(msg, msg.text, Language.guess(msg.text), translated = false)
                else readAloud(msg, result, hearIn, translated = true)
            }
        }
    }

    private fun readAloud(msg: IncomingMessage, text: String, l: Lang, translated: Boolean) {
        lang = l
        spokenText = text
        val intro = if (translated) t("${msg.sender} on ${msg.appName} says, translated:",
                "${msg.sender} en ${msg.appName} dice, traducido:")
            else t("${msg.sender} on ${msg.appName} says:", "${msg.sender} en ${msg.appName} dice:")
        speak(lang, "$intro $text") {
            when {
                !canListen -> nextMessage()
                msg.replyAction == null -> {
                    log("(no reply button on this one)")
                    nextMessage()
                }
                else -> askToReply()
            }
        }
    }

    private fun askToReply() {
        speak(lang, t("Want to reply?", "¿Quieres responder?")) {
            listen { heard ->
                when {
                    heard == null -> retryOr { askToReply() }
                    Language.isStop(heard) -> stopAll()
                    Language.isRepeat(heard) -> repeatMessage()
                    Language.isYes(heard) -> askForReply()
                    Language.isNo(heard) -> nextMessage()
                    // Said the reply straight away, e.g. "tell him I'm on my way"
                    else -> prepareReply(cleanReply(heard))
                }
            }
        }
    }

    /** "What did she say?" -> read the same message again, then ask again. */
    private fun repeatMessage() {
        val msg = current ?: return nextMessage()
        if (current == null) return nextMessage()
        speak(lang, spokenText) { askToReply() }
    }

    private fun askForReply() {
        speak(lang, t("What should I say?", "¿Qué le digo?")) {
            listen { heard ->
                when {
                    heard == null -> retryOr { askForReply() }
                    Language.isStop(heard) -> stopAll()
                    else -> prepareReply(cleanReply(heard))
                }
            }
        }
    }

    /** Translates your reply first if "Translate my replies" is on. */
    private fun prepareReply(text: String) {
        val replyIn = Prefs.replyIn(context)
        if (replyIn == null || Language.guess(text) == replyIn) {
            draftLang = lang
            confirm(text)
            return
        }
        val mySession = session
        Translator.translate(text, replyIn) { result ->
            main.post {
                if (mySession != session) return@post
                if (result == null) {
                    log("Couldn't translate your reply, keeping it as you said it")
                    draftLang = lang
                    confirm(text)
                } else {
                    log("Reply translated: $result")
                    draftLang = replyIn
                    confirm(result)
                }
            }
        }
    }

    private fun confirm(text: String) {
        draft = text
        // Said in the reply's language, so a translated reply is read in the right voice.
        val prompt = if (draftLang == Lang.ES) "Voy a mandar: $text. ¿Lo mando?" else "Sending: $text. Send it?"
        speak(draftLang, prompt) {
            listen { heard ->
                when {
                    heard == null -> retryOr { confirm(draft) }
                    Language.isRepeat(heard) -> confirm(draft)
                    Language.isYes(heard) -> sendDraft()
                    Language.isNo(heard) -> {
                        speak(lang, t("Okay, let's redo it.", "Va, otra vez.")) { askForReply() }
                    }
                    Language.isStop(heard) -> stopAll()
                    else -> {
                        log("Wanted yes or no, heard: $heard")
                        retryOr { confirm(draft) }
                    }
                }
            }
        }
    }

    private fun sendDraft() {
        val msg = current ?: return nextMessage()
        val problem = ReplySender.send(context, msg, draft)
        if (problem == null) {
            log("Sent to ${msg.sender}: $draft")
            speak(lang, t("Sent.", "Enviado.")) { nextMessage() }
        } else {
            log("Send failed: $problem")
            speak(lang, t("Sorry, that didn't send.", "No se pudo mandar.")) { nextMessage() }
        }
    }

    private fun stopAll() {
        queue.clear()
        speak(lang, t("Okay.", "Va.")) { finish("Stopped") }
    }

    /** Give the person two more tries before moving on. */
    private fun retryOr(again: () -> Unit) {
        if (++retries <= 2) {
            speak(lang, t("Sorry, I didn't catch that.", "Perdón, no te escuché.")) { again() }
        } else {
            retries = 0
            speak(lang, t("Skipping this one.", "Me salto este.")) { nextMessage() }
        }
    }

    /** "Tell him I'm on my way." -> "I'm on my way." */
    private fun cleanReply(s: String): String =
        s.trim()
            .replace(Regex("^(tell (him|her|them)( that)?|say that|reply that|dile( que)?|contéstale( que)?|respóndele( que)?)\\s+",
                RegexOption.IGNORE_CASE), "")
            .replaceFirstChar { it.uppercase() }

    private fun t(en: String, es: String) = if (lang == Lang.ES) es else en

    // ---- Speaking ----

    private fun speak(l: Lang, text: String, then: () -> Unit) {
        val engine = tts ?: run { finish("Voice engine closed"); return }
        val mySession = session
        setVoice(engine, l)
        val id = "u" + System.nanoTime()
        val next = Runnable { if (mySession == session) then() }
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { if (utteranceId == id) main.post(next) }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { if (utteranceId == id) main.post(next) }
            override fun onStop(utteranceId: String?, interrupted: Boolean) {}
        })
        engine.setAudioAttributes(VOICE_AUDIO)
        if (engine.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), id) == TextToSpeech.ERROR) {
            // Never stall silently: carry on even if this line couldn't be spoken.
            log("Couldn't speak: $text")
            main.postDelayed(next, 500)
        }
    }

    /** Picks a voice for the language, falling back if Mexican Spanish isn't installed. */
    private fun setVoice(engine: TextToSpeech, l: Lang) {
        val options = if (l == Lang.ES)
            listOf(l.locale, Locale("es", "US"), Locale("es", "ES"), Locale("es"))
        else listOf(l.locale, Locale.ENGLISH)
        for (loc in options) {
            if (engine.setLanguage(loc) >= TextToSpeech.LANG_AVAILABLE) return
        }
        log("No ${if (l == Lang.ES) "Spanish" else "English"} voice installed")
    }

    // ---- Listening ----

    /**
     * Listens once; calls back exactly once with what was heard, or null.
     *  - waits for the speaker to go quiet, then beeps: talk after the beep
     *  - prefers Google's recognizer (some phones default to one that fails)
     *  - quietly retries "not ready / busy" errors
     *  - ignores late results from an earlier question
     */
    private fun listen(onResult: (String?) -> Unit) {
        val mySession = session
        main.postDelayed({
            if (mySession != session) return@postDelayed
            beep()
            main.postDelayed({ if (mySession == session) startRecognizer(mySession, onResult, 0, offline = false) }, 350)
        }, 400)
    }

    /** Short "talk now" beep, sent the same way as the voice so it's heard in the car too. */
    private fun beep() {
        try {
            val rate = 44100
            val n = rate * 150 / 1000
            val pcm = ShortArray(n) { i ->
                val fade = minOf(1.0, minOf(i, n - i) / (rate * 0.01)) // soft edges, no click
                (Math.sin(2 * Math.PI * 880 * i / rate) * fade * 0.5 * Short.MAX_VALUE).toInt().toShort()
            }
            val track = AudioTrack.Builder()
                .setAudioAttributes(VOICE_AUDIO)
                .setAudioFormat(AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(n * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track.write(pcm, 0, n)
            track.play()
            main.postDelayed({ track.release() }, 400)
        } catch (_: Exception) {}
    }

    private fun newRecognizer(): SpeechRecognizer {
        val google = ComponentName(
            "com.google.android.googlequicksearchbox",
            "com.google.android.voicesearch.serviceapi.GoogleRecognitionService")
        val hasGoogle = try {
            context.packageManager.getServiceInfo(google, 0); true
        } catch (_: Exception) { false }
        return if (hasGoogle) SpeechRecognizer.createSpeechRecognizer(context, google)
        else SpeechRecognizer.createSpeechRecognizer(context)
    }

    private fun startRecognizer(mySession: Int, onResult: (String?) -> Unit, attempt: Int, offline: Boolean) {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            finish("Speech recognition unavailable: install or update the Google app"); return
        }
        val r = recognizer ?: newRecognizer().also { recognizer = it }
        var handled = false
        fun deliver(heard: String?) {
            if (handled || mySession != session) return
            handled = true
            onResult(heard)
        }
        log(t("Listening… talk after the beep", "Escuchando… habla después del bip"))
        r.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle?) {
                val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
                if (heard != null) { retries = 0; log("Heard: \"$heard\"") } else log("Heard nothing")
                deliver(heard)
            }
            override fun onError(error: Int) {
                if (handled || mySession != session) return
                val notReady = error == SpeechRecognizer.ERROR_CLIENT ||
                    error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                    error == 11 /* ERROR_SERVER_DISCONNECTED */
                if (notReady && attempt < 2) {
                    handled = true
                    recognizer?.destroy(); recognizer = null
                    main.postDelayed({ if (mySession == session) startRecognizer(mySession, onResult, attempt + 1, offline) }, 600)
                    return
                }
                // No signal (common on the road): try again with the phone's offline
                // speech model instead of giving up. Same idea as Vosk, minus the 50 MB.
                val noNetwork = error == SpeechRecognizer.ERROR_NETWORK ||
                    error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT ||
                    error == SpeechRecognizer.ERROR_SERVER
                if (noNetwork && !offline) {
                    handled = true
                    log("No signal, using offline voice")
                    main.post { if (mySession == session) startRecognizer(mySession, onResult, attempt, offline = true) }
                    return
                }
                log("Mic problem: " + errorName(error))
                deliver(null)
            }
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang.recognizerTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lang.recognizerTag)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L)
            if (offline) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            // Spanglish: on Android 14+ let Google switch between English and Spanish
            // mid-answer instead of forcing the message's language. Older phones ignore these.
            val both = arrayListOf("en-US", "es-MX")
            putExtra("android.speech.extra.ENABLE_LANGUAGE_DETECTION", true)
            putStringArrayListExtra("android.speech.extra.LANGUAGE_DETECTION_ALLOWED_LANGUAGES", both)
            putExtra("android.speech.extra.ENABLE_LANGUAGE_SWITCH", "balanced")
            putStringArrayListExtra("android.speech.extra.LANGUAGE_SWITCH_ALLOWED_LANGUAGES", both)
        }
        try {
            r.startListening(intent)
        } catch (e: Exception) {
            log("Mic problem: ${e.message}")
            deliver(null)
        }
    }

    private fun errorName(code: Int) = when (code) {
        SpeechRecognizer.ERROR_NO_MATCH -> "didn't understand (7)"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "heard nothing (6)"
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER -> "no internet ($code)"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "microphone permission is off (9)"
        SpeechRecognizer.ERROR_CLIENT -> "recognizer not ready (5)"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "recognizer busy (8)"
        SpeechRecognizer.ERROR_AUDIO -> "microphone in use (3)"
        12 -> "language not supported (12)"
        13 -> "language not downloaded (13)"
        else -> "error $code"
    }

    // ---- Audio focus: pause music while reading and listening ----

    private fun requestFocus() {
        if (focus != null) return
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(VOICE_AUDIO)
            .build()
        audio?.requestAudioFocus(req)
        focus = req
    }

    private fun releaseFocus() {
        focus?.let { audio?.abandonAudioFocusRequest(it) }
        focus = null
    }
}
