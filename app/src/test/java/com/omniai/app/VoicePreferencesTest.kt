package com.omniai.app

import org.junit.Assert.*
import org.junit.Test

class VoicePreferencesTest {
    @Test fun readingRateIsBoundedToSupportedPresets() {
        for (rate in listOf(0.85f, 1.0f, 1.15f)) assertEquals(rate, safeVoiceRate(rate), 0f)
        for (rate in listOf(0f, -1f, 3f, Float.NaN, Float.POSITIVE_INFINITY)) assertEquals(1.0f, safeVoiceRate(rate), 0f)
    }

    @Test fun activationOnlyAcceptsStandaloneFinalPhrase() {
        assertTrue(isWakeTrialPhrase("Hé OMNIAI"))
        assertFalse(isWakeTrialPhrase("Hé OMNIAI ouvre Chrome"))
        assertFalse(isWakeTrialPhrase("Je parle de OMNIAI"))
        assertFalse(isWakeTrialPhrase("Omni"))
    }
}
