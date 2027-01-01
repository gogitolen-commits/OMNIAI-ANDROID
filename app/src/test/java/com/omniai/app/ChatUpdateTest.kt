package com.omniai.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ChatUpdateTest {
    @Test fun languageSelection() {
        assertEquals("es", resolveTextLanguage("es", ""))
        assertEquals("fr", resolveTextLanguage("fr", null))
        assertEquals("ar", resolveTextLanguage("en", "ar"))
        assertEquals("pt", resolveTextLanguage("fr", "pt"))
    }

    @Test fun shortOfflineReplies() {
        assertEquals("De nada!", localAssistantReply("Obrigado!", emptyList(), "pt"))
        assertEquals("على الرحب والسعة!", localAssistantReply("شكرا", emptyList(), "ar"))
        assertNull(localAssistantReply("Qual é a distância até Marte?", emptyList(), "pt"))
    }

    @Test fun modelLabelRequiresServerConfirmation() {
        val data = JSONObject().put("reply", "OK").put("mode", "model")
        assertFalse(AssistantAnswer.decode(data).ara)
        data.put("engine", "omniai-qwen4-ara")
        assertTrue(AssistantAnswer.decode(data).ara)
        assertFalse(AssistantAnswer.decode(data.put("mode", "fallback")).ara)
    }
}
