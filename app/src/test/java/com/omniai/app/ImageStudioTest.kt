package com.omniai.app

import org.junit.Assert.*
import org.junit.Test

class ImageStudioTest {
    @Test fun portraitMaskPreservesOriginalColorAndControlsTransparency() {
        val red = 0xffff0000.toInt()
        assertEquals(red, blendPortraitPixel(red, 1f, null))
        assertEquals(0x00ff0000, blendPortraitPixel(red, 0f, null))
        assertEquals(0x80ff0000.toInt(), blendPortraitPixel(red, .5f, null))
        assertEquals(0xffffffff.toInt(), blendPortraitPixel(red, 0f, 0xffffffff.toInt()))
        assertEquals(0xffff7f7f.toInt(), blendPortraitPixel(red, .5f, 0xffffffff.toInt()))
        assertEquals(0x00ff0000, blendPortraitPixel(red, Float.NaN, null))
    }

    @Test fun templatesRemainBoundedAndDeterministic() {
        for (theme in ArtTheme.values()) for (palette in ArtPalette.values()) {
            val scene = templateScene(theme, palette, 42L)
            assertEquals(scene, templateScene(theme, palette, 42L))
            assertTrue(scene.shapes.size in 5..12)
            for (shape in scene.shapes) {
                assertTrue(shape.x >= 0 && shape.y >= 0)
                assertTrue(shape.w > 0 && shape.h > 0)
                assertTrue(shape.x + shape.w <= 100 && shape.y + shape.h <= 100)
                assertTrue(Regex("#[0-9A-F]{6}").matches(shape.color))
            }
        }
    }

    @Test fun fastVariantsDifferForAllThemesAndPalettes() {
        for (theme in ArtTheme.values()) for (palette in ArtPalette.values()) {
            val scenes = (0L..10L).map { templateScene(theme,palette,it) }
            assertTrue(scenes.distinct().size > 1)
            assertTrue(scenes.all { scene -> scene.shapes.all {
                it.x >= 0 && it.y >= 0 && it.x + it.w <= 100 && it.y + it.h <= 100
            } })
        }
    }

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
