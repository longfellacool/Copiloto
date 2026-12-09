package com.christian.copiloto

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener

/**
 * The hands-free loop, one message at a time:
 *   read message -> "Want to reply?" -> listen -> "What should I say?" -> listen
 *   -> "Sending: ... Send it?" -> listen -> send
 * Prompts follow the language of each message (English or Spanish).
 */
class VoiceAssistant(
    private val context: Context,
    private val onStatus: (String) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var recognizer: SpeechRecognizer? = null

    private var queue = ArrayDeque<IncomingMessage>()
    private var current: IncomingMessage? = null
    private var lang = Lang.EN
    private var draft = ""
    private var retries = 0
    private var lastMicError: String? = null

    fun start() {
        if (tts == null) {
            tts = TextToSpeech(context) { status ->
                ttsReady = status == TextToSpeech.SUCCESS
                if (ttsReady) main.post { readMessages() } else onStatus("Text-to-speech unavailable")
            }
        } else if (ttsReady) {
            readMessages()
        }
    }

    fun shutdown() {
        main.removeCallbacksAndMessages(null)
        recognizer?.destroy(); recognizer = null
        tts?.shutdown(); tts = null
        ttsReady = false
    }

    // ---- Flow ----

    private fun readMessages() {
        queue = ArrayDeque(MessageStore.takeAll())
        if (queue.isEmpty()) {
            speak(Lang.EN, "No new messages.") { onStatus("No new messages") }
            return
        }
        val n = queue.size
        speak(Lang.EN, if (n == 1) "You have one new message." else "You have $n new messages.") {
            nextMessage()
        }
    }

    private fun nextMessage() {
        val msg = queue.removeFirstOrNull()
        current = msg
        retries = 0
        if (msg == null) {
            speak(lang, t("That's all.", "Es todo.")) {
                onStatus(if (lastMicError != null) "Done. Last mic problem: $lastMicError" else "Done")
            }
            return
        }
        lang = Language.guess(msg.text)
        onStatus("${msg.sender}: ${msg.text}")
        val intro = t("${msg.sender} on ${msg.appName} says:", "${msg.sender} en ${msg.appName} dice:")
        speak(lang, "$intro ${msg.text}") {
            if (msg.replyAction == null) nextMessage() else askToReply()
        }
    }

    private fun askToReply() {
        speak(lang, t("Want to reply?", "¿Quieres responder?")) {
            listen { heard ->
                when {
                    heard == null -> retryOr { askToReply() }
                    Language.isStop(heard) -> stopAll()
                    Language.isYes(heard) -> askForReply()
                    Language.isNo(heard) -> nextMessage()
                    // Said the reply straight away, e.g. "tell him I'm on my way"
                    else -> confirm(stripLeadIn(heard))
                }
            }
        }
    }

    private fun askForReply() {
        speak(lang, t("What should I say?", "¿Qué le digo?")) {
            listen { heard ->
                if (heard == null) retryOr { askForReply() } else confirm(stripLeadIn(heard))
            }
        }
    }

    private fun confirm(text: String) {
        draft = text
        speak(lang, t("Sending: $text. Send it?", "Voy a mandar: $text. ¿Lo mando?")) {
            listen { heard ->
                when {
                    heard == null -> retryOr { confirm(draft) }
                    Language.isYes(heard) -> sendDraft()
                    Language.isNo(heard) -> askForReply()
                    Language.isStop(heard) -> stopAll()
                    else -> retryOr { confirm(draft) }
                }
            }
        }
    }

    private fun sendDraft() {
        val msg = current ?: return nextMessage()
        val ok = ReplySender.send(context, msg, draft)
        speak(lang, if (ok) t("Sent.", "Enviado.") else t("Sorry, that didn't send.", "No se pudo mandar.")) {
            nextMessage()
        }
    }

    private fun stopAll() {
        queue.clear()
        speak(lang, t("Okay.", "Va.")) { onStatus("Stopped") }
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

    private fun stripLeadIn(s: String): String =
        s.replace(Regex("^(tell (him|her|them)|say|dile( que)?|que)\\s+", RegexOption.IGNORE_CASE), "")
            .replaceFirstChar { it.uppercase() }

    private fun t(en: String, es: String) = if (lang == Lang.ES) es else en

    // ---- Speech plumbing ----

    private fun speak(l: Lang, text: String, then: () -> Unit) {
        val engine = tts ?: return
        engine.language = l.locale
        val id = System.nanoTime().toString()
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { if (utteranceId == id) main.post(then) }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { if (utteranceId == id) main.post(then) }
        })
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
    }

    /**
     * Listens once; calls back exactly once with what was heard, or null.
     *
     * Fixes for "it closes right away" on real phones:
     *  - wait a moment after speaking, then beep, so the mic doesn't start
     *    while the speaker is still echoing (that ends listening instantly)
     *  - reuse one recognizer instead of destroying/recreating it each time
     *    (recreating causes instant "client"/"busy" errors on many phones)
     *  - those instant errors are retried quietly instead of giving up
     *  - give people longer to start talking before it stops
     *  - guard so a late error after a result can't run the flow twice
     */
    private fun listen(onResult: (String?) -> Unit) {
        main.postDelayed({ beepThenListen(onResult, attempt = 0) }, 400)
    }

    private fun beepThenListen(onResult: (String?) -> Unit, attempt: Int) {
        if (tts == null) return // app was closed
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onStatus("Speech recognition unavailable: install or update the Google app"); return
        }
        try {
            ToneGenerator(AudioManager.STREAM_MUSIC, 60).startTone(ToneGenerator.TONE_PROP_BEEP, 150)
        } catch (_: Exception) {}
        main.postDelayed({ startRecognizer(onResult, attempt) }, 300)
    }

    private fun startRecognizer(onResult: (String?) -> Unit, attempt: Int) {
        val r = recognizer ?: SpeechRecognizer.createSpeechRecognizer(context).also { recognizer = it }
        var handled = false
        fun finish(heard: String?) {
            if (handled) return
            handled = true
            onResult(heard)
        }
        onStatus("Listening… " + t("(talk after the beep)", "(habla después del bip)"))
        r.setRecognitionListener(object : RecognitionListener {
            override fun onResults(results: Bundle?) {
                val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.takeIf { it.isNotBlank() }
                if (heard != null) { retries = 0; onStatus("Heard: $heard") }
                finish(heard)
            }
            override fun onError(error: Int) {
                if (handled) return
                val instantFailure = error == SpeechRecognizer.ERROR_CLIENT ||
                    error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
                if (instantFailure && attempt < 2) {
                    // Recognizer wasn't ready. Start fresh and try again without bothering you.
                    handled = true
                    recognizer?.destroy(); recognizer = null
                    main.postDelayed({ startRecognizer(onResult, attempt + 1) }, 500)
                    return
                }
                lastMicError = errorName(error)
                onStatus("Mic problem: $lastMicError")
                finish(null)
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
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L)
        }
        try {
            r.cancel()
            r.startListening(intent)
        } catch (e: Exception) {
            onStatus("Mic problem: ${e.message}")
            finish(null)
        }
    }

    private fun errorName(code: Int) = when (code) {
        SpeechRecognizer.ERROR_NO_MATCH -> "didn't understand (7)"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "heard nothing (6)"
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "no internet ($code)"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "microphone permission is off (9)"
        SpeechRecognizer.ERROR_CLIENT -> "recognizer not ready (5)"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "recognizer busy (8)"
        SpeechRecognizer.ERROR_AUDIO -> "microphone in use (3)"
        else -> "error $code"
    }
}
