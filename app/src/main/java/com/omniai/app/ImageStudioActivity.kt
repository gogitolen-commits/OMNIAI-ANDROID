package com.omniai.app

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import org.json.JSONArray
import java.util.Locale

internal enum class ArtTheme(val label: String, val brief: String) {
    SPACE("Espace", "abstract planetary orbits, stars, and circular celestial bodies"),
    LANDSCAPE("Paysage", "abstract mountains, a sun, and layered geometric hills"),
    GEOMETRY("Art abstrait", "balanced geometric patterns and layered abstract shapes"),
    OCEAN("Océan", "abstract waves, horizon, and geometric sea colors"),
    FLORAL("Botanique", "stylized geometric flowers and leaves")
}

internal enum class ArtPalette(val label: String, val brief: String) {
    COSMIC("Violet et cyan", "deep navy, violet, cyan, pale lavender"),
    WARM("Coucher de soleil", "coral, amber, plum, warm ivory"),
    NATURE("Nature", "forest green, sage, cream, muted teal"),
    MONO("Monochrome", "charcoal, white, silver, gray")
}

internal data class ArtShape(val kind: String, val x: Int, val y: Int, val w: Int, val h: Int, val color: String)
internal data class ArtScene(val background: String, val shapes: List<ArtShape>)

internal fun studioPrompt(theme: ArtTheme, palette: ArtPalette): String {
    val rules = "You design safe abstract nonfigurative geometric illustrations. Output JSON only, no Markdown. " +
        "Format: [\"#RRGGBB\",[[\"r\",x,y,w,h,\"#RRGGBB\"],[\"e\",x,y,w,h,\"#RRGGBB\"],[\"t\",x,y,w,h,\"#RRGGBB\"]]]. " +
        "r=rectangle, e=ellipse, t=triangle. Coordinates are integers on a 100 by 100 canvas. " +
        "Use 5 to 12 shapes. All shapes must fit within canvas; positive widths and heights. " +
        "No people, text, symbols, weapons, private information or other content. Arrange layers back to front. " +
        "Create a visually balanced original abstract illustration with the requested colors."
    return "<|im_start|>system\n$rules<|im_end|>\n<|im_start|>user\nTheme: ${theme.brief}. Palette: ${palette.brief}.<|im_end|>\n" +
        "<|im_start|>assistant\n<think>\n\n</think>\n\n"
}

internal fun parseArtScene(raw: String): ArtScene {
    require(raw.length <= 12000)
    val text = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
    require(text.startsWith("[") && text.endsWith("]"))
    val data = JSONArray(text)
    require(data.length() == 2)
    fun color(value: Any?): String {
        require(value is String && Regex("#[0-9A-Fa-f]{6}").matches(value))
        return value.uppercase(Locale.ROOT)
    }
    fun integer(value: Any?): Int {
        require(value is Int || value is Long)
        val n = (value as Number).toLong()
        require(n in 0..100)
        return n.toInt()
    }
    val bg = color(data.get(0))
    val items = data.getJSONArray(1)
    require(items.length() in 5..12)
    val shapes = (0 until items.length()).map { index ->
        val item = items.getJSONArray(index)
        require(item.length() == 6)
        val kind = item.getString(0)
        require(kind in setOf("r", "e", "t"))
        val x = integer(item.get(1)); val y = integer(item.get(2))
        val w = integer(item.get(3)); val h = integer(item.get(4))
        require(w > 0 && h > 0 && x + w <= 100 && y + h <= 100)
        ArtShape(kind, x, y, w, h, color(item.get(5)))
    }
    require(shapes.any { it.color != bg })
    return ArtScene(bg, shapes)
}

private fun renderArt(scene: ArtScene, width: Int, height: Int): Bitmap {
    require(width in 512..1024 && height in 512..1024)
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.drawColor(Color.parseColor(scene.background))
    canvas.scale(width / 100f, height / 100f)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    scene.shapes.forEach { shape ->
        paint.color = Color.parseColor(shape.color)
        val x = shape.x.toFloat(); val y = shape.y.toFloat()
        val right = x + shape.w; val bottom = y + shape.h
        when (shape.kind) {
            "r" -> canvas.drawRect(x, y, right, bottom, paint)
            "e" -> canvas.drawOval(x, y, right, bottom, paint)
            "t" -> canvas.drawPath(Path().apply {
                moveTo(x + shape.w / 2f, y); lineTo(right, bottom); lineTo(x, bottom); close()
            }, paint)
        }
    }
    return bitmap
}

class ImageStudioActivity : Activity() {
    private var operation: AssistantOperation? = null
    private var generation = 0
    private var image: Bitmap? = null
    private lateinit var preview: ImageView
    private lateinit var status: TextView
    private lateinit var generate: Button
    private lateinit var cancel: Button
    private lateinit var save: Button
    private lateinit var themeChoice: Spinner
    private lateinit var paletteChoice: Spinner
    private lateinit var formatChoice: Spinner
    private var active = false
    private val ai get() = (application as OmniaiApplication).localAi

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (20 * resources.displayMetrics.density).toInt()
            setPadding(p, p, p, p)
            setBackgroundColor(Color.rgb(16, 12, 32))
        }
        fun label(text: String, size: Float = 15f) = TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(Color.rgb(234, 229, 255))
            setPadding(0, 12, 0, 8)
        }.also { column.addView(it) }
        fun button(text: String, action: () -> Unit) = Button(this).apply {
            this.text = text
            setOnClickListener { action() }
        }.also { column.addView(it, -1, -2) }
        fun spinner(title: String, values: List<String>): Spinner {
            label(title)
            return Spinner(this).apply {
                adapter = ArrayAdapter(this@ImageStudioActivity, android.R.layout.simple_spinner_dropdown_item, values)
            }.also { column.addView(it, -1, -2) }
        }
        label("OMNIAI · Studio images", 25f)
        label("Qwen compose une illustration géométrique originale. Le rendu est créé sur ton appareil. Ce mode ne génère pas de photographies.")
        button("Retour à l’assistant vocal") { finish() }
        themeChoice = spinner("Thème", ArtTheme.values().map { it.label })
        paletteChoice = spinner("Palette", ArtPalette.values().map { it.label })
        formatChoice = spinner("Format", listOf("Carré · 768 × 768", "Paysage · 1024 × 576", "Portrait · 576 × 1024"))
        generate = button("Générer une illustration") { createArt() }
        cancel = button("Annuler la génération") { stopGeneration("Génération annulée.") }.apply { isEnabled = false }
        status = label("Prêt. Choisis un thème et une palette.")
        preview = ImageView(this).apply {
            contentDescription = "Aperçu de l’illustration créée"
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            visibility = View.GONE
        }
        column.addView(preview, -1, -2)
        save = button("Enregistrer en PNG") { exportArt() }.apply { isEnabled = false }
        setContentView(ScrollView(this).apply { addView(column); isFillViewport = true })
    }

    override fun onResume() { super.onResume(); active = true }
    override fun onPause() {
        active = false
        if (operation != null) stopGeneration("Génération interrompue.")
        super.onPause()
    }
    override fun onDestroy() {
        operation?.cancel()
        generation++
        preview.setImageDrawable(null)
        image = null
        super.onDestroy()
    }

    private fun createArt() {
        if (!active || operation != null || isDeviceLocked(this)) return
        if (!ai.canGenerate) {
            status.text = "Installe Qwen dans Réglages et modèles IA avant de générer."
            return
        }
        val theme = ArtTheme.values()[themeChoice.selectedItemPosition]
        val palette = ArtPalette.values()[paletteChoice.selectedItemPosition]
        val size = when (formatChoice.selectedItemPosition) {
            1 -> 1024 to 576
            2 -> 576 to 1024
            else -> 768 to 768
        }
        val token = ++generation
        generate.isEnabled = false
        cancel.isEnabled = true
        save.isEnabled = false
        status.text = "Composition par Qwen en cours…"
        operation = ai.generate(studioPrompt(theme, palette), 640) { result ->
            if (!active || token != generation || isFinishing || isDestroyed) return@generate
            operation = null
            generate.isEnabled = true
            cancel.isEnabled = false
            val output = result.mapCatching { renderArt(parseArtScene(it), size.first, size.second) }
            output.onSuccess {
                image = it
                preview.setImageBitmap(it)
                preview.visibility = View.VISIBLE
                status.text = "Illustration IA créée localement."
            }.onFailure { status.text = "Composition non valide ou moteur indisponible. Essaie à nouveau ou choisis le modèle avancé." }
            save.isEnabled = image != null
        }
    }

    private fun stopGeneration(message: String) {
        generation++
        operation?.cancel()
        operation = null
        status.text = message
        generate.isEnabled = true
        cancel.isEnabled = false
        save.isEnabled = image != null
    }

    private fun exportArt() {
        if (image == null) return
        runCatching { startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/png"
            putExtra(Intent.EXTRA_TITLE, "omniai-illustration.png")
        }, 81) }.onFailure { status.text = "Sélecteur de fichiers indisponible." }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 81 || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        val bitmap = image ?: return
        status.text = if (runCatching {
            contentResolver.openOutputStream(uri, "w")?.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } == true
        }.getOrDefault(false)) "PNG enregistré." else "Impossible d’enregistrer le PNG."
    }
}
