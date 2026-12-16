package com.christian.copiloto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Runs on GitHub for every build, so these bugs can't sneak back in. */
class LanguageTest {

    @Test fun yesWithPunctuationAndCapitals() {
        for (s in listOf("Yes.", "yes", "Yeah!", "Okay.", "Sí.", "¡Sí!", "Sí, mándalo.",
                "Dale", "Órale.", "Simón", "Send it.", "Yes, please.", "Go ahead.")) {
            assertTrue("should be yes: $s", Language.isYes(s))
        }
    }

    @Test fun noWithPunctuation() {
        for (s in listOf("No.", "Nope", "No, thanks.", "Nel", "Cancel.", "Skip", "No gracias")) {
            assertTrue("should be no: $s", Language.isNo(s))
        }
    }

    @Test fun realRepliesAreNotYesOrNo() {
        for (s in listOf("No puedo ahorita, te marco al rato", "Va a llover mañana",
                "Yes I'll be there at five", "No problem see you tomorrow", "Para cuándo lo necesitas",
                "Okay I'm leaving work now", "Claro que sí, nos vemos en la casa")) {
            assertFalse("reply mistaken for yes: $s", Language.isYes(s))
            assertFalse("reply mistaken for no: $s", Language.isNo(s))
            assertFalse("reply mistaken for stop: $s", Language.isStop(s))
        }
    }

    @Test fun stopWords() {
        assertTrue(Language.isStop("Stop."))
        assertTrue(Language.isStop("Ya estuvo"))
        assertTrue(Language.isStop("That's all"))
    }

    @Test fun guessesLanguage() {
        assertEquals(Lang.ES, Language.guess("¿Ya vienes?"))
        assertEquals(Lang.ES, Language.guess("oye güey donde estas"))
        assertEquals(Lang.EN, Language.guess("Are you coming home?"))
        assertEquals(Lang.EN, Language.guess("ok"))
    }

    @Test fun repeatRequests() {
        for (s in listOf("Repeat.", "Say that again", "¿Qué?", "Repite", "Otra vez", "Mande")) {
            assertTrue("should be repeat: $s", Language.isRepeat(s))
        }
        for (s in listOf("Qué bueno, nos vemos", "Como a las cinco", "Again tomorrow then")) {
            assertFalse("reply mistaken for repeat: $s", Language.isRepeat(s))
        }
    }
}
