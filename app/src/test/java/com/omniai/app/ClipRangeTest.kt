package com.omniai.app

import org.junit.Assert.*
import org.junit.Test

class ClipRangeTest {
    @Test fun routesOnlyExplicitCreationAndEditing() {
        assertEquals("text_video", mediaMode("OMNIAI, crée une vidéo de montagne"))
        assertEquals("image_video", mediaMode("Anime cette photo"))
        assertEquals("image_edit", mediaMode("Retouche cette image en bleu"))
        assertEquals("video_edit", mediaMode("Modifie cette vidéo en dessin animé"))
        assertNull(mediaMode("Analyse cette vidéo"))
        assertNull(mediaMode("Cherche une photo"))
    }

    @Test fun boundedClipAndZoom() {
        val clip = ClipRange(60, 10)
        assertEquals(70000L, clip.endMs)
        assertEquals(1f, clip.scale(0), .001f)
        assertEquals(1.075f, clip.scale(5000000), .001f)
        assertEquals(1.15f, clip.scale(Long.MAX_VALUE), .001f)
        assertTrue(runCatching { ClipRange(-1, 1) }.isFailure)
        assertTrue(runCatching { ClipRange(0, 31) }.isFailure)
    }
}
