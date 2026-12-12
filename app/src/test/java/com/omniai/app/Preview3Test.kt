package com.omniai.app

import org.junit.Assert.*
import org.junit.Test

class Preview3Test {
    @Test fun recommendsProfilesUsingAvailableMemoryRatherThanDeviceTotal() {
        val mib = 1024L * 1024L
        assertEquals(LocalModelProfile.LIGHT, recommendLocalProfile(1200L * mib, false, false))
        assertNull(recommendLocalProfile(1200L * mib, false, true))
        assertEquals(LocalModelProfile.ADVANCED, recommendLocalProfile(2100L * mib, false, false))
        assertEquals(LocalModelProfile.LIGHT, recommendLocalProfile(2100L * mib, false, true))
        assertEquals(LocalModelProfile.ADVANCED, recommendLocalProfile(3000L * mib, false, true))
        assertNull(recommendLocalProfile(4000L * mib, true, false))
    }

    @Test fun chatBudgetRespectsExplicitDetailOrBrevity() {
        assertEquals(384, chatTokenBudget("Explique étape par étape"))
        assertEquals(112, chatTokenBudget("Résume rapidement"))
        assertEquals(192, chatTokenBudget("Pourquoi le ciel est bleu ?"))
    }

    @Test fun ocrShortcutIsExplicitAndDoesNotCaptureVisualQuestions() {
        assertTrue(isImageTextRequest(VoiceCommands.normalize("Lis le texte visible sur cette image.")))
        assertFalse(isImageTextRequest(VoiceCommands.normalize("Décris cette image.")))
        assertFalse(isImageTextRequest(VoiceCommands.normalize("Explique le texte de cette image.")))
    }

    @Test fun liveSnapshotCannotUseStaleOrUnrelatedFrameIdentity() {
        LiveScreenState.stop()
        try {
            LiveScreenState.start()
            LiveScreenState.update("Graphique", 1000)
            val id = LiveScreenState.frameId(1100)!!
            assertNull(LiveScreenState.snapshot(id, 1100)) // OCR alone must not invent a bitmap.
            LiveScreenState.update("Graphique", 1200)
            assertNull(LiveScreenState.snapshot(id, 1300))
            assertNull(LiveScreenState.snapshot(LiveScreenState.frameId(1300)!!, 7000))
        } finally {
            LiveScreenState.stop()
        }
    }
}
