package com.omniai.app

import org.junit.Assert.*
import org.junit.Test

class ImageStudioTest {
    private val sample = """["#101020",[["r",0,65,100,35,"#443355"],["e",10,10,15,15,"#FFCC44"],["t",0,35,70,60,"#7799AA"],["t",40,40,60,50,"#8844BB"],["e",80,10,5,5,"#FFFFFF"]]]"""

    @Test fun acceptsBoundedGeometricIllustration() {
        val scene = parseArtScene(sample)
        assertEquals("#101020", scene.background)
        assertEquals(5, scene.shapes.size)
        assertEquals("e", scene.shapes[1].kind)
        assertTrue(studioPrompt(ArtTheme.SPACE, ArtPalette.COSMIC).contains("planetary orbits"))
    }

    @Test fun rejectsUnsupportedCommandsAndInvalidCoordinates() {
        assertTrue(runCatching { parseArtScene(sample.replace("[\"r\",0,65", "[\"script\",0,65")) }.isFailure)
        assertTrue(runCatching { parseArtScene(sample.replace("100,35", "101,35")) }.isFailure)
        assertTrue(runCatching { parseArtScene(sample.replace("#FFCC44", "red")) }.isFailure)
        assertTrue(runCatching { parseArtScene(sample.replace("10,10,15", "10.5,10,15")) }.isFailure)
        assertTrue(runCatching { parseArtScene("not JSON") }.isFailure)
    }
}
