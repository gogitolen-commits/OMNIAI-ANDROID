package com.omniai.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.Executors

class ScreenImageActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var resultView: TextView
    private var report: ScreenReport? = null
    private var recognizer: TextRecognizer? = null
    private var generation = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(22), dp(22), dp(22))
        }
        val root = ScrollView(this).apply {
            background = GalaxyBackground()
            addView(panel)
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        panel.addView(label("Analyse d’image", 28f, Palette.text))
        panel.addView(label("Sélectionne une image pour lire le texte sur cet appareil.", 15f, Palette.muted))
        addButton(panel, "Choisir une image", true) { selectImage() }
        addButton(panel, "Résumé") { report?.let { resultView.text = it.answer("résume") } }
        addButton(panel, "Explication") { report?.let { resultView.text = it.answer("explique") } }
        addButton(panel, "Traduire") { chooseLanguage() }
        addButton(panel, "Arrêter et effacer") { stop(clear = true) }
        resultView = label("", 16f, Palette.text).apply { setTextIsSelectable(true) }
        panel.addView(resultView, -1, -2)
        setContentView(root)
    }

    override fun onDestroy() {
        stop(clear = false)
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun selectImage() {
        try {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("image/*"), SELECT_IMAGE)
        } catch (_: ActivityNotFoundException) {
            resultView.text = "Le sélecteur d’images Android est indisponible."
        }
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (request != SELECT_IMAGE || result != RESULT_OK) return
        val uri = data?.data?.takeIf { it.scheme == "content" } ?: return
        scan(uri)
    }

    private fun scan(uri: Uri) {
        stop(clear = false)
        val id = generation
        resultView.text = "Lecture locale en cours…"
        worker.execute {
            val image = runCatching {
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
                require(options.outWidth > 0 && options.outHeight > 0 && options.outWidth.toLong() * options.outHeight <= 12_000_000)
                InputImage.fromFilePath(this, uri)
            }
            runOnUiThread {
                if (id != generation || isDestroyed) return@runOnUiThread
                val input = image.getOrNull()
                if (input == null) {
                    resultView.text = "Image illisible ou trop grande pour l’analyse locale."
                    return@runOnUiThread
                }
                val reader = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                recognizer = reader
                reader.process(input).addOnCompleteListener { response ->
                    if (recognizer == reader) {
                        reader.close()
                        recognizer = null
                    }
                    if (id != generation || isDestroyed) return@addOnCompleteListener
                    if (!response.isSuccessful) {
                        resultView.text = "La lecture du texte a échoué."
                        return@addOnCompleteListener
                    }
                    val raw = response.result.text
                    if (raw.isBlank() || ScreenPrivacy.blocksText(raw)) {
                        resultView.text = "Aucun texte exploitable, ou contenu sensible détecté."
                        return@addOnCompleteListener
                    }
                    val items = raw.lineSequence().map(String::trim).filter(String::isNotEmpty)
                        .take(24).map { VisibleItem(it.take(180)) }.toList()
                    val analysis = ScreenReport("Image sélectionnée", items)
                    report = analysis
                    resultView.text = analysis.excerpt()
                }
            }
        }
    }

    private fun chooseLanguage() {
        val source = report?.excerpt() ?: return
        val languages = arrayOf("Français", "English", "Español", "Deutsch", "Italiano")
        val tags = listOf("fr", "en", "es", "de", "it")
        AlertDialog.Builder(this).setTitle("Traduire l’image").setItems(languages) { _, selected ->
            val id = generation
            resultView.text = "Traduction locale en cours…"
            translateLocally(source, tags[selected]) { translated ->
                if (id == generation && !isDestroyed) {
                    resultView.text = translated.getOrElse { it.message.orEmpty() }
                }
            }
        }.show()
    }

    private fun stop(clear: Boolean) {
        generation++
        recognizer?.close()
        recognizer = null
        report = null
        if (clear) resultView.text = ""
    }

    private fun label(value: String, size: Float, color: Int) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        setPadding(0, dp(8), 0, dp(10))
    }

    private fun addButton(parent: LinearLayout, title: String, primary: Boolean = false, action: () -> Unit) {
        parent.addView(Button(this).apply {
            text = title
            isAllCaps = false
            minHeight = dp(48)
            setTextColor(if (primary) Palette.onCyan else Palette.text)
            backgroundTintList = null
            background = if (primary) pressedSurface(Palette.cyan, 16) else neonPanel(16)
            setOnClickListener { action() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
    }

    private fun dp(value: Int) = (resources.displayMetrics.density * value).toInt()

    companion object {
        private const val SELECT_IMAGE = 43
    }
}
