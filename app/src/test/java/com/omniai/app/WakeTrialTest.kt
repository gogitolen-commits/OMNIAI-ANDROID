package com.omniai.app

import org.junit.Assert.*
import org.junit.Test

class WakeTrialTest {
    @Test fun exactFrenchWakeVariantsAreAccepted() {
        for (phrase in listOf("OMNIAI", "Hey OMNIAI", "Omni A I", "Hé Omni Aï")) {
            assertTrue(phrase, isWakeTrialPhrase(phrase))
        }
    }
    @Test fun wakeDetectionDoesNotExecuteEmbeddedSpeech() {
        for (phrase in listOf("", "Omni", "Ouvre Chrome", "Hey OMNIAI ouvre Chrome", "Je parle de OMNIAI", "Omni Air", "Non OMNIAI")) {
            assertFalse(phrase, isWakeTrialPhrase(phrase))
        }
    }
}
