package com.omniai.app

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.app.AlertDialog
import java.io.File
import java.util.UUID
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

internal enum class StudioEngine(val label: String) {
    QWEN("IA locale · Qwen"), TEMPLATES("Composition rapide · sans IA"), DIFFUSION("Diffusion locale · expérimentale"), PHOTO("Photo réaliste · en ligne")
}

internal fun templateScene(theme: ArtTheme, palette: ArtPalette, seed: Long): ArtScene {
    val colors = when (palette) {
        ArtPalette.COSMIC -> listOf("#101020", "#45349A", "#65DBEB", "#B9A3FF", "#EEEEFF")
        ArtPalette.WARM -> listOf("#2C162C", "#B84F65", "#FFB354", "#E97C74", "#FFE5BA")
        ArtPalette.NATURE -> listOf("#142B26", "#315E4C", "#76A899", "#C1D1AC", "#F4EED6")
        ArtPalette.MONO -> listOf("#17191D", "#46494D", "#888E96", "#C5CCD3", "#F5F5F5")
    }
    val r = java.util.Random(seed)
    val shapes = mutableListOf<ArtShape>()
    fun shape(kind: String, x: Int, y: Int, w: Int, h: Int, c: Int) {
        shapes.add(ArtShape(kind, x, y, w, h, colors[c]))
    }
    when (theme) {
        ArtTheme.SPACE -> {
            shape("e", 18, 21, 54, 54, 1)
            shape("e", 24, 26, 42, 42, 2)
            shape("e", 58, 52, 24, 24, 3)
            repeat(8) { shape("e", r.nextInt(95), r.nextInt(95), 2 + r.nextInt(3), 2 + r.nextInt(3), 4) }
        }
        ArtTheme.LANDSCAPE -> {
            shape("e", 12 + r.nextInt(62), 5 + r.nextInt(14), 23, 23, 4)
            shape("t", 0, 23, 75, 69, 1)
            shape("t", 38, 36, 62, 57, 2)
            shape("t", 0, 45, 60, 55, 3)
            shape("r", 0, 87, 100, 13, 1)
        }
        ArtTheme.OCEAN -> {
            shape("e", 64, 13, 20, 20, 4)
            shape("r", 0, 52, 100, 48, 1)
            repeat(6) { i -> shape("e", r.nextInt(21), 55 + i * 6, 80, 7, 2 + i % 2) }
        }
        ArtTheme.FLORAL -> {
            shape("r", 48, 44, 4, 50, 2)
            repeat(5) { shape("e",r.nextInt(90),r.nextInt(88),5,5,1) }
            shape("e", 22, 59, 29, 12, 2)
            shape("e", 49, 67, 29, 13, 2)
            shape("e", 33, 14, 23, 30, 3)
            shape("e", 45, 14, 23, 30, 3)
            shape("e", 39, 27, 22, 22, 4)
        }
        ArtTheme.GEOMETRY -> repeat(10) { i ->
            val w = 12 + r.nextInt(28); val h = 12 + r.nextInt(28)
            shape(listOf("r","e","t")[i % 3], r.nextInt(101 - w), r.nextInt(101 - h), w, h, 1 + i % 4)
        }
    }
    return ArtScene(colors[0], shapes)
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
    private lateinit var scroll: ScrollView
    private val editButtons = mutableListOf<Button>()
    private lateinit var compareButton: Button
    private lateinit var undoButton: Button
    private lateinit var redoButton: Button
    private lateinit var variant: Button
    private lateinit var quick: Button
    private val timer = android.os.Handler(android.os.Looper.getMainLooper())
    private var timeout: Runnable? = null

    private fun clearTimer() {
        timeout?.let { timer.removeCallbacks(it) }
        timeout = null
    }

    private fun refreshTools() {
        val busy = operation != null || segmenting
        cancel.visibility = if (busy) View.VISIBLE else View.GONE
        cancel.isEnabled = busy
        generate.isEnabled = !busy
        generate.alpha = if (busy) .45f else 1f
        variant.visibility = if (busy) View.GONE else View.VISIBLE
        quick.visibility = if (timeout != null) View.VISIBLE else View.GONE
        engineChoice.isEnabled = !busy
        val available = image != null && !busy
        editButtons.forEach { it.visibility = if (available) View.VISIBLE else View.GONE }
        compareButton.visibility = if (available && previousEdit != null) View.VISIBLE else View.GONE
        undoButton.visibility = compareButton.visibility
        redoButton.visibility = if (available && nextEdit != null) View.VISIBLE else View.GONE
        save.isEnabled = available
    }

    private fun interruptFor(action: () -> Unit) {
        if (operation == null && !segmenting) { action(); return }
        AlertDialog.Builder(this).setTitle("Interrompre le traitement ?")
            .setMessage("Le résultat en cours sera perdu.")
            .setNegativeButton("Patienter",null)
            .setPositiveButton("Interrompre") { _, _ ->
                stopGeneration("Traitement interrompu.")
                action()
            }.show()
    }
    private var operation: AssistantOperation? = null
    private var generation = 0
    private data class Revision(val bitmap: Bitmap, val title: String, val id: String?)
    private var previousEdit: Revision? = null
    private var nextEdit: Revision? = null
    private var image: Bitmap? = null
    private lateinit var preview: ImageView
    private lateinit var status: TextView
    private lateinit var generate: Button
    private lateinit var cancel: Button
    private lateinit var save: Button
    private lateinit var engineChoice: Spinner
    private val engines get() = StudioEngine.values().filter { it != StudioEngine.DIFFUSION || StudioDiffusion.included }
    private lateinit var themeChoice: Spinner
    private lateinit var paletteChoice: Spinner
    private lateinit var formatChoice: Spinner
    private lateinit var photoPrompt: android.widget.EditText
    private lateinit var photoNegative: android.widget.EditText
    private lateinit var photoInfo: TextView
    private lateinit var photoCheck: Button
    private lateinit var photoExamples: Button
    private lateinit var photoExclusions: Button
    private lateinit var localFallback: Button
    private val cloud get() = (application as OmniaiApplication).cloud
    private var photoAvailable = false
    private var photoStatusOperation: AssistantOperation? = null
    private var active = false
    private var segmenting = false
    private var currentId: String? = null
    private var currentTitle = "Illustration"
    private val collection get() = File(filesDir, "image-studio").apply { mkdirs() }
    private val favoritePrefs get() = getSharedPreferences("studio_favorites", MODE_PRIVATE)
    private var exportJpeg = false
    private val ai get() = (application as OmniaiApplication).localAi

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (20 * resources.displayMetrics.density).toInt()
            setPadding(p, p, p, p)
            setBackgroundColor(Palette.background)
        }
        fun label(text: String, size: Float = 15f) = TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(Color.rgb(234, 229, 255))
            setPadding(0, 12, 0, 8)
        }.also { column.addView(it) }
        fun button(text: String, action: () -> Unit) = Button(this).apply {
            this.text = text
            isAllCaps = false
            backgroundTintList = null
            background = pressedSurface(Palette.surface,14,Palette.outline)
            setTextColor(Palette.text)
            minHeight = (48*resources.displayMetrics.density).toInt()
            setOnClickListener {
                if (this === cancel || this === quick) action() else interruptFor(action)
            }
        }.also { column.addView(it, LinearLayout.LayoutParams(-1,-2).apply {
            topMargin = (5*resources.displayMetrics.density).toInt()
        }) }
        fun spinner(title: String, values: List<String>): Spinner {
            label(title)
            return Spinner(this).apply {
                adapter = ArrayAdapter(this@ImageStudioActivity, android.R.layout.simple_spinner_dropdown_item, values)
            }.also { column.addView(it, -1, -2) }
        }
        fun px(n: Int) = (n*resources.displayMetrics.density).toInt()
        label("Studio",22f).gravity = android.view.Gravity.CENTER
        column.addView(LinearLayout(this).apply {
            listOf("Images","Vidéos","Retouches").forEachIndexed { i, name ->
                addView(Button(this@ImageStudioActivity).apply {
                    text = name
                    isAllCaps = false
                    textSize = 13f
                    setPadding(0,0,0,0)
                    backgroundTintList = null
                    background = pressedSurface(if (i == 0) Palette.accent else Palette.background,24)
                    setTextColor(if (i == 0) Palette.onAccent else Palette.text)
                    setOnClickListener {
                        if (i != 0) interruptFor {
                            startActivity(mediaIntent(this@ImageStudioActivity,if (i == 1) "text_video" else "image_edit",""))
                        }
                    }
                },LinearLayout.LayoutParams(0,px(48),1f))
            }
        },-1,-2)
        label("Illustration géométrique sur l’appareil ou photo avec un moteur distant.")
        val previewIndex = column.childCount

        engineChoice = spinner("Moteur", engines.map { it.label })
        engineChoice.setSelection(engines.indexOf(StudioEngine.TEMPLATES))
        photoInfo = label("Photo : moteur distant à vérifier. Décris un animal, un paysage ou un objet (ex. chat noir, montagne, fleurs).")
        fun photoField(hintText: String, max: Int) = android.widget.EditText(this).apply {
            hint = hintText
            setTextColor(Color.rgb(234, 229, 255))
            setHintTextColor(Color.rgb(180, 170, 210))
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            filters = arrayOf(android.text.InputFilter.LengthFilter(max))
            minLines = 2
        }.also { column.addView(it, -1, -2) }
        photoPrompt = photoField("Description de la photo", 600)
        photoNegative = photoField("À éviter (flou, texte, filigrane)", 100)
        photoExamples = button("Composer une description guidée") { choosePhotoExample() }
        photoExclusions = button("Choisir les éléments à éviter") {
            if (operation == null && !segmenting && !isDeviceLocked(this)) {
                val options = arrayOf("Aucun", "flou", "texte", "filigrane", "flou et texte")
                AlertDialog.Builder(this).setTitle("Éléments à éviter")
                    .setItems(options) { _, index -> photoNegative.setText(if (index == 0) "" else options[index]) }
                    .setNegativeButton("Annuler", null).show()
            }
        }
        photoCheck = button("Vérifier la disponibilité du moteur photo") { checkPhotoAvailability() }
        localFallback = button("Utiliser les illustrations locales à la place") {
            if (operation == null && !segmenting) {
                    val index = engines.indexOf(StudioEngine.TEMPLATES)
                if (index >= 0) {
                    engineChoice.setSelection(index)
                    status.text = "Mode illustration sélectionné. Il ne produit pas de photo réaliste."
                }
            }
        }
        themeChoice = spinner("Thème · illustrations", ArtTheme.values().map { it.label })
        paletteChoice = spinner("Palette", ArtPalette.values().map { it.label })
        formatChoice = spinner("Format", listOf("Carré · 768 × 768", "Paysage · 1024 × 576", "Portrait · 576 × 1024"))
        generate = button("Créer") { createArt() }.apply {
            background = pressedSurface(Palette.accent,14)
            setTextColor(Palette.onAccent)
        }
        variant = button("Nouvelle variante") { createArt(variation = true) }
        button("Bibliothèque locale") { showLibrary() }
        button("Importer une image à modifier") { pickImage() }
        cancel = button("Annuler la génération") { stopGeneration("Génération annulée.") }.apply { isEnabled = false }
        quick = button("Passer au rendu rapide sans IA") {
            stopGeneration("Qwen arrêté.")
            engineChoice.setSelection(engines.indexOf(StudioEngine.TEMPLATES))
            createArt(fast = true)
        }
        status = label("Crée une illustration ou importe une image pour la retoucher.",14f).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setPadding(px(16),px(8),px(16),px(8))
        }
        column.removeView(status)
        column.removeView(cancel)
        column.removeView(quick)
        preview = ImageView(this).apply {
            contentDescription = "Aperçu de l’illustration créée"
            adjustViewBounds = true
            scaleType = ImageView.ScaleType.FIT_CENTER
            visibility = View.GONE
        }
        preview.background = preview.rounded(Palette.surface,18)
        preview.clipToOutline = true
        column.addView(preview,previewIndex,LinearLayout.LayoutParams(-1,px(240)))
        button("Studio vidéo · animer ou découper") { if (operation == null && !segmenting) startActivity(Intent(this, ClipActivity::class.java)) }
        val firstTool = column.childCount
        button("Modifier : rotation, miroir, couleurs") { editImage() }
        compareButton = button("Comparer avec la version précédente") {
            val before = previousEdit ?: return@button
            if (operation != null || segmenting) return@button
            val pair = LinearLayout(this).apply {
                for (item in listOf(before.bitmap, image)) {
                    addView(ImageView(this@ImageStudioActivity).apply {
                        setImageBitmap(item)
                        scaleType = ImageView.ScaleType.FIT_CENTER
                    }, LinearLayout.LayoutParams(0, (resources.displayMetrics.heightPixels / 3), 1f))
                }
            }
            AlertDialog.Builder(this).setTitle("Avant  /  Après").setView(pair)
                .setPositiveButton("Fermer", null).show()
        }
        undoButton = button("Annuler la dernière retouche") { swapEdit(false) }
        redoButton = button("Rétablir la retouche") { swapEdit(true) }
        button("Détourage IA · arrière-plan de portrait") { cutoutPortrait() }
        button("Ajouter aux favoris / retirer") { toggleFavorite() }
        button("Partager l’image") { shareArt() }
        save = button("Exporter PNG ou JPG") {
            if (image != null && operation == null && !segmenting) AlertDialog.Builder(this)
                .setTitle("Format d’export").setItems(arrayOf("PNG", "JPG")) { _, index ->
                    exportJpeg = index == 1
                    exportArt()
                }.show()
        }.apply { isEnabled = false }
        for (i in firstTool until column.childCount) editButtons.add(column.getChildAt(i) as Button)
        // Keep photo actions next to the visible preview.
        editButtons.forEachIndexed { index, tool ->
            column.removeView(tool)
            column.addView(tool,previewIndex + 1 + index)
        }
        refreshTools()
        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Palette.background)
            scroll = ScrollView(this@ImageStudioActivity).apply { addView(column); isFillViewport = true }
            addView(scroll, LinearLayout.LayoutParams(-1,0,1f))
            addView(status,-1,-2)
            addView(quick,-1,-2)
            addView(cancel,-1,-2)
            addView(bottomTabs(this@ImageStudioActivity,2) { i ->
                if (i != 2) interruptFor {
                    if (i == 0) startActivity(Intent(this@ImageStudioActivity,VoiceToolActivity::class.java)
                        .putExtra("voice_home",true).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
                    else startActivity(Intent(this@ImageStudioActivity,MainActivity::class.java)
                        .putExtra(if (i == 1) "open_text_chat" else "voice_preferences",true)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
                    finish()
                }
            }, -1,-2)
        }
        shell.fitSystemEdges()
        setContentView(shell)
        val incoming = intent.getStringExtra("photo_prompt")
        if (incoming != null) {
            photoPrompt.setText(incoming.take(600))
            engineChoice.setSelection(engines.indexOf(StudioEngine.PHOTO))
        }
        engineChoice.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                updateEngineControls()
                if (active && photoMode() && operation == null) checkPhotoAvailability()
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        }
        updateEngineControls()
    }

    override fun onResume() {
        super.onResume()
        active = true
        if (photoMode()) checkPhotoAvailability()
    }
    override fun onPause() {
        active = false
        photoStatusOperation?.cancel()
        photoStatusOperation = null
        photoAvailable = false
        if (operation != null || segmenting) stopGeneration("Traitement interrompu.")
        super.onPause()
    }
    override fun onDestroy() {
        clearTimer()
        operation?.cancel()
        photoStatusOperation?.cancel()
        generation++
        preview.setImageDrawable(null)
        image = null
        super.onDestroy()
    }

    private fun photoMode(): Boolean =
        engines.getOrNull(engineChoice.selectedItemPosition) == StudioEngine.PHOTO

    private fun choosePhotoExample() {
        if (!active || !photoMode() || operation != null || segmenting || isDeviceLocked(this)) return
        val subjects = arrayOf("chat", "chat noir", "chaton", "chien", "oiseau", "papillon",
            "montagne", "plage", "forêt", "cascade", "lac", "fleurs", "maison", "voiture",
            "vase", "pomme", "planète", "galaxie")
        val settings = arrayOf("Sans décor supplémentaire", "dans un jardin", "dans une forêt",
            "sur la plage", "sur un canapé", "au coucher du soleil", "sur fond blanc", "sous la neige")
        AlertDialog.Builder(this).setTitle("Sujet de la photo").setItems(subjects) { _, subject ->
            if (active && photoMode() && operation == null && !isDeviceLocked(this)) {
                AlertDialog.Builder(this).setTitle("Décor (facultatif)").setItems(settings) { _, setting ->
                    if (active && photoMode() && operation == null && !isDeviceLocked(this))
                        photoPrompt.setText(subjects[subject] + if (setting == 0) "" else " " + settings[setting])
                }.setNegativeButton("Annuler", null).show()
            }
        }.setNegativeButton("Annuler", null).show()
    }

    private fun updateEngineControls() {
        val photo = photoMode()
        listOf(photoPrompt, photoNegative, photoInfo, photoCheck, photoExamples, photoExclusions, localFallback).forEach {
            it.visibility = if (photo) View.VISIBLE else View.GONE
        }
        formatChoice.isEnabled = true
        val formatLabels = if (photo) listOf("Carré · 768 × 768", "Paysage · 768 × 576", "Portrait · 576 × 768")
            else listOf("Carré · 768 × 768", "Paysage · 1024 × 576", "Portrait · 576 × 1024")
        val selectedFormat = formatChoice.selectedItemPosition.coerceIn(0, 2)
        formatChoice.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, formatLabels)
        formatChoice.setSelection(selectedFormat)
        themeChoice.isEnabled = !photo
        paletteChoice.isEnabled = !photo
        generate.text = when (engines.getOrNull(engineChoice.selectedItemPosition)) {
            StudioEngine.TEMPLATES -> "Créer une illustration rapide"
            StudioEngine.PHOTO -> "Générer une photo IA"
            else -> "Générer une illustration IA"
        }
        if (!photo) {
            photoStatusOperation?.cancel()
            photoStatusOperation = null
            photoAvailable = false
        }
    }

    private fun checkPhotoAvailability() {
        if (!active || !photoMode() || operation != null || photoStatusOperation != null) return
        photoAvailable = false
        val account = cloud.owner
        if (account == GUEST) {
            photoInfo.text = "Connecte-toi à ton compte OMNIAI pour vérifier le moteur photo."
            return
        }
        photoInfo.text = "Vérification du moteur photo…"
        val task = AssistantOperation()
        photoStatusOperation = task
        cloud.requestPhoto(account, org.json.JSONObject().put("action", "status"), task) { result ->
            if (photoStatusOperation !== task || task.canceled) return@requestPhoto
            photoStatusOperation = null
            if (!active || !photoMode() || cloud.owner != account) return@requestPhoto
            val answer = result.getOrNull()
            photoAvailable = answer?.available == true && answer.success
            val flux = photoAvailable && answer?.provider == "flux-1-schnell"
            if (flux) {
                formatChoice.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
                    listOf("Format natif FLUX · exclusions indicatives"))
                formatChoice.isEnabled = false
            } else if (!formatChoice.isEnabled) updateEngineControls()
            photoInfo.text = if (photoAvailable)
                "Moteur photo disponible · sujets simples : animaux, paysages, objets. Exemple : chat noir dans un jardin."
                else if (result.isFailure) "Vérification impossible. Vérifie la connexion et réessaie."
                else PhotoGenerationClient.errorMessage(answer?.error)
        }
    }

    private fun createPhoto(variation: Boolean) {
        if (!photoAvailable) {
            status.text = "Moteur photo non disponible. Vérifie sa configuration avant de générer."
            checkPhotoAvailability()
            return
        }
        val prompt = photoPrompt.text.toString().trim()
        val negative = photoNegative.text.toString().trim()
        val format = when (formatChoice.selectedItemPosition) {
            1 -> "landscape"
            2 -> "portrait"
            else -> "square"
        }
        val payload = runCatching {
            PhotoGenerationRequest(prompt, negative, format,
                seed = if (variation) java.util.Random().nextInt(Int.MAX_VALUE) else null).encode()
        }.getOrElse {
            status.text = "Saisis une description valide."
            return
        }
        val account = cloud.owner
        AlertDialog.Builder(this).setTitle("Générer une photo en ligne ?")
            .setMessage("Seuls la description, les options et la session OMNIAI sont envoyés à Supabase. Le serveur transmet une description autorisée au moteur photo distant. N’indique aucune donnée personnelle. Aucun envoi automatique.")
            .setNegativeButton("Annuler", null)
            .setPositiveButton("Générer") { _, _ ->
                if (!active || !photoMode() || operation != null || cloud.owner != account ||
                    account == GUEST || isDeviceLocked(this) || !photoAvailable) return@setPositiveButton
                val token = ++generation
                val task = AssistantOperation()
                operation = task
                refreshTools()
                generate.isEnabled = false
                engineChoice.isEnabled = false
                cancel.isEnabled = true
                save.isEnabled = false
                status.text = "Génération photo en cours…"
                cloud.requestPhoto(account, payload, task) { result ->
                    if (!active || token != generation || operation !== task || task.canceled) return@requestPhoto
                    val response = result.getOrNull()
                    fun finishPhoto(bitmap: Bitmap?) {
                        if (!active || token != generation || operation !== task || task.canceled ||
                            cloud.owner != account || isDeviceLocked(this)) {
                            bitmap?.recycle()
                            if (operation === task) stopGeneration("Session interrompue. Résultat ignoré.")
                            return
                        }
                        operation = null
                    refreshTools()
                        generate.isEnabled = true
                        engineChoice.isEnabled = true
                        cancel.isEnabled = false
                        if (bitmap != null) {
                            showImage(bitmap, if (response?.provider == "flux-1-schnell") "Photo IA · FLUX" else "Photo IA · SDXL")
                            status.text = "Photo IA reçue. Vérifie le résultat avant de le partager."
                        } else {
                            status.text = if (response?.success == true) "Image reçue mais invalide."
                                else PhotoGenerationClient.errorMessage(response?.error)
                            if (response?.available == false) photoAvailable = false
                        }
                        save.isEnabled = image != null
                    }
                    if (response?.success == true && response.available) {
                        Thread({
                            val bitmap = if (task.canceled) null else runCatching {
                                response.images.single().bitmap()
                            }.getOrNull()
                            runOnUiThread { finishPhoto(bitmap) }
                        }, "omniai-photo-decode").start()
                    } else finishPhoto(null)
                }
            }.show()
    }

    private fun createArt(variation: Boolean = false, fast: Boolean = false) {
        if (!active || operation != null || segmenting || isDeviceLocked(this)) return
        val engine = if (fast) StudioEngine.TEMPLATES else engines[engineChoice.selectedItemPosition]
        if (engine == StudioEngine.PHOTO) {
            createPhoto(variation)
            return
        }
        val theme = ArtTheme.values()[themeChoice.selectedItemPosition]
        val palette = ArtPalette.values()[paletteChoice.selectedItemPosition]
        val size = when (formatChoice.selectedItemPosition) {
            1 -> 1024 to 576
            2 -> 576 to 1024
            else -> 768 to 768
        }
        if (engine == StudioEngine.DIFFUSION) {
            if (formatChoice.selectedItemPosition != 0) {
                status.text = "La diffusion expérimentale produit uniquement des images carrées."
                return
            }
            val token = ++generation
            generate.isEnabled = false
            cancel.isEnabled = true
            save.isEnabled = false
            status.text = "Initialisation du moteur de diffusion…"
            operation = StudioDiffusion.generate(this, theme, palette, { step, total ->
                if (active && token == generation) status.text = "Diffusion · $step / $total"
            }) { result ->
                if (!active || token != generation || isFinishing || isDestroyed) return@generate
                operation = null
                refreshTools()
                generate.isEnabled = true
                cancel.isEnabled = false
                result.onSuccess {
                    showImage(it, "Diffusion expérimentale · " + theme.label)
                    status.text = if (storeCurrent()) "Image générée et enregistrée." else "Image générée ; bibliothèque indisponible."
                }.onFailure {
                    status.text = it.message?.takeIf { message -> message.startsWith("Modèle") || message.startsWith("RAM") || message.startsWith("Téléphone") || message.startsWith("ARM64") }
                        ?: "Diffusion indisponible sur cet appareil. Utilise Qwen ou Composition rapide."
                }
                save.isEnabled = image != null
            }
            refreshTools()
            return
        }
        fun renderLocal(reason: String) {
            val scene = templateScene(theme,palette,System.nanoTime())
            showImage(renderArt(scene,size.first,size.second),"Composition rapide · " + theme.label)
            status.text = reason + if (storeCurrent()) "Rendu sans IA enregistré." else "Rendu sans IA prêt. Exporte-le pour le garder."
        }
        if (engine == StudioEngine.TEMPLATES) {
            renderLocal("")
            return
        }
        if (!ai.canGenerate) {
            renderLocal("Qwen indisponible. ")
            return
        }
        val token = ++generation
        status.text = "Qwen démarre… Rendu rapide sans IA après 45 s."
        val prompt = if (variation) studioPrompt(theme, palette).replace(
            "Arrange layers back to front.", "Arrange layers back to front. Create a distinct alternative composition with different positions and proportions."
        ) else studioPrompt(theme, palette)
        val deadline = Runnable {
            if (token == generation && active && !isFinishing && !isDestroyed) {
                stopGeneration("Délai atteint.")
                if (!isDeviceLocked(this)) renderLocal("Qwen trop lent. ")
            }
        }
        timeout = deadline
        timer.postDelayed(deadline,45000L)
        operation = ai.generateStreaming(prompt,640,{ partial ->
            if (active && token == generation && timeout != null)
                status.text = "Qwen compose · ${partial.length} caractères · limite 45 s"
        }) { result ->
            if (!active || token != generation || isFinishing || isDestroyed) return@generateStreaming
            clearTimer()
            operation = null
            refreshTools()
            if (isDeviceLocked(this)) { status.text = "Téléphone verrouillé."; return@generateStreaming }
            result.mapCatching { renderArt(parseArtScene(it),size.first,size.second) }
                .onSuccess {
                    showImage(it,theme.label + " · " + palette.label)
                    status.text = if (storeCurrent()) "Illustration IA enregistrée." else "Illustration prête. Exporte-la pour la garder."
                }.onFailure { renderLocal("Réponse de Qwen inutilisable. ") }
        }
        refreshTools()
    }

    private fun stopGeneration(message: String) {
        clearTimer()
        generation++
        segmenting = false
        operation?.cancel()
        operation = null
        status.text = message
        generate.isEnabled = true
        engineChoice.isEnabled = true
        cancel.isEnabled = false
        refreshTools()
    }

    private fun swapEdit(redo: Boolean) {
        if (operation != null || segmenting) return
        val target = if (redo) nextEdit else previousEdit
        if (target == null) {
            status.text = "Aucune retouche disponible."
            return
        }
        val current = Revision(image ?: return, currentTitle, currentId)
        showImage(target.bitmap, target.title, target.id)
        if (redo) previousEdit = current else nextEdit = current
        refreshTools()
        status.text = "Aperçu modifié. Les versions enregistrées restent dans la bibliothèque."
    }

    private fun showImage(bitmap: Bitmap, title: String, id: String? = null, edit: Boolean = false) {
        previousEdit = if (edit) image?.let { Revision(it, currentTitle, currentId) } else null
        nextEdit = null
        currentId = id
        currentTitle = title
        image = bitmap
        preview.setImageBitmap(bitmap)
        preview.visibility = View.VISIBLE
        refreshTools()
        preview.post { if (!isDestroyed && !isFinishing) scroll.smoothScrollTo(0,preview.top) }
    }

    private fun storeCurrent(): Boolean {
        val bitmap = image ?: return false
        val id = UUID.randomUUID().toString()
        val file = File(collection, "$id.png")
        return runCatching {
            // Keep storage bounded; ask the user to delete images instead of silently removing them.
            require(collection.listFiles().orEmpty().count { it.extension == "png" } < 100)
            file.outputStream().use { require(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            favoritePrefs.edit().putString("title_$id", currentTitle).apply()
            currentId = id
            true
        }.getOrElse { file.delete(); false }
    }

    private fun showLibrary() {
        if (operation != null || segmenting) return
        val files = collection.listFiles().orEmpty().filter {
            it.isFile && it.extension == "png" && Regex("[a-f0-9-]{36}").matches(it.nameWithoutExtension)
        }.sortedWith(compareByDescending<File> { favoritePrefs.getBoolean("favorite_" + it.nameWithoutExtension, false) }.thenByDescending { it.lastModified() })
        if (files.isEmpty()) { status.text = "Bibliothèque vide."; return }
        val labels = files.map { file ->
            val id = file.nameWithoutExtension
            (if (favoritePrefs.getBoolean("favorite_$id", false)) "★ " else "") +
                (favoritePrefs.getString("title_$id", "Illustration") ?: "Illustration") +
                " · " + java.text.DateFormat.getDateTimeInstance().format(java.util.Date(file.lastModified()))
        }
        AlertDialog.Builder(this).setTitle("Bibliothèque locale").setItems(labels.toTypedArray()) { _, index ->
            val file = files[index]
            val id = file.nameWithoutExtension
            AlertDialog.Builder(this).setTitle(labels[index])
                .setItems(arrayOf("Ouvrir", "Favori / retirer des favoris", "Supprimer")) { _, action ->
                    when (action) {
                        0 -> BitmapFactory.decodeFile(file.path)?.let { showImage(it, favoritePrefs.getString("title_$id", "Illustration") ?: "Illustration", id) }
                        1 -> { favoritePrefs.edit().putBoolean("favorite_$id", !favoritePrefs.getBoolean("favorite_$id", false)).apply(); status.text = "Favoris mis à jour." }
                        2 -> AlertDialog.Builder(this).setMessage("Supprimer cette image de la bibliothèque locale ?")
                            .setNegativeButton("Annuler", null).setPositiveButton("Supprimer") { _, _ ->
                                if (file.delete()) {
                                    favoritePrefs.edit().remove("title_$id").remove("favorite_$id").apply()
                                    if (currentId == id) currentId = null
                                    if (previousEdit?.id == id) previousEdit = null
                                    if (nextEdit?.id == id) nextEdit = null
                                    status.text = "Image retirée de la bibliothèque."
                                } else status.text = "Suppression impossible."
                            }.show()
                    }
                }.show()
        }.setNegativeButton("Fermer", null).show()
    }

    private fun toggleFavorite() {
        if (operation != null || segmenting || image == null) return
        if (currentId == null && !storeCurrent()) { status.text = "Bibliothèque pleine ou stockage indisponible."; return }
        val id = currentId ?: return
        val next = !favoritePrefs.getBoolean("favorite_$id", false)
        favoritePrefs.edit().putBoolean("favorite_$id", next).apply()
        status.text = if (next) "Image ajoutée aux favoris." else "Image retirée des favoris."
    }

    private fun pickImage() {
        if (operation != null || segmenting) return
        runCatching { startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "image/*"
        }, 82) }.onFailure { status.text = "Sélecteur d’images indisponible." }
    }

    private fun cutoutPortrait() {
        val source = image ?: run { status.text = "Importe d’abord un portrait."; return }
        if (operation != null || segmenting) return
        AlertDialog.Builder(this).setTitle("Arrière-plan de portrait")
            .setMessage("L’image reste sur cet appareil. Le détourage peut être imparfait ; vérifie le résultat.")
            .setPositiveButton("Choisir le fond") { _, _ ->
                AlertDialog.Builder(this).setItems(arrayOf("Transparent (PNG)", "Blanc", "Bleu nuit", "Vert doux")) { _, index ->
                    val background = when (index) {
                        0 -> null
                        1 -> Color.WHITE
                        2 -> Color.rgb(16, 24, 48)
                        else -> Color.rgb(192, 214, 199)
                    }
                    val token = ++generation
                    segmenting = true
        refreshTools()
                    generate.isEnabled = false
                    cancel.isEnabled = true
                    save.isEnabled = false
                    status.text = "Détourage IA local en cours…"
                    PortraitCutout.process(source, background) { result ->
                        if (!active || token != generation || isFinishing || isDestroyed) return@process
                        segmenting = false
            refreshTools()
                        generate.isEnabled = true
                        cancel.isEnabled = false
                        result.onSuccess {
                            showImage(it, "Détourage · $currentTitle", edit = true)
                            status.text = if (storeCurrent()) "Détourage enregistré ; original conservé." else "Détourage créé ; bibliothèque indisponible."
                        }.onFailure {
                            status.text = "Détourage impossible. Essaie un portrait net avec une personne visible."
                        }
                        save.isEnabled = image != null
                    }
                }.show()
            }.setNegativeButton("Annuler", null).show()
    }

    private fun editImage() {
        val source = image ?: return
        if (operation != null || segmenting) return
        AlertDialog.Builder(this).setTitle("Retouches locales")
            .setItems(arrayOf("Rotation 90°", "Miroir horizontal", "Noir et blanc", "Couleurs plus douces")) { _, index ->
                val result = runCatching {
                    if (index < 2) {
                        val matrix = Matrix().apply { if (index == 0) postRotate(90f) else postScale(-1f, 1f) }
                        Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
                    } else {
                        Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888).apply {
                            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
                            paint.colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(if (index == 2) 0f else .65f) })
                            Canvas(this).drawBitmap(source, 0f, 0f, paint)
                        }
                    }
                }
                result.onSuccess {
                    showImage(it, "Retouche · $currentTitle", edit = true)
                    status.text = if (storeCurrent()) "Retouche enregistrée ; original conservé." else "Retouche créée ; bibliothèque indisponible."
                }.onFailure { status.text = "Retouche impossible." }
            }.show()
    }

    private fun shareArt() {
        val bitmap = image ?: return
        if (operation != null || segmenting) return
        runCatching {
            val directory = File(cacheDir, "studio-share").apply { mkdirs() }
            val file = File(directory, "omniai-${UUID.randomUUID()}.png")
            directory.listFiles().orEmpty().filter { System.currentTimeMillis() - it.lastModified() > 86_400_000L }.forEach { it.delete() }
            file.outputStream().use { require(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.camera", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = android.content.ClipData.newRawUri("Illustration", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(send, "Partager l’image"))
        }.onFailure { status.text = "Partage indisponible." }
    }

    private fun exportArt() {
        if (image == null) return
        runCatching { startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = if (exportJpeg) "image/jpeg" else "image/png"
            putExtra(Intent.EXTRA_TITLE, if (exportJpeg) "omniai-illustration.jpg" else "omniai-illustration.png")
        }, 81) }.onFailure { status.text = "Sélecteur de fichiers indisponible." }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        if (requestCode == 82) {
            val loaded = runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                require(bounds.outWidth > 0 && bounds.outHeight > 0)
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1024) sample *= 2
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                    ?: error("Image indisponible")
            }
            loaded.onSuccess { showImage(it, "Image importée"); status.text = "Image importée. Choisis une modification." }
                .onFailure { status.text = "Impossible d’importer cette image." }
            return
        }
        if (requestCode != 81) return
        val bitmap = image ?: return
        status.text = if (runCatching {
            contentResolver.openOutputStream(uri, "w")?.use {
                bitmap.compress(if (exportJpeg) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG, if (exportJpeg) 92 else 100, it)
            } == true
        }.getOrDefault(false)) "Image exportée." else "Impossible d’exporter l’image."
    }
}
