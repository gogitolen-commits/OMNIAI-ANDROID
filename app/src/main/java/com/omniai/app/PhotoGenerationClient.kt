package com.omniai.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import org.json.JSONObject

internal data class PhotoGenerationRequest(
    val prompt: String, val negativePrompt: String = "", val format: String = "square",
    val count: Int = 1, val seed: Int? = null, val steps: Int = 4
) {
    fun encode(): JSONObject {
        require(prompt.isNotBlank() && prompt.length <= 600 && negativePrompt.length <= 100)
        require(format in setOf("square", "portrait", "landscape") && count == 1 && steps in setOf(4, 8))
        require(seed == null || seed >= 0)
        return JSONObject().put("action", "generate").put("prompt", prompt).put("negative_prompt", negativePrompt)
            .put("format", format).put("count", count).put("steps", steps).apply { seed?.let { put("seed", it) } }
    }
}

internal data class GeneratedPhoto(val base64: String, val mimeType: String) {
    fun bitmap(): Bitmap {
        require(mimeType in setOf("image/png", "image/jpeg") && base64.length in 1..4_000_000)
        val bytes = Base64.decode(base64, Base64.NO_WRAP)
        require(bytes.size <= 3_000_000)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        require(bounds.outWidth in 1..2048 && bounds.outHeight in 1..2048 && bounds.outMimeType == mimeType)
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("Image invalide.")
    }
}

internal data class PhotoGenerationResponse(val success: Boolean, val available: Boolean,
    val images: List<GeneratedPhoto>, val error: String?, val provider: String?, val latencyMs: Long)

internal object PhotoGenerationClient {
    fun decode(json: JSONObject, generation: Boolean): PhotoGenerationResponse {
        val success = json.getBoolean("success")
        val available = json.getBoolean("available")
        val list = json.getJSONArray("images")
        require(list.length() <= 1)
        val images = (0 until list.length()).map {
            val image = list.getJSONObject(it)
            val data = image.getString("base64")
            require(data.length in 1..4_000_000 && image.getString("mime_type") in setOf("image/png", "image/jpeg"))
            GeneratedPhoto(data, image.getString("mime_type"))
        }
        require(!success || (available && json.isNull("error")))
        require(json.optLong("latency_ms") >= 0)
        require(if (success && generation) available && images.size == 1 else images.isEmpty())
        return PhotoGenerationResponse(success, available, images, json.optString("error").takeIf { it.isNotBlank() && it != "null" },
            json.optString("provider").takeIf { it.isNotBlank() && it != "null" }, json.optLong("latency_ms"))
    }

    fun errorMessage(code: String?): String = when (code) {
        "photo_generation_not_configured" -> "Moteur photo non configuré. Les illustrations locales restent disponibles."
        "photo_subject_not_supported" -> "Essai photo limité aux animaux, paysages et objets proposés. Essaie : chat noir, montagne, fleurs."
        "negative_prompt_not_supported" -> "À éviter : flou, texte, filigrane, ou flou et texte."
        "photo_quota_unavailable" -> "Quota photo indisponible. Aucun nouvel essai automatique."
        "authentication_required", "account_required" -> "Connecte-toi à ton compte OMNIAI."
        else -> "Moteur photo indisponible ou réponse invalide. Vérifie la connexion."
    }
}
