package com.christian.copiloto

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions

/**
 * English <-> Spanish translation with Google ML Kit. It runs on the phone:
 * free, private, and it works with no signal once the language pack
 * (about 30 MB, downloaded once) is on the phone.
 */
object Translator {
    private val clients = HashMap<String, com.google.mlkit.nl.translate.Translator>()

    private fun code(l: Lang) = if (l == Lang.ES) TranslateLanguage.SPANISH else TranslateLanguage.ENGLISH

    private fun client(from: Lang, to: Lang) = clients.getOrPut("$from>$to") {
        Translation.getClient(TranslatorOptions.Builder()
            .setSourceLanguage(code(from)).setTargetLanguage(code(to)).build())
    }

    /** Downloads the language pack ahead of time so the first translation is instant. */
    fun prepare(to: Lang, done: (ok: Boolean) -> Unit) {
        val from = if (to == Lang.ES) Lang.EN else Lang.ES
        client(from, to).downloadModelIfNeeded(DownloadConditions.Builder().build())
            .addOnSuccessListener { done(true) }
            .addOnFailureListener { done(false) }
    }

    /**
     * Translates [text] into [to]. Calls back with the translation, or null if
     * it couldn't (no language pack yet and no signal, etc.). Text that is
     * already in [to] comes back unchanged.
     */
    fun translate(text: String, to: Lang, done: (String?) -> Unit) {
        val from = Language.guess(text)
        if (from == to) { done(text); return }
        val c = client(from, to)
        c.downloadModelIfNeeded(DownloadConditions.Builder().build())
            .continueWithTask { c.translate(text) }
            .addOnSuccessListener { done(it) }
            .addOnFailureListener { done(null) }
    }
}
