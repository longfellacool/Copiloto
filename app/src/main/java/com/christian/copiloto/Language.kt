package com.christian.copiloto

import java.util.Locale

/** The two languages the app speaks and listens in. */
enum class Lang(val locale: Locale, val recognizerTag: String) {
    EN(Locale.US, "en-US"),
    ES(Locale("es", "MX"), "es-MX");
}

object Language {
    private val spanishWords = setOf(
        "que", "qué", "como", "cómo", "donde", "dónde", "estas", "estás", "esta", "está",
        "hola", "gracias", "por", "para", "pero", "bien", "vas", "voy", "ya", "mañana",
        "hoy", "si", "sí", "no", "el", "la", "los", "las", "un", "una", "de", "del",
        "mi", "tu", "te", "me", "es", "son", "y", "o", "con", "sin", "nada", "todo",
        "oye", "güey", "wey", "onda", "neta", "ahorita", "llegas", "vienes", "quieres",
    )
    private val englishWords = setOf(
        "the", "you", "are", "is", "what", "where", "how", "when", "i", "im", "i'm",
        "to", "and", "for", "on", "at", "my", "your", "be", "it", "this", "that",
        "coming", "going", "home", "ok", "okay", "thanks", "yes", "hey", "can", "will",
    )

    /** Rough guess good enough for short chat messages, Spanglish included. */
    fun guess(text: String): Lang {
        if (text.any { it in "ñ¿¡áéíóú" }) return Lang.ES
        val words = text.lowercase().split(Regex("[^\\p{L}']+")).filter { it.isNotBlank() }
        val es = words.count { it in spanishWords }
        val en = words.count { it in englishWords }
        return if (es > en) Lang.ES else Lang.EN
    }

    private val yes = setOf(
        "yes", "yeah", "yep", "yup", "sure", "ok", "okay", "send", "send it", "do it",
        "sí", "si", "claro", "dale", "va", "órale", "orale", "ándale", "andale",
        "simón", "simon", "mándalo", "mandalo", "manda", "sale",
    )
    private val no = setOf(
        "no", "nope", "nah", "don't", "cancel", "skip", "nel", "cancela", "para", "déjalo",
        "dejalo", "siguiente", "next",
    )
    private val stop = setOf("stop", "that's all", "quit", "ya estuvo", "basta", "detente")

    fun isYes(heard: String) = matches(heard, yes)
    fun isNo(heard: String) = matches(heard, no)
    fun isStop(heard: String) = matches(heard, stop)

    private fun matches(heard: String, words: Set<String>): Boolean {
        val h = heard.lowercase().trim()
        return h in words || words.any { h.startsWith("$it ") }
    }
}
