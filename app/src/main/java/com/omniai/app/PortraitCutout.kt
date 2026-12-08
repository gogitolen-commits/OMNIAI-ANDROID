package com.omniai.app

import android.graphics.Bitmap
import android.graphics.Color
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions

internal fun blendPortraitPixel(pixel: Int, confidence: Float, background: Int?): Int {
    val coverage = if (confidence.isFinite()) confidence.coerceIn(0f, 1f) else 0f
    val alpha = ((pixel ushr 24 and 255) * coverage + 0.5f).toInt().coerceIn(0,255)
    if (background == null) return (pixel and 0x00ffffff) or (alpha shl 24)
    fun blend(shift: Int): Int {
        val fg = pixel ushr shift and 255
        val bg = background ushr shift and 255
        return (fg * alpha + bg * (255 - alpha) + 127) / 255
    }
    return (255 shl 24) or (blend(16) shl 16) or (blend(8) shl 8) or blend(0)
}

internal object PortraitCutout {
    fun process(source: Bitmap, background: Int?, callback: (Result<Bitmap>) -> Unit) {
        require(source.width in 1..1024 && source.height in 1..1024)
        val options = SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
            .build()
        val segmenter = Segmentation.getClient(options)
        val input = InputImage.fromBitmap(source, 0)
        try {
            segmenter.process(input).addOnCompleteListener { task ->
                val result = runCatching {
                    if (!task.isSuccessful) throw (task.exception ?: IllegalStateException("Détourage indisponible"))
                    val mask = task.result ?: error("Masque absent")
                    require(mask.width == source.width && mask.height == source.height)
                    val count = source.width * source.height
                    val buffer = mask.buffer
                    buffer.rewind()
                    require(buffer.remaining() >= count * 4)
                    val pixels = IntArray(count)
                    source.getPixels(pixels, 0, source.width, 0, 0, source.width, source.height)
                    var found = false
                    for (i in pixels.indices) {
                        val confidence = buffer.float
                        if (confidence.isFinite() && confidence > .65f) found = true
                        pixels[i] = blendPortraitPixel(pixels[i], confidence, background)
                    }
                    check(found) { "Aucune personne détectée." }
                    Bitmap.createBitmap(pixels, source.width, source.height, Bitmap.Config.ARGB_8888)
                }
                segmenter.close()
                callback(result)
            }
        } catch (failure: Exception) {
            segmenter.close()
            callback(Result.failure(failure))
        }
    }
}
