package com.omniai.app

import org.junit.Assert.*
import org.junit.Test

class HereticProfileTest {
    private val h = LocalModelProfile.HERETIC
    private val light = LocalModelProfile.LIGHT
    private val mib = 1024L * 1024

    @Test fun pinnedModel() {
        assertEquals(1270807936L, h.modelBytes)
        assertEquals("https://huggingface.co/jordanwoodson/Qwen3.5-2B-heretic-GGUF/resolve/c166d9f30a342a379bbe3299aef938834654e1aa/Qwen3.5-2B-heretic-Q4_K_M.gguf", h.modelUrl)
        assertEquals("dad8a69dddcd64f2221dd06ae5c46baceb31ed9bd0dec330306d77762c377cf1", h.modelHash)
        assertNotEquals(LocalModelProfile.ADVANCED.stem, h.stem)
    }

    @Test fun explicitChoiceAndLowMemory() {
        assertEquals(h, chooseInferenceProfile(h,true,false,2200*mib,false) { true })
        assertEquals(light, chooseInferenceProfile(h,false,false,1500*mib,false) { true })
        assertNull(chooseInferenceProfile(h,false,false,1500*mib,false) { it == h })
        assertNull(chooseInferenceProfile(light,false,false,3000*mib,false) { it == h })
    }

    @Test fun visionRequiresSeparateProfile() {
        assertFalse(h.supportsVision)
        assertFalse(h.memoryAllows(4000*mib,false,true))
        assertNull(chooseInferenceProfile(h,false,true,4000*mib,false) { it == h })
        assertEquals(light, chooseInferenceProfile(h,false,true,4000*mib,false) { true })
    }
}
