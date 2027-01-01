package com.omniai.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PhotoGenerationClientTest {
    @Test fun requestEncodesOnlySupportedParameters() {
        val json = PhotoGenerationRequest("chat noir", "flou", "portrait", seed = 42).encode()
        assertEquals("generate", json.getString("action"))
        assertEquals("chat noir", json.getString("prompt"))
        assertEquals("portrait", json.getString("format"))
        assertEquals(1, json.getInt("count"))
        assertEquals(42, json.getInt("seed"))
        assertFalse(json.has("provider_url"))
        assertTrue(runCatching { PhotoGenerationRequest("chat", count = 5).encode() }.isFailure)
    }

    @Test fun disabledAndReadyStatesAreDistinct() {
        val disabled = JSONObject().put("success", false).put("available", false)
            .put("images", JSONArray()).put("error", "photo_generation_not_configured")
        val result = PhotoGenerationClient.decode(disabled, false)
        assertFalse(result.available)
        assertEquals("photo_generation_not_configured", result.error)
        val ready = JSONObject().put("success", true).put("available", true).put("images", JSONArray())
        assertTrue(PhotoGenerationClient.decode(ready, false).available)
        assertTrue(runCatching { PhotoGenerationClient.decode(ready, true) }.isFailure)
    }

    @Test fun successRequiresExactlyOneSupportedImage() {
        val image = JSONObject().put("base64", "aGVsbG8=").put("mime_type", "image/png")
        val response = JSONObject().put("success", true).put("available", true)
            .put("images", JSONArray().put(image))
        assertEquals("aGVsbG8=", PhotoGenerationClient.decode(response, true).images.single().base64)
        image.put("mime_type", "image/jpeg")
        assertEquals("image/jpeg", PhotoGenerationClient.decode(response, true).images.single().mimeType)
        image.put("mime_type", "text/html")
        assertTrue(runCatching { PhotoGenerationClient.decode(response, true) }.isFailure)
    }
    @Test fun inconsistentStatusIsNotReady() {
        val json = JSONObject().put("success",true).put("available",false).put("images",JSONArray())
        assertTrue(runCatching { PhotoGenerationClient.decode(json,false) }.isFailure)
        json.put("available",true).put("error","invalid_request")
        assertTrue(runCatching { PhotoGenerationClient.decode(json,false) }.isFailure)
    }
}
