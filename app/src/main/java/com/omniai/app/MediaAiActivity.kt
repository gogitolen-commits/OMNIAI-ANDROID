package com.omniai.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.View
import android.view.WindowManager
import android.widget.*
import org.json.JSONObject
import java.io.File

internal fun mediaMode(message: String): String? {
    val text = VoiceCommands.normalize(wakeCommand(message) ?: message)
        .removePrefix("peux tu ").removePrefix("pourrais tu ")
    return when {
        Regex("""^(genere|cree|fais|produis)( moi)? (une |la )?video\b""").containsMatchIn(text) ->
            if (Regex("""\b(photo|image)\b""").containsMatchIn(text)) "image_video" else "text_video"
        Regex("""^anime (cette |ma |la |une )?(image|photo)\b""").containsMatchIn(text) -> "image_video"
        Regex("""^(transforme|modifie|retouche) (cette |ma |la |une )?video\b""").containsMatchIn(text) -> "video_edit"
        Regex("""^(transforme|modifie|retouche) (cette |ma |la |une )?(image|photo)\b""").containsMatchIn(text) -> "image_edit"
        else -> null
    }
}

internal fun mediaIntent(context: Context, mode: String, text: String) =
    Intent(context, MediaAiActivity::class.java).putExtra("mode", mode).putExtra("prompt", text.take(600))

class MediaAiActivity : Activity() {
    private val modes = listOf("text_video", "image_video", "video_edit", "image_edit", "photo")
    private val cloud get() = (application as OmniaiApplication).cloud
    private val main = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private lateinit var prompt: EditText
    private lateinit var choice: Spinner
    private lateinit var save: Button
    private lateinit var start: Button
    private lateinit var image: ImageView
    private lateinit var video: VideoView
    private var revision = 0
    private var task: AssistantOperation? = null
    private var job: String? = null
    private var account = ""
    private var mode = ""
    private var output: File? = null
    private var source: Uri? = null
    private var attempts = 0

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 80, 36, 80)
            setBackgroundColor(Palette.background)
        }
        fun button(title: String, action: () -> Unit) = Button(this).apply {
            text = title
            isAllCaps = false
            backgroundTintList = null
            background = pressedSurface(Palette.surface,14,Palette.outline)
            setTextColor(Palette.text)
            minHeight = (48*resources.displayMetrics.density).toInt()
            setOnClickListener { action() }
            column.addView(this)
        }
        status = TextView(this).apply {
            textSize = 17f
            setTextColor(Palette.accent)
            text = "Studio IA · serveur externe requis. Aucune génération avant ton accord."
            column.addView(this)
        }
        choice = Spinner(this).apply {
            adapter = ArrayAdapter(this@MediaAiActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("Texte → vidéo", "Animer une image", "Transformer une vidéo", "Retoucher une image", "Photo réaliste"))
            setSelection(modes.indexOf(intent.getStringExtra("mode")).coerceAtLeast(0))
            column.addView(this)
        }
        prompt = EditText(this).apply {
            hint = "Décris ta scène originale ou la modification"
            filters = arrayOf(android.text.InputFilter.LengthFilter(600))
            setText(intent.getStringExtra("prompt"))
            column.addView(this)
        }
        start = button("Vérifier le moteur et continuer") {
            if (task == null && prompt.text.isNotBlank()) begin()
            else status.text = "Saisis une consigne."
        }
        button("Arrêter") { stopJob("Demande arrêtée.") }
        image = ImageView(this).apply { visibility = View.GONE; column.addView(this, -1, 560) }
        video = VideoView(this).apply {
            visibility = View.GONE
            setMediaController(MediaController(this@MediaAiActivity))
            setOnErrorListener { _, _, _ -> status.text = "Lecture impossible sur cet appareil."; true }
            column.addView(this, -1, 560)
        }
        save = button("Exporter") {
            val file = output ?: return@button
            val png = file.extension == "png"
            runCatching { startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT)
                .setType(if (png) "image/png" else "video/mp4")
                .putExtra(Intent.EXTRA_TITLE, "omniai." + file.extension), 2) }
                .onFailure { status.text = "Export indisponible." }
        }.apply { isEnabled = false }
        button("Retour") { finish() }
        setContentView(ScrollView(this).apply { addView(column) })
    }

    private fun begin() {
        if (cloud.owner == GUEST) { status.text = "Connecte-toi à OMNIAI."; return }
        if (isDeviceLocked(this)) return
        account = cloud.owner
        mode = modes[choice.selectedItemPosition]
        video.stopPlayback()
        video.visibility = View.GONE
        image.setImageDrawable(null)
        image.visibility = View.GONE
        output?.delete()
        output = null
        save.isEnabled = false
        attempts = 0
        start.isEnabled = false
        choice.isEnabled = false
        prompt.isEnabled = false
        task = AssistantOperation()
        status.text = "Vérification du moteur…"
        request("status") { result ->
            if (!result.optBoolean("available")) stopJob("Modèle absent ou moteur non configuré pour ton compte.")
            else if (mode in listOf("image_video","video_edit","image_edit")) {
                status.text = "Choisis une source de 3 Mo maximum."
                runCatching { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(if (mode == "video_edit") "video/mp4" else "image/*"), 1) }
                    .onFailure { stopJob("Sélecteur indisponible.") }
            } else consent()
        }
    }

    private fun consent() {
        AlertDialog.Builder(this).setTitle("Lancer le rendu distant ?")
            .setMessage("La consigne et le fichier choisi, métadonnées incluses, seront transmis par Supabase au serveur de calcul. Utilise uniquement des créations originales sans données privées. Le rendu vidéo est court et silencieux.")
            .setNegativeButton("Annuler") { _, _ -> stopJob("Annulé.") }
            .setOnCancelListener { stopJob("Annulé.") }
            .setPositiveButton("Continuer") { _, _ ->
                val id = revision
                val uri = source
                status.text = "Préparation…"
                Thread({
                    val encoded = runCatching {
                        if (uri == null) "" else requireNotNull(contentResolver.openInputStream(uri)).use { stream ->
                            val bytes = java.io.ByteArrayOutputStream()
                            val buffer = ByteArray(16384)
                            while (true) {
                                val count = stream.read(buffer)
                                if (count < 0) break
                                require(bytes.size() + count <= 3000000)
                                bytes.write(buffer, 0, count)
                            }
                            Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
                        }
                    }.getOrNull()
                    main.post {
                        if (id != revision || task == null) return@post
                        if (encoded == null) stopJob("Fichier illisible ou supérieur à 3 Mo.")
                        else request("start", encoded) { result ->
                            job = result.getString("id")
                            status.text = "Génération en cours…"
                            poll()
                        }
                    }
                }, "omniai-source").start()
            }.show()
    }

    private fun request(action: String, encoded: String = "", done: (JSONObject) -> Unit) {
        val current = task ?: return
        if (cloud.owner != account || isDeviceLocked(this)) return stopJob("Session interrompue.")
        val payload = JSONObject().put("mode",mode).put("action",action).put("id",job)
        if (action == "start") payload.put("prompt",prompt.text.toString()).put("source",encoded)
        cloud.requestMedia(account, payload, current) { reply ->
            if (task !== current) return@requestMedia
            if (cloud.owner != account || isDeviceLocked(this)) return@requestMedia stopJob("Session interrompue.")
            val result = reply.getOrNull()
            when (result?.optString("error")) {
                "not_configured" -> stopJob("Moteur non configuré pour ce compte.")
                "busy" -> stopJob("Serveur occupé. Réessaie plus tard.")
                "" -> runCatching { done(requireNotNull(result)) }.onFailure { stopJob("Réponse invalide.") }
                else -> stopJob("Serveur IA indisponible. Vérifie la connexion et la configuration.")
            }
        }
    }

    private fun poll() {
        if (++attempts > 180) return stopJob("Délai dépassé.")
        main.postDelayed({
            request("poll") { response ->
                when (response.optString("state")) {
                    "queued", "running" -> poll()
                    "ready" -> acceptFile(response)
                    else -> stopJob("Génération échouée ou expirée.")
                }
            }
        }, 5000)
    }

    private fun acceptFile(response: JSONObject) {
        val id = revision
        val png = mode in listOf("photo","image_edit")
        Thread({
            var decoded: android.graphics.Bitmap? = null
            val file = runCatching {
                val bytes = Base64.decode(response.getString("data"), Base64.DEFAULT)
                require(bytes.size in 1..5000000)
                File.createTempFile("render-", if (png) ".png" else ".mp4", cacheDir).apply {
                    try {
                        writeBytes(bytes)
                        if (png) {
                            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeFile(path, bounds)
                            require(bounds.outMimeType == "image/png" && bounds.outWidth in 1..2048 && bounds.outHeight in 1..2048)
                            decoded = requireNotNull(BitmapFactory.decodeFile(path))
                        } else {
                            val reader = android.media.MediaMetadataRetriever()
                            try {
                                reader.setDataSource(path)
                                require(reader.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes")
                            } finally { reader.release() }
                        }
                    } catch (e: Exception) { delete(); throw e }
                }
            }.getOrNull()
            main.post {
                if (id != revision || isDeviceLocked(this) || cloud.owner != account) {
                    decoded?.recycle()
                    file?.delete()
                    if (id == revision) stopJob("Session interrompue.")
                    return@post
                }
                if (file == null) return@post stopJob("Média invalide.")
                if (png) {
                    val bitmap = decoded
                    if (bitmap == null) { file.delete(); return@post stopJob("Image invalide.") }
                    image.setImageBitmap(bitmap)
                    image.visibility = View.VISIBLE
                } else {
                    video.visibility = View.VISIBLE
                    video.setVideoPath(file.path)
                    video.start()
                }
                output = file
                save.isEnabled = true
                stopJob("Rendu reçu. Vérifie-le avant de l’exporter.")
            }
        }, "omniai-result").start()
    }

    private fun stopJob(message: String) {
        revision++
        main.removeCallbacksAndMessages(null)
        task?.cancel()
        task = null
        job?.let {
            cloud.requestMedia(account, JSONObject().put("mode",mode).put("id",it).put("action","cancel"), AssistantOperation()) {}
        }
        job = null
        source = null
        start.isEnabled = true
        prompt.isEnabled = true
        choice.isEnabled = true
        status.text = message
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data?.takeIf { resultCode == RESULT_OK && it.scheme == "content" }
        if (requestCode == 1 && task != null) {
            if (uri == null) stopJob("Annulé.") else { source = uri; consent() }
        } else if (requestCode == 2 && uri != null) {
            val file = output ?: return
            val destination = uri
            Thread({
                val ok = runCatching {
                    requireNotNull(contentResolver.openOutputStream(destination,"wt")).use { out ->
                        file.inputStream().use { check(it.copyTo(out) == file.length()) }
                    }
                }.isSuccess
                runOnUiThread { status.text = if (ok) "Export terminé." else "Échec de l’export." }
            }, "omniai-export").start()
        }
    }

    override fun onDestroy() {
        stopJob("Fermé.")
        video.stopPlayback()
        output?.delete()
        super.onDestroy()
    }
}
