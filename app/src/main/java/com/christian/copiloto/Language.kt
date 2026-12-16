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
        "hoy", "si", "sí", "el", "la", "los", "las", "un", "una", "de", "del",
        "mi", "tu", "te", "me", "es", "son", "y", "con", "sin", "nada", "todo",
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
        val words = words(text)
        val es = words.count { it in spanishWords }
        val en = words.count { it in englishWords }
        return if (es > en) Lang.ES else Lang.EN
    }

    // Answers to "Want to reply?" / "Send it?". The recognizer may hear Spanish
    // words through the English model ("see" for "sí"), so a few sound-alikes are in.
    private val yes = setOf(
        "yes", "yeah", "yep", "yup", "ya", "sure", "ok", "okay", "send", "send it", "do it",
        "yes please", "yes send it", "go ahead", "correct", "right", "reply",
        "sí", "si", "see", "claro", "dale", "va", "órale", "orale", "ándale", "andale",
        "simón", "simon", "mándalo", "mandalo", "manda", "sale", "sí mándalo", "si mandalo",
        "responder", "contestar",
    )
    private val no = setOf(
        "no", "nope", "nah", "don't", "dont", "no thanks", "cancel", "skip", "next", "not now",
        "nel", "cancela", "déjalo", "dejalo", "siguiente", "ahorita no", "no gracias",
    )
    private val stop = setOf(
        "stop", "that's all", "thats all", "quit", "exit", "ya estuvo", "basta", "detente", "para",
    )

    // "Say that again" at any question (idea borrowed from Dicio's command matching).
    private val repeat = setOf(
        "repeat", "repeat that", "say that again", "again", "what", "what did he say",
        "what did she say", "read it again", "come again", "huh",
        "repite", "repítelo", "repitelo", "otra vez", "qué", "que", "qué dijo", "que dijo",
        "cómo", "como", "mande", "léelo otra vez", "leelo otra vez",
    )

    fun isRepeat(heard: String) = Language.words(heard).joinToString(" ") in repeat

    fun isYes(heard: String) = isAnswer(heard, yes)
    fun isNo(heard: String) = isAnswer(heard, no)
    fun isStop(heard: String) = isAnswer(heard, stop)

    /**
     * True only when the whole utterance is a short answer like "Yes." or "No, skip it".
     * Fixes two bugs: the recognizer often adds punctuation ("Yes."), which never
     * matched; and a real reply like "no puedo ahorita" or "va a llover" was taken as
     * a yes/no answer because it merely started with that word.
     */
    private fun isAnswer(heard: String, answers: Set<String>): Boolean {
        val w = words(heard)
        if (w.isEmpty()) return false
        val phrase = w.joinToString(" ")
        if (phrase in answers) return true
        // "yes please send it", "no not now": short, and starts with an answer word.
        return w.size <= 3 && answers.any { a -> phrase.startsWith("$a ") } &&
            w.drop(1).all { it in fillers }
    }

    private val fillers = setOf(
        "please", "it", "send", "now", "thanks", "thank", "you", "go", "ahead", "do",
        "por", "favor", "gracias", "mándalo", "mandalo", "lo", "manda", "skip", "next", "not",
    )

    /** Lowercase words without punctuation: "Yes." -> [yes], "¡Sí, mándalo!" -> [sí, mándalo]. */
    fun words(text: String): List<String> =
        text.lowercase().split(Regex("[^\\p{L}\\p{N}']+")).filter { it.isNotBlank() }
}
