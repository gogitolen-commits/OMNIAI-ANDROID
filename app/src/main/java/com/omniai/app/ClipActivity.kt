package com.omniai.app

import android.app.Activity
import android.content.Intent
import android.graphics.Matrix
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import android.widget.*
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.Presentation
import androidx.media3.transformer.*
import java.io.File

internal data class ClipRange(val start: Int, val length: Int) {
    init { require(start in 0..86400 && length in 1..30) }
    val endMs get() = (start + length) * 1000L
    fun scale(timeUs: Long) = 1f + .15f * (timeUs.toFloat() / (length * 1_000_000)).coerceIn(0f, 1f)
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class ClipActivity : Activity() {
    private lateinit var info: TextView
    private lateinit var save: Button
    private lateinit var duration: EditText
    private lateinit var offset: EditText
    private lateinit var mute: CheckBox
    private lateinit var portrait: CheckBox
    private var renderer: Transformer? = null
    private var output: File? = null
    private var copying = false
    private val progress = ProgressHolder()
    private val poll = object : Runnable {
        override fun run() {
            val current = renderer ?: return
            if (isDeviceLocked(this@ClipActivity)) { cancelClip(); return }
            if (current.getProgress(progress) == Transformer.PROGRESS_STATE_AVAILABLE)
                info.text = "Encodage local · ${progress.progress} %"
            info.postDelayed(this, 400)
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 68, 36, 68)
            setBackgroundColor(Palette.background)
        }
        fun label(value: String) = TextView(this).apply {
            text = value
            textSize = 17f
            setTextColor(Palette.accent)
            column.addView(this)
        }
        fun action(value: String, click: () -> Unit) = Button(this).apply {
            isAllCaps = false
            backgroundTintList = null
            background = pressedSurface(Palette.surface,14,Palette.outline)
            setTextColor(Palette.text)
            minHeight = (48*resources.displayMetrics.density).toInt()
            text = value
            setOnClickListener { click() }
            column.addView(this, -1, -2)
        }
        fun number(title: String, initial: String): EditText {
            label(title)
            return EditText(this).apply {
                inputType = android.text.InputType.TYPE_CLASS_NUMBER
                setText(initial)
                column.addView(this)
            }
        }
        label("OMNIAI · Studio vidéo").textSize = 25f
        label("Zoom progressif sur une photo ou extrait vidéo. Montage local sans IA. Garde cet écran ouvert pendant le rendu.")
        duration = number("Durée en secondes · 1 à 30", "5")
        offset = number("Début de l’extrait vidéo en secondes", "0")
        portrait = CheckBox(this).apply { text = "Portrait 480 × 854 au lieu de paysage 854 × 480"; column.addView(this) }
        mute = CheckBox(this).apply { text = "Retirer le son de la vidéo"; column.addView(this) }
        action("Animer une photo") { pick(true) }
        action("Découper une vidéo") { pick(false) }
        info = label("Choisis le fichier avec le sélecteur Android.")
        action("Arrêter le rendu") { if (renderer != null) cancelClip() }
        save = action("Exporter le MP4") {
            runCatching {
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    type = "video/mp4"
                    addCategory(Intent.CATEGORY_OPENABLE)
                    putExtra(Intent.EXTRA_TITLE, "omniai.mp4")
                }, 3)
            }.onFailure { info.text = "Sélecteur de destination indisponible." }
        }.apply { isEnabled = false }
        action("Retour au Studio") { finish() }
        setContentView(ScrollView(this).apply { addView(column) })
    }

    private fun pick(photo: Boolean) {
        if (renderer != null || copying) return
        runCatching {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                type = if (photo) "image/*" else "video/*"
                addCategory(Intent.CATEGORY_OPENABLE)
            }, if (photo) 1 else 2)
        }.onFailure { info.text = "Sélecteur indisponible." }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || renderer != null || copying) return
        val uri = data?.data?.takeIf { it.scheme == "content" } ?: return
        if (requestCode == 3) {
            val file = output ?: return
            copying = true
            save.isEnabled = false
            Thread({
                val ok = runCatching {
                    requireNotNull(contentResolver.openOutputStream(uri, "wt")).use { out ->
                        file.inputStream().use { input -> check(input.copyTo(out) == file.length()) }
                    }
                }.isSuccess
                runOnUiThread {
                    copying = false
                    if (isDestroyed || isFinishing) file.delete()
                    else {
                        save.isEnabled = true
                        info.text = if (ok) "MP4 exporté." else "Échec de copie. Vérifie le fichier de destination."
                    }
                }
            }, "omniai-clip-copy").start()
            return
        }
        val photo = requestCode == 1
        val range = runCatching {
            ClipRange(if (photo) 0 else offset.text.toString().toInt(), duration.text.toString().toInt())
        }.getOrNull() ?: run { info.text = "Durée ou début invalide."; return }
        output?.delete()
        save.isEnabled = false
        runCatching { render(uri, photo, range) }.onFailure { cancelClip("Rendu indisponible sur cet appareil.") }
    }

    private fun render(uri: Uri, photo: Boolean, range: ClipRange) {
        val file = File.createTempFile("clip-", ".mp4", cacheDir)
        output = file
        val item = MediaItem.Builder().setUri(uri)
        if (photo) item.setImageDurationMs(range.endMs)
        else item.setClippingConfiguration(MediaItem.ClippingConfiguration.Builder()
            .setStartPositionMs(range.start * 1000L).setEndPositionMs(range.endMs).build())
        val effects = mutableListOf<androidx.media3.common.Effect>()
        effects.add(Presentation.createForWidthAndHeight(if (portrait.isChecked) 480 else 854,
            if (portrait.isChecked) 854 else 480, Presentation.LAYOUT_SCALE_TO_FIT))
        if (photo) effects.add(MatrixTransformation { time ->
            val scale = range.scale(time)
            Matrix().apply { setScale(scale, scale) }
        })
        val clip = EditedMediaItem.Builder(item.build()).setRemoveAudio(photo || mute.isChecked)
            .setEffects(Effects(emptyList(), effects))
        if (photo) clip.setFrameRate(24)
        val task = Transformer.Builder(this).setVideoMimeType(MimeTypes.VIDEO_H264)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    if (output !== file || renderer == null) return
                    if (file.length() == 0L || exportResult.videoFrameCount <= 0) {
                        cancelClip("Aucune image vidéo reçue.")
                        return
                    }
                    renderer = null
                    info.removeCallbacks(poll)
                    save.isEnabled = true
                    info.text = "Extrait prêt · ${file.length() / 1024} Kio. Exporte-le avant de quitter ou de recommencer."
                }
                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    if (output === file) cancelClip("Échec du rendu · ${exportException.errorCodeName}")
                }
            }).build()
        renderer = task
        info.text = "Préparation du rendu…"
        task.start(clip.build(), file.absolutePath)
        info.post(poll)
    }

    private fun cancelClip(message: String = "Rendu interrompu.") {
        val task = renderer
        renderer = null
        info.removeCallbacks(poll)
        runCatching { task?.cancel() }
        output?.delete()
        output = null
        save.isEnabled = false
        info.text = message
    }

    override fun onStop() {
        if (renderer != null) cancelClip()
        super.onStop()
    }

    override fun onDestroy() {
        if (!copying) cancelClip()
        super.onDestroy()
    }
}
