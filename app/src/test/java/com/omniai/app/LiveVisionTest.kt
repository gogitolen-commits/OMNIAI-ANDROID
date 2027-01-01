package com.omniai.app

import org.junit.Assert.*
import org.junit.Test

class LiveVisionTest {
    @Test fun durationAndCaptureRateRemainBounded() {
        assertEquals(2, liveDuration(-1))
        assertEquals(10, liveDuration(10))
        assertEquals(5, liveDuration(5))
        assertEquals(2, liveDuration(60))
        assertEquals(1000L, liveReadInterval(false, 0))
        assertEquals(3000L, liveReadInterval(true, 0))
        assertEquals(3000L, liveReadInterval(false, 3))
    }

    @Test fun liveTextOnlyExistsDuringActiveFreshSession() {
        LiveScreenState.stop()
        try {
            LiveScreenState.update("Paramètres", 100)
            assertNull(LiveScreenState.current(101))
            LiveScreenState.start()
            LiveScreenState.update("Paramètres", 100)
            assertEquals("Paramètres", LiveScreenState.current(200))
            assertNull(LiveScreenState.current(5101))
            LiveScreenState.update("Mot de passe", 6000)
            assertNull(LiveScreenState.current(6001))
            LiveScreenState.update("Wi-Fi", 6100)
            LiveScreenState.clear()
            assertNull(LiveScreenState.current(6101))
            LiveScreenState.update("Bluetooth", 6200)
            LiveScreenState.stop()
            assertNull(LiveScreenState.current(6201))
            assertFalse(LiveScreenState.running)
        } finally { LiveScreenState.stop() }
    }

    @Test fun screenDimensionsStayWithinResourceBudget() {
        assertEquals(720 to 1440, liveFrameSize(1080, 2160))
        assertEquals(1440 to 720, liveFrameSize(2160, 1080))
        assertEquals(720 to 1280, liveFrameSize(720, 1280))
    }
    @Test fun privateScreenCancelsTrackedAnalysis() {
        LiveScreenState.start()
        try {
            val task = AssistantOperation()
            LiveScreenState.trackAnalysis(task)
            LiveScreenState.update("Mot de passe", 100)
            assertTrue(task.canceled)
        } finally { LiveScreenState.stop() }
    }
}
