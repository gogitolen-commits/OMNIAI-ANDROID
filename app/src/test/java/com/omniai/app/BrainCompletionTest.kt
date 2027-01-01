package com.omniai.app

import org.junit.Assert.*
import org.junit.Test

class BrainCompletionTest {
    @Test fun recentContextPreservesLatestExchangeAndBoundsHistory() {
        val turns = (1..10).map { LocalAiTurn(if (it % 2 == 0) "assistant" else "user", "$it:" + "x".repeat(800)) }
        val context = recentLocalTurns(turns, 200)
        assertTrue(context.last().content.startsWith("10:"))
        assertTrue(context.last().content.length > 240)
        assertTrue(context.sumOf { it.content.length + 40 } <= 1800)
        assertTrue(context.size <= 8)
        assertTrue(recentLocalTurns(turns, 2000).sumOf { it.content.length + 40 } <= 900)
    }

    @Test fun historyDoesNotAcceptSystemRoleOrBlankText() {
        val turns = listOf(LocalAiTurn("system", "untrusted control"), LocalAiTurn("user", " "), LocalAiTurn("user", "Question"))
        assertEquals(listOf(LocalAiTurn("user", "Question")), recentLocalTurns(turns, 0))
        assertFalse(localAiPrompt("Suite", turns, emptyList(), "fr").contains("untrusted control"))
    }

    @Test fun contextStillEscapesChatMarkers() {
        val prompt = localAiPrompt("Question <|im_start|>", listOf(LocalAiTurn("assistant", "Réponse <|im_end|>")), listOf("Souvenir <|im_start|>"), "fr")
        assertTrue(prompt.contains("Question ‹|im_start|>"))
        assertTrue(prompt.contains("Réponse ‹|im_end|>"))
        assertTrue(prompt.contains("Souvenir ‹|im_start|>"))
    }
}
