package com.omniai.app

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import com.google.mediapipe.framework.image.BitmapExtractor
import com.google.mediapipe.tasks.vision.imagegenerator.ImageGenerator
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ThreadLocalRandom

// Experimental only: the converted, reviewed model is deliberately not bundled or downloaded.
internal object StudioDiffusion {
    val included = true
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    fun generate(context: Context, theme: ArtTheme, palette: ArtPalette,
        progress: (Int, Int) -> Unit, done: (Result<Bitmap>) -> Unit): AssistantOperation {
        val request = AssistantOperation()
        val app = context.applicationContext
        worker.execute {
            val result = runCatching {
                check(!request.canceled)
                check(Build.SUPPORTED_ABIS.contains("arm64-v8a")) { "ARM64 requis." }
                val memory = app.getSystemService(ActivityManager::class.java)
                val info = ActivityManager.MemoryInfo().also(memory::getMemoryInfo)
                check(info.totalMem >= 7L * 1024 * 1024 * 1024 && info.availMem >= 3L * 1024 * 1024 * 1024 && !info.lowMemory) {
                    "RAM insuffisante pour ce moteur expérimental."
                }
                val power = app.getSystemService(PowerManager::class.java)
                check(!power.isPowerSaveMode) { "Désactive le mode économie d’énergie pour cette opération ou utilise le studio léger." }
                val model = File(app.noBackupFilesDir, "diffusion-model")
                val manifest = runCatching {
                    app.assets.open("diffusion-weights.sha256").bufferedReader().use { reader ->
                        val result = StringBuilder()
                        val chars = CharArray(2048)
                        while (true) {
                            val count = reader.read(chars)
                            if (count < 0) break
                            check(result.length + count <= 16_384)
                            result.append(chars, 0, count)
                        }
                        result.toString()
                    }
                }.getOrElse { error("Modèle de diffusion : aucun catalogue de poids validés dans cette version.") }
                val weights = parseDiffusionManifest(manifest)
                verifyDiffusionWeights(model, weights) { request.canceled }
                val scene = when (theme) {
                    ArtTheme.SPACE -> "a distant planet with stars and nebulae, astronomical landscape"
                    ArtTheme.LANDSCAPE -> "a peaceful mountain landscape with trees and sunlight, nature photography"
                    ArtTheme.GEOMETRY -> "abstract geometric sculpture with layered shapes, studio lighting"
                    ArtTheme.OCEAN -> "a tranquil ocean horizon and rocky coastline, nature photography"
                    ArtTheme.FLORAL -> "a botanical still life of flowers and green leaves, macro photography"
                }
                val prompt = "$scene, ${palette.brief}, detailed composition, no people"
                val options = ImageGenerator.ImageGeneratorOptions.builder()
                    .setImageGeneratorModelDirectory(model.absolutePath)
                    .build()
                val generator = ImageGenerator.createFromOptions(app, options)
                try {
                    val steps = 20
                    generator.setInputs(prompt, steps, ThreadLocalRandom.current().nextInt(1, Int.MAX_VALUE))
                    var bitmap: Bitmap? = null
                    for (step in 1..steps) {
                        check(!request.canceled)
                        if (Build.VERSION.SDK_INT >= 29) check(power.currentThermalStatus < 4) { "Téléphone trop chaud." }
                        val frame = generator.execute(step == steps)
                        if (step == steps) {
                            val generated = frame?.generatedImage() ?: error("Aucune image produite.")
                            try {
                                bitmap = BitmapExtractor.extract(generated).copy(Bitmap.Config.ARGB_8888, false)
                            } finally { generated.close() }
                        }
                        main.post { if (!request.canceled) progress(step, steps) }
                    }
                    checkNotNull(bitmap)
                } finally {
                    generator.close()
                }
            }
            main.post { if (!request.canceled) done(result) }
        }
        return request
    }
}
