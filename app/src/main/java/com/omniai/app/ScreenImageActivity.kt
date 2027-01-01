package com.omniai.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

class ScreenImageActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var resultView: TextView
    private var report: ScreenReport? = null
    private var scanTask: Future<*>? = null
    private var analysisTask: AssistantOperation? = null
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
        panel.addView(label("Analyse d’image et de document", 28f, Palette.text))
        panel.addView(label("Lis une image, un fichier texte ou les trois premières pages d’un PDF sur cet appareil.", 15f, Palette.muted))
        addButton(panel, "Choisir un fichier", true) { selectImage() }
        addButton(panel, "Décrire les éléments visuels") { explain("Décris ce qui est visible. Sépare le texte lu des catégories d’image probables.") }
        addButton(panel, "Résumé") { explain("Résume ce document.") }
        addButton(panel, "Explication") { explain("Explique ce document, notamment les erreurs visibles.") }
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
                .setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "application/pdf", "text/plain")), SELECT_IMAGE)
        } catch (_: ActivityNotFoundException) {
            resultView.text = "Le sélecteur de fichiers Android est indisponible."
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
        scanTask = worker.submit {
            val result = runCatching {
                when (val type = contentResolver.getType(uri)) {
                    "application/pdf" -> "PDF sélectionné · premières pages" to scanPdf(uri)
                    "text/plain" -> "Texte sélectionné" to scanText(uri)
                    else -> {
                        require(type?.startsWith("image/") == true)
                        "Image sélectionnée" to scanImage(uri)
                    }
                }
            }
            runOnUiThread {
                if (id != generation || isDestroyed) return@runOnUiThread
                result.onSuccess { (name, raw) ->
                    if (raw.isBlank() || ScreenPrivacy.blocksText(raw)) {
                        resultView.text = "Aucun texte exploitable, ou contenu sensible détecté."
                        return@onSuccess
                    }
                    val items = raw.lineSequence().map(String::trim).filter(String::isNotEmpty)
                        .take(24).map { VisibleItem(it.take(180)) }.toList()
                    val document = ScreenReport(name, items)
                    report = document
                    resultView.text = document.excerpt()
                }.onFailure {
                    resultView.text = "Fichier illisible, protégé, trop grand ou incompatible."
                }
            }
        }
    }

    private fun scanImage(uri: Uri): String {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        require(bounds.outWidth > 0 && bounds.outHeight > 0 && bounds.outWidth.toLong() * bounds.outHeight <= 12_000_000)
        val image = InputImage.fromFilePath(this, uri)
        val text = reader().use { recognize(it, image) }
        if (ScreenPrivacy.blocksText(text) || Thread.currentThread().isInterrupted) return ""
        val categories = ImageLabeling.getClient(ImageLabelerOptions.Builder().setConfidenceThreshold(0.72f).build()).use {
            runCatching {
                Tasks.await(it.process(image), 12, TimeUnit.SECONDS)
                    .sortedByDescending { label -> label.confidence }.take(4).map { label -> label.text }
            }.getOrDefault(emptyList())
        }
        return buildList {
            if (categories.isNotEmpty()) add("Catégories visuelles probables : " + categories.joinToString(", "))
            if (text.isNotBlank()) add(text)
        }.joinToString("\n")
    }

    private fun scanText(uri: Uri): String =
        checkNotNull(contentResolver.openInputStream(uri)).bufferedReader(Charsets.UTF_8).use {
            val chars = CharArray(8193)
            var offset = 0
            while (offset < chars.size) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                val count = it.read(chars, offset, chars.size - offset)
                if (count < 0) break
                offset += count
            }
            require(offset < chars.size)
            String(chars, 0, offset)
        }

    private fun scanPdf(uri: Uri): String {
        val file = checkNotNull(contentResolver.openFileDescriptor(uri, "r"))
        val pdf = try {
            require(file.statSize in 1..25_000_000L)
            PdfRenderer(file)
        } catch (error: Exception) {
            file.close()
            throw error
        }
        return pdf.use { document ->
            reader().use { ocr ->
                (0 until minOf(document.pageCount, 3)).joinToString("\n") { index ->
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    document.openPage(index).use { page ->
                        val scale = minOf(2.0, 1400.0 / maxOf(page.width, page.height))
                        val width = (page.width * scale).toInt().coerceAtLeast(1)
                        val height = (page.height * scale).toInt().coerceAtLeast(1)
                        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        recognize(ocr, InputImage.fromBitmap(bitmap, 0))
                    }
                }
            }
        }
    }

    private fun reader(): TextRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    private fun recognize(ocr: TextRecognizer, input: InputImage): String =
        Tasks.await(ocr.process(input), 20, TimeUnit.SECONDS).text

    private fun explain(question: String) {
        val document = report ?: return
        val model = (application as OmniaiApplication).localAi
        val fallback = document.answer(question)
        analysisTask?.cancel()
        if (!model.ready) {
            resultView.text = fallback
            return
        }
        val id = ++generation
        resultView.text = "Analyse locale en cours…"
        analysisTask = model.generate(screenAnalysisPrompt(question, document.source, document.excerpt()), 112) {
            if (id == generation && !isDestroyed) resultView.text = it.getOrDefault(fallback)
        }
    }

    private fun chooseLanguage() {
        val source = report?.excerpt() ?: return
        val languages = arrayOf("Français", "English", "Español", "Deutsch", "Italiano", "Português", "العربية")
        val tags = listOf("fr", "en", "es", "de", "it", "pt", "ar")
        AlertDialog.Builder(this).setTitle("Traduire le texte").setItems(languages) { _, selected ->
            analysisTask?.cancel()
            val id = ++generation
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
        scanTask?.cancel(true)
        scanTask = null
        analysisTask?.cancel()
        analysisTask = null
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
