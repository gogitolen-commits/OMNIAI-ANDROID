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
    @Test fun localVoiceLanguageIsBounded() {
        assertEquals("pt-BR", supportedVoiceTag("pt-PT"))
        assertEquals("ar-SA", supportedVoiceTag("ar"))
        assertNull(supportedVoiceTag("und"))
        assertTrue(localAiPrompt("Olá", emptyList(), emptyList(), "pt").contains("Portuguese"))
        assertTrue(localAiPrompt("مرحبا", emptyList(), emptyList(), "ar").contains("Arabic"))
    }
    @Test fun voskRejectsUnknownContextAndLowConfidence() {
        fun result(text: String, confidence: Double, duration: Double): org.json.JSONObject {
            val words = org.json.JSONArray()
            text.split(" ").forEachIndexed { index, word ->
                words.put(org.json.JSONObject().put("word", word).put("conf", confidence)
                    .put("start", index).put("end", index + duration))
            }
            return org.json.JSONObject().put("text", text).put("result", words)
        }
        assertTrue(acceptsWakeResult(result("omni ai", .9, .3)))
        assertTrue(acceptsWakeResult(result("[unk] omni aïe", .9, .08)))
        assertFalse(acceptsWakeResult(result("[unk] omni ai", .9, .5)))
        assertFalse(acceptsWakeResult(result("omni ai", .3, .3)))
        assertFalse(acceptsWakeResult(result("non omni ai", .9, .3)))
        assertFalse(acceptsWakeResult(org.json.JSONObject()))
    }
}
