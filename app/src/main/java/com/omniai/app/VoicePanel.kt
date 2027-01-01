package com.omniai.app

import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Bundle
import android.os.Build
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.io.File
import android.text.InputFilter
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

internal class VoicePanel(
    source: Context,
    private val launch: (Intent) -> Unit,
    private val close: () -> Unit,
    private val askForMic: () -> Unit,
    private val screenQuestion: ((String, (String) -> Unit) -> Boolean)? = null,
    private val directMode: (() -> Boolean)? = null,
    private val camera: (() -> Unit)? = null,
    private val gallery: (() -> Unit)? = null,
    private val immersive: Boolean = false,
    private val cancelScreen: (() -> Unit)? = null,
    private val voiceHome: Boolean = false,
    private val openSettings: (() -> Unit)? = null,
    private val liveCapture: (() -> Unit)? = null,
    private val openImageStudio: ((String?) -> Unit)? = null,
    private val openTextChat: (() -> Unit)? = null
) : FrameLayout(ContextThemeWrapper(source, R.style.AppTheme)) {
    private val handler = Handler(Looper.getMainLooper())
    private val runner = VoiceActionRunner(context, launch)
    private val app get() = context.applicationContext as OmniaiApplication
    private var localGeneration: AssistantOperation? = null
    private var proposedAction: VoiceCommand? = null
    private var proposedTasks: List<TaskStep>? = null
    private var currentRecognizer: SpeechRecognizer? = null
    private var speech: TextToSpeech? = null
    private val voicePrefs = context.getSharedPreferences("omniai_local_voice", Context.MODE_PRIVATE)
    private var voiceTag = supportedVoiceTag(voicePrefs.getString("locale", null)) ?: "fr-FR"
    private var automaticVoice = Build.VERSION.SDK_INT >= 34 && voicePrefs.getBoolean("auto", false)
    private val voiceLanguage get() = voiceTag.substringBefore('-')
    private var speechRate = safeVoiceRate(voicePrefs.getFloat("rate", 1.0f))
    private var spokenAnswer = ""
    private var speechReady = false
    private var speechUnavailable = false
    private var pendingSpeech: Pair<Int, String>? = null
    private var active = false
    private var handsFree = false
    private var quietRetries = 0
    private var listeningSince = 0L
    private var stopRecognizer: SpeechRecognizer? = null
    private var speaking = false
    private var speechSequence = 0L
    private var speechId = ""
    private var streamDisplay: String? = null
    private var streamingReply = false
    private val sentenceStream = SpokenSentences()
    private val speechQueue = ArrayDeque<String>()
    private var visualFile: File? = null
    private val visualTurns = mutableListOf<Pair<String, String>>()
    private val voiceTurns = ArrayDeque<LocalAiTurn>()
    private val phase = display("À toi de parler", if (voiceHome) 23f else 16f, Palette.text).apply {
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private var generation = 0
    private var wakeMode = false
    private var wakeUntil = 0L
    private var wakeButton: Button? = null
    private var wakeConsent = false
    private val wakeBadge = display("●  MICRO LOCAL · HEY OMNIAI", 13f, Palette.cyan).apply { visibility = GONE }
    private lateinit var surface: View
    private val orb = VoiceOrb(context)
    private val title = display("OMNIAI", 19f, Palette.text).apply { letterSpacing = .16f }
    private val status = display("Dis une commande Android.", 15f, Palette.muted).apply {
        maxLines = Int.MAX_VALUE
        setTextIsSelectable(true)
    }
    private val indicator = display("", 13f, Palette.cyan).apply { visibility = GONE }
    private var liveButton: Button? = null
    private val webSources = display("", 13f, Palette.cyan).apply {
        visibility = GONE
        setTextIsSelectable(true)
    }
    private val utterance = display("", 15f, Palette.text)
    private val imagePreview = android.widget.ImageView(context).apply {
        scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        contentDescription = "Aperçu de l’image jointe"
        visibility = GONE
    }
    private val imageActions = LinearLayout(context).apply {
        gravity = Gravity.CENTER
        visibility = GONE
        addView(button("Décrire", Palette.elevated, Palette.text) {
            execute("Décris cette image.")
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
        addView(button("Lire le texte", Palette.elevated, Palette.text) {
            execute("Lis le texte visible sur cette image.")
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
        addView(button("Retirer", Palette.elevated, Palette.text) {
            pauseForMedia()
            attachImage(null)
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
    }
    private val input = EditText(context).apply {
        hint = "Écrire une commande"
        textSize = 15f
        setSingleLine(true)
        filters = arrayOf(InputFilter.LengthFilter(2200))
        setTextColor(Palette.text)
        setHintTextColor(Palette.muted)
        background = rounded(Palette.surface, 14, Palette.outline)
        setPadding(dp(13), dp(8), dp(8), dp(8))
        minHeight = dp(48)
    }
    private val confirmAction = button("Confirmer l’action", Palette.cyan, Palette.onCyan) {
        val command = proposedAction
        val tasks = proposedTasks
        clearProposal()
        if (active && !isDeviceLocked(context)) {
            if (tasks != null) runTaskPlan(tasks, generation)
            else if (command != null) runCommands(listOf(command), generation)
        }
    }.apply { visibility = GONE }
    private val cancelPlan = button("Annuler la suite", Palette.elevated, Palette.text) {
        clearProposal()
        speech?.stop()
        pendingSpeech = null
        speaking = false
        stopInterruption()
        speak("Suite annulée. Aucune tâche n’a été lancée.")
    }.apply { visibility = GONE }

    init {
        if (immersive) background = GalaxyBackground() else setBackgroundColor(0x280B0618)
        val optionsPanel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (voiceHome) GONE else VISIBLE
        }
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(19), dp(12), dp(19), dp(16))
            background = if (immersive) null else rounded(Palette.background, 32, Palette.outline)
            if (voiceHome) {
                addView(LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    fun top(icon: Icon, name: String, action: () -> Unit) {
                        addView(FrameLayout(context).apply {
                            contentDescription = name
                            isFocusable = true
                            background = pressedSurface(0,24)
                            addView(Glyph(context,icon,Palette.text),FrameLayout.LayoutParams(dp(24),dp(24),Gravity.CENTER))
                            setOnClickListener { action() }
                        },dp(48),dp(48))
                    }
                    top(Icon.MENU,"Options vocales et galerie") {
                        optionsPanel.visibility = if (optionsPanel.visibility == GONE) VISIBLE else GONE
                        orb.visibility = if (optionsPanel.visibility == VISIBLE) GONE else VISIBLE
                    }
                    addView(title,LinearLayout.LayoutParams(0,-2,1f))
                    top(Icon.ACCOUNT,"Mon espace") { pauseForMedia(); openSettings?.invoke() }
                },-1,-2)
                addView(optionsPanel,-1,-2)
            } else {
            openSettings?.let { settings ->
                addView(button("Réglages et modèles IA", Palette.elevated, Palette.text) {
                    pauseForMedia()
                    settings()
                }, LinearLayout.LayoutParams(-1, dp(48)))
            }
            openTextChat?.let { chat ->
                addView(button("Chat texte et conversations", Palette.elevated, Palette.text) {
                    pauseForMedia()
                    chat()
                }, LinearLayout.LayoutParams(-1, dp(48)))
            }
            openImageStudio?.let { studio ->
                addView(button("Studio images IA", Palette.elevated, Palette.text) {
                    pauseForMedia()
                    studio(null)
                }, LinearLayout.LayoutParams(-1, dp(48)))
            }
                addView(title,-1,-2)
            }
            val diameter = if (voiceHome) minOf(320,resources.configuration.screenWidthDp-68,
                (resources.configuration.screenHeightDp*.4f).toInt()).coerceAtLeast(130) else if (immersive) 215 else 145
            addView(orb,dp(diameter),dp(diameter))
            if (voiceHome) {
                orb.contentDescription = "Démarrer ou mettre en pause le microphone"
                orb.isFocusable = true
                orb.setOnClickListener { toggleMicrophone() }
            }

            addView(phase, -1, -2)
            if (voiceHome) {
                optionsPanel.addView(button("Langue du vocal", Palette.elevated, Palette.text) { chooseVoiceLanguage() }, -1, dp(48))
                optionsPanel.addView(button("Débit de la voix", Palette.elevated, Palette.text) { chooseSpeechRate() }, -1, dp(48))
                gallery?.let { pick -> optionsPanel.addView(button("Joindre une image",Palette.elevated,Palette.text) { pauseForMedia(); pick() },-1,dp(48)) }
                optionsPanel.addView(button("Terminer la session",Palette.elevated,Palette.text) { stopAndClose() },-1,dp(48))
                optionsPanel.addView(button("Interrompre la réponse", Palette.elevated, Palette.text) {
                    pauseForMedia()
                    active = true
                    status.text = "Réponse interrompue. Micro en pause ; touche Micro pour reprendre."
                }, -1, dp(48))
            }
            addView(indicator, -1, -2)
            addView(wakeBadge, -1, -2)
            addView(status, -1, -2)
            addView(webSources, -1, -2)
            addView(utterance, -1, -2)
            addView(imagePreview, -1, dp(112))
            addView(imageActions, -1, -2)
            addView(confirmAction, -1, dp(48))
            addView(cancelPlan, -1, dp(48))
            if (screenQuestion != null && directMode != null) {
                val options = LinearLayout(context).apply {
                    addView(button("Analyser l’écran", Palette.elevated, Palette.text) {
                        execute("analyse mon écran")
                    }, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(4) })
                    val live = button("Analyse en direct", Palette.elevated, Palette.text) { directMode() }
                    liveButton = live
                    addView(live, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginStart = dp(4) })
                }
                addView(options, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            }
            liveCapture?.let { start ->
                if (!voiceHome) addView(button("Vision Live · démarrer / arrêter", Palette.elevated, Palette.text) {
                    pauseForMedia()
                    start()
                }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })
            }
            val editor = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(input, LinearLayout.LayoutParams(0, -2, 1f))
                addView(button("Exécuter", Palette.elevated, Palette.text) {
                    val command = input.text.toString().trim()
                    if (command.isNotEmpty()) execute(command)
                }, LinearLayout.LayoutParams(-2, dp(48)).apply { marginStart = dp(8) })
            }
            if (voiceHome) editor.visibility = GONE
            addView(editor, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            val controls = LinearLayout(context).apply {
                gravity = Gravity.CENTER
                fun control(icon: Icon, name: String, action: () -> Unit) {
                    addView(voiceControl(icon, name, action), LinearLayout.LayoutParams(0, dp(if (voiceHome) 84 else 72), 1f))
                }
                if (voiceHome) {
                    control(Icon.KEYBOARD,"Écrire une demande") {
                        editor.visibility = if (editor.visibility == GONE) VISIBLE else GONE
                        if (editor.visibility == VISIBLE) {
                            input.requestFocus()
                            input.post { context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.showSoftInput(input,0) }
                        }
                    }
                    control(Icon.MIC,"Microphone") { toggleMicrophone() }
                    camera?.let { take -> control(Icon.CAMERA,"Caméra") { pauseForMedia(); take() } }
                } else {
                camera?.let { control(Icon.CAMERA, "Caméra") { pauseForMedia(); it() } }
                gallery?.let { control(Icon.PHOTO, "Image") { pauseForMedia(); it() } }
                control(Icon.MIC, "Micro") { toggleMicrophone() }
                control(Icon.SCREEN, "Écran") {
                    if (voiceHome && liveCapture != null && !LiveScreenState.running) {
                        pauseForMedia()
                        liveCapture.invoke()
                    } else if (screenQuestion != null || LiveScreenState.running) execute("regarde cet écran")
                    else status.text = "Pour parler de l’écran d’une autre application, ouvre OMNIAI avec le geste Assistant depuis cette application."
                }
                control(Icon.STOP, "Arrêter") { stopAndClose() }
                }
            }
            addView(controls, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
            if (voiceHome) liveCapture?.let { start ->
                addView(button("Vision Live  ·  démarrer / arrêter",Palette.surface,Palette.text) { pauseForMedia(); start() },-2,dp(48))
            }
        }
        if (Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            val trigger = button("Écouter « Hey OMNIAI »", Palette.elevated, Palette.text) {
                when {
                    wakeUntil > 0 -> endWake("Écoute arrêtée.")
                    wakeConsent -> {
                        wakeConsent = false
                        if (active && isShown && !isDeviceLocked(context)) {
                            wakeUntil = SystemClock.elapsedRealtime() + 30_000L
                            listen(wake = true)
                        }
                    }
                    else -> {
                        pauseForMedia()
                        active = true
                        wakeConsent = true
                        wakeButton?.text = "Autoriser le micro local · 30 s"
                        status.text = "Le micro local attend le mot d’activation pendant 30 secondes, panneau ouvert."
                    }
                }
            }
            wakeButton = trigger
            (if (voiceHome) optionsPanel else card).addView(trigger, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(6) })
        }
        val width = if (resources.configuration.screenWidthDp >= 600) dp(560) else -1
        surface = card
        val scroll = android.widget.ScrollView(context).apply {
            isFillViewport = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(card, FrameLayout.LayoutParams(-1, -2))
        }
        if (voiceHome) {
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                addView(scroll,LinearLayout.LayoutParams(width,0,1f))
                addView(bottomTabs(context,0) { i ->
                    if (i != 0) pauseForMedia()
                    when (i) {
                        1 -> openTextChat?.invoke()
                        2 -> openImageStudio?.invoke(null)
                        3 -> openSettings?.invoke()
                    }
                }, -1,-2)
            },-1,-1)
        } else {
        addView(scroll, LayoutParams(width, -2, (if (immersive) Gravity.CENTER_VERTICAL else Gravity.BOTTOM) or Gravity.CENTER_HORIZONTAL).apply {
            setMargins(dp(12), dp(8), dp(12), dp(12))
        })
        }
    }

    fun activate(listenNow: Boolean = true) {
        if (!isAttachedToWindow) return
        active = true
        prepareSpeech()
        if (listenNow) {
            handsFree = true
            quietRetries = 0
            listen()
        }
        else status.text = if (voiceHome) "Touche l’orbe ou le micro pour parler." else "Touche Micro pour parler, ou écris une commande."
    }

    fun screenStatus(message: String, live: Boolean) {
        status.text = message
        indicator.text = if (live) "●  DIRECT · TEXTE ANDROID" else ""
        indicator.visibility = if (live) VISIBLE else GONE
        liveButton?.text = if (live) "Arrêter le direct" else "Analyse en direct"
    }

    fun deactivate() {
        pauseForMedia()
        active = false
        voiceTurns.clear()
        visualTurns.clear()
        resetWake()
        clearProposal()
        localGeneration?.cancel()
        localGeneration = null
        indicator.visibility = GONE
        liveButton?.text = "Analyse en direct"
        status.text = "Dis une commande Android."
        utterance.text = ""
        input.text?.clear()
        pendingSpeech = null
        generation++
        handler.removeCallbacksAndMessages(null)
        releaseRecognizer()
        speech?.stop()
        speech?.shutdown()
        speech = null
        speechReady = false
        speechUnavailable = false
        orb.listening(false)
        phase.text = "PRÊT"
    }

    fun attachImage(file: File?) {
        visualFile = file
        visualTurns.clear()
        active = true
        imagePreview.setImageDrawable(null)
        imagePreview.visibility = GONE
        imageActions.visibility = if (file == null) GONE else VISIBLE
        if (file != null) {
            val thumbnail = runCatching {
                android.graphics.BitmapFactory.decodeFile(file.absolutePath,
                    android.graphics.BitmapFactory.Options().apply { inSampleSize = 2 })
            }.getOrNull()
            if (thumbnail != null) {
                imagePreview.setImageBitmap(thumbnail)
                imagePreview.visibility = VISIBLE
            }
            status.text = if (app.localAi.canLook) "Image jointe. Choisis Décrire, Lire le texte ou pose ta question."
                else "Image jointe. Lire le texte fonctionne sans modèle. Pour la décrire, installe la vision locale dans Réglages et modèles IA."
        } else {
            phase.text = "PRÊT"
            status.text = "Image retirée. Tu peux poser une autre question."
        }
    }

    fun pauseForMedia() {
        streamingReply = false
        speechId = ""
        spokenAnswer = ""
        streamDisplay = null
        sentenceStream.clear()
        speechQueue.clear()
        cancelScreen?.invoke()
        clearProposal()
        webSources.text = ""
        webSources.visibility = GONE
        resetWake()
        handsFree = false
        generation++
        handler.removeCallbacksAndMessages(null)
        localGeneration?.cancel()
        localGeneration = null
        stopInterruption()
        releaseRecognizer()
        speaking = false
        pendingSpeech = null
        speech?.stop()
        orb.listening(false)
        phase.text = "EN PAUSE"
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled()) return
        surface.alpha = 0f
        surface.translationY = dp(16).toFloat()
        surface.animate().alpha(1f).translationY(0f).setDuration(180)
            .setInterpolator(AccelerateDecelerateInterpolator()).start()
    }

    override fun onDetachedFromWindow() {
        surface.animate().cancel()
        deactivate()
        super.onDetachedFromWindow()
    }

    private fun toggleMicrophone() {
        if (speaking || currentRecognizer != null || localGeneration != null || wakeUntil > 0) {
            pauseForMedia()
            active = true
            status.text = "Micro en pause. Touche Micro pour reprendre."
        } else {
            handsFree = true
            quietRetries = 0
            listen()
        }
    }

    private fun stopAndClose() {
        deactivate()
        if (voiceHome) {
            attachImage(null)
            active = true
            phase.text = "PRÊT"
            status.text = "Session terminée. Touche le micro pour parler."
        } else close()
    }

    private fun listen(wake: Boolean = false) {
        if (!active) active = true
        if (!wake) resetWake()
        clearProposal()
        localGeneration?.cancel()
        localGeneration = null
        if (isDeviceLocked(context)) {
            endWake("Déverrouille l’appareil pour continuer.")
            return
        }
        if (!hasMicrophone(context)) {
            resetWake()
            status.text = "Le micro requiert une autorisation Android."
            askForMic()
            return
        }
        generation++
        val id = generation
        handler.removeCallbacksAndMessages(null)
        releaseRecognizer()
        speech?.stop()
        stopInterruption()
        speaking = false
        val recognizer = runCatching { privateVoiceRecognizer(context) }.getOrNull()
        if (recognizer == null) {
            endWake("La reconnaissance locale Android n’est pas disponible. Écris ta commande.")
            return
        }
        currentRecognizer = recognizer
        listeningSince = SystemClock.elapsedRealtime()
        wakeMode = wake
        if (wake) {
            wakeBadge.visibility = VISIBLE
            wakeButton?.text = "Arrêter l’écoute Hey OMNIAI"
            handler.postDelayed({ if (id == generation) endWake("Écoute terminée.") },
                (wakeUntil - SystemClock.elapsedRealtime()).coerceAtLeast(0))
        }
                phase.text = if (wake) "Mot d’activation" else "Je t’écoute"
                status.text = if (wake) "Dis « OMNIAI » ou « Hey OMNIAI »." else "Micro local actif"
        utterance.text = ""
        orb.listening(true)
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onLanguageDetection(results: Bundle) {
                if (Build.VERSION.SDK_INT < 34 || !automaticVoice || wake || !active ||
                    generation != id || currentRecognizer !== recognizer) return
                if (results.getInt(SpeechRecognizer.LANGUAGE_DETECTION_CONFIDENCE_LEVEL) <
                    SpeechRecognizer.LANGUAGE_DETECTION_CONFIDENCE_LEVEL_CONFIDENT) return
                supportedVoiceTag(results.getString(SpeechRecognizer.DETECTED_LANGUAGE))?.let {
                    voiceTag = it
                    speechUnavailable = false
                }
            }
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) {
                if (id == generation) orb.level(rmsdB)
            }
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() {
                if (id == generation && currentRecognizer === recognizer && !wakeMode) {
                    phase.text = "TRANSCRIPTION"
                    status.text = "Fin de phrase détectée…"
                }
            }
            override fun onError(error: Int) {
                if (!active || id != generation || currentRecognizer !== recognizer) return
                releaseRecognizer()
                orb.listening(false)
                if (wakeMode) {
                    if (error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || error == SpeechRecognizer.ERROR_NO_MATCH) retryWake(id)
                    else endWake("Écoute locale indisponible. Vérifie le moteur vocal Android.")
                    return
                }
                phase.text = "EN PAUSE"
                if (handsFree && ++quietRetries <= 2 &&
                    (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) {
                    resumeListening(id)
                    return
                }
                status.text = when (error) {
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
                        "Le moteur vocal Android demande le réseau. Tu peux écrire la commande."
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT, SpeechRecognizer.ERROR_NO_MATCH ->
                        "Je n’ai pas compris. Touche Micro pour réessayer."
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                        "Android a refusé l’accès au micro."
                    else -> "Reconnaissance indisponible. Tu peux écrire la commande."
                }
            }
            override fun onResults(results: Bundle?) {
                if (!active || id != generation || currentRecognizer !== recognizer) return
                val alternatives = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                val heard = alternatives.firstOrNull()
                releaseRecognizer()
                orb.listening(false)
                if (wakeMode) {
                    if (!isWakeTrialPhrase(heard.orEmpty())) retryWake(id)
                    else if (!isDeviceLocked(context) && isShown) {
                        resetWake()
                        handsFree = true
                        quietRetries = 0
                        status.text = "Mot d’activation détecté. Dis ta demande séparément."
                        listen()
                    } else endWake("Écoute arrêtée.")
                } else if (heard.isNullOrBlank()) {
                    phase.text = "EN PAUSE"
                    status.text = "Je n’ai pas compris. Touche Micro pour reprendre."
                    if (handsFree && ++quietRetries <= 2) resumeListening(id)
                } else {
                    quietRetries = 0
                    val request = wakeCommand(heard)
                    if (request != null && request.isBlank()) {
                        status.text = "Je t’écoute. Quelle est ta demande ?"
                        resumeListening(id)
                    } else execute(request ?: heard)
                }
            }
            override fun onPartialResults(partialResults: Bundle?) {
                if (active && id == generation && currentRecognizer === recognizer && !wakeMode) {
                    utterance.text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull().orEmpty().take(180)
                }
            }
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        if (!wake) handler.postDelayed({
            if (id == generation && currentRecognizer === recognizer &&
                SystemClock.elapsedRealtime() - listeningSince >= 24_000L) {
                handsFree = false
                endWake("Écoute arrêtée. Touche Micro pour reprendre.")
            }
        }, 25_000L)
        val started = runCatching { recognizer.startListening(if (wake) recognitionIntent() else recognitionIntent(voiceTag, automaticVoice)) }.isSuccess
        if (!started) {
            releaseRecognizer()
            orb.listening(false)
            endWake("Le micro est indisponible. Tu peux écrire la commande.")
        }
    }

    private fun retryWake(id: Int) {
        status.text = "En attente de « Hey OMNIAI »…"
        handler.postDelayed({
            if (id != generation) return@postDelayed
            if (active && isShown && wakeUntil > SystemClock.elapsedRealtime() &&
                !isDeviceLocked(context)) listen(wake = true)
            else endWake("Écoute terminée.")
        }, 450)
    }

    private fun resetWake() {
        wakeMode = false
        wakeUntil = 0
        wakeConsent = false
        wakeBadge.visibility = GONE
        wakeButton?.text = "Écouter « Hey OMNIAI »"
    }

    private fun endWake(message: String) {
        generation++
        handsFree = false
        handler.removeCallbacksAndMessages(null)
        releaseRecognizer()
        resetWake()
        orb.listening(false)
        phase.text = "EN PAUSE"
        status.text = message
    }

    private fun execute(phrase: String) {
        streamingReply = false
        speechId = ""
        streamDisplay = null
        sentenceStream.clear()
        speechQueue.clear()
        resetWake()
        if (isDeviceLocked(context)) {
            status.text = "Déverrouille l’appareil pour continuer."
            return
        }
        active = true
        clearProposal()
        localGeneration?.cancel()
        localGeneration = null
        generation++
        val id = generation
        handler.removeCallbacksAndMessages(null)
        releaseRecognizer()
        stopInterruption()
        speaking = false
        orb.listening(false)
        speech?.stop()
        phase.text = "RÉFLEXION"
        orb.working()
        utterance.text = phrase.take(160)
        webSources.text = ""
        webSources.visibility = GONE
        val early = VoiceCommands.parse(phrase)
        if (early?.firstOrNull() == VoiceCommand.Stop) {
            stopAndClose()
            return
        }
        val normalized = VoiceCommands.normalize(phrase)
        if (TaskPlan.requested(phrase)) {
            val tasks = TaskPlan.parse(phrase)
            if (tasks == null) {
                speak("Suite non reconnue ou non autorisée. Exemple : enchaîne : calcule deux fois trois puis recherche les planètes puis ouvre Chrome. Les ouvertures d’application et brouillons doivent être en dernier.")
            } else {
                proposedTasks = tasks
                confirmAction.text = "Démarrer les tâches"
                confirmAction.visibility = VISIBLE
                cancelPlan.visibility = VISIBLE
                speak("J’ai préparé ${tasks.size} tâches. Vérifie la liste avant de démarrer.")
                status.text = tasks.mapIndexed { index, step -> "${index + 1}. ${TaskPlan.label(step)}" }.joinToString("\n")
            }
            return
        }
        if (LiveScreenState.running && normalized in setOf("arrete le partage", "arrete vision live", "stop vision live", "arrete le partage d ecran")) {
            context.stopService(Intent(context, LiveVisionService::class.java))
            speak("Partage d’écran arrêté.")
            return
        }
        mediaMode(phrase)?.let { mode ->
            pauseForMedia()
            runCatching { launch(mediaIntent(context, mode, phrase)) }
                .onFailure { status.text = "Studio indisponible." }
            return
        }
        imageCreationRequest(phrase)?.let { request ->
            if (openImageStudio != null && request != ImageCreationRequest.UNSPECIFIED) {
                pauseForMedia()
                openImageStudio.invoke(if (request == ImageCreationRequest.PHOTOREALISTIC)
                    photoPromptFromRequest(phrase) else null)
            } else speak(imageCreationReply(request))
            return
        }
        val publicTopic = publicSearchTopic(phrase)
        if (publicTopic != null) {
            if (!publicSearchAllowed(publicTopic)) {
                speak("Je peux rechercher des connaissances publiques, sans données privées ni recherches à risque.")
            } else searchPublicKnowledge(publicTopic, id)
            return
        }
        val liveId = LiveScreenState.frameId()
        val liveContext = liveId?.let { LiveScreenState.context(it) }.orEmpty()
        val liveQuestion = isScreenRequest(normalized) ||
            (early == null && liveContext.isNotBlank() && liveVisualFollowup(normalized))
        if (visualFile == null && LiveScreenState.running && liveQuestion &&
            !isImageTextRequest(normalized) && app.localAi.canLook && liveId != null) {
            val snapshot = LiveScreenState.snapshot(liveId)
            if (snapshot != null) {
                val file = runCatching { try { storeVisionImage(context, snapshot.bitmap) } finally { snapshot.bitmap.recycle() } }.getOrElse {
                    speak("L’image temporaire n’a pas pu être préparée. Vérifie le stockage disponible.")
                    return
                }
                phase.text = "ANALYSE VISUELLE LOCALE"
                status.text = "Analyse de la dernière image acceptée. Les petits détails peuvent être incertains."
                localGeneration = app.localAi.lookTemporary(file, visionQuestion(phrase, liveContext), cachedOcr = snapshot.text) { result ->
                    if (!active || generation != id || !LiveScreenState.running || isDeviceLocked(context)) return@lookTemporary
                    localGeneration = null
                    if (LiveScreenState.frameId() != liveId) {
                        speak("L’écran a changé. Repose ta question sur l’écran souhaité.")
                        return@lookTemporary
                    }
                    val answer = result.getOrElse { it.message ?: "L’analyse visuelle est indisponible." }
                    if (result.isSuccess) LiveScreenState.remember(liveId, phrase, answer)
                    speak(answer)
                }
                localGeneration?.let { trackLive(it, id) }
                return
            }
        }
        val explicitVisual = normalized.startsWith("analyse visuellement") && screenQuestion != null
        if (visualFile == null && LiveScreenState.running && !explicitVisual && liveQuestion) {
            val current = LiveScreenState.current()
            if (current == null) {
                speak("Aucun texte récent accessible. Vérifie que l’application partagée est visible et n’affiche pas de contenu privé.")
            } else if (normalized.startsWith("lis ") || normalized.startsWith("que vois") || normalized.startsWith("regarde ")) {
                speak("Texte détecté sur l’écran : " + current)
            } else if (app.localAi.canGenerate) {
                status.text = "Interprétation locale du texte en direct…"
                localGeneration = app.localAi.generateFast(screenAnalysisPrompt(phrase, "Écran partagé", current), 112) { result ->
                    if (!active || id != generation || isDeviceLocked(context) || !LiveScreenState.running) return@generateFast
                    localGeneration = null
                    if (liveId == null || LiveScreenState.frameId() != liveId) {
                        speak("L’écran a changé. Repose ta question sur l’écran souhaité.")
                        return@generateFast
                    }
                    speak(result.getOrElse { "Je peux lire le texte visible, mais l’analyse IA est indisponible." })
                }
                localGeneration?.let { trackLive(it, id) }
            } else speak("Texte détecté sur l’écran : " + current)
            return
        }
        if (isScreenRequest(normalized) && screenQuestion == null && visualFile == null) {
            speak("Ouvre l’assistant depuis l’application à analyser avec le geste Android.")
            return
        }
        if (visualFile != null && early == null) {
            if (isImageTextRequest(VoiceCommands.normalize(phrase))) {
                val file = visualFile ?: return
                status.text = "Lecture du texte sur l’appareil…"
                localGeneration = app.localAi.recognizeImageText(file) { result ->
                    if (!active || id != generation || isDeviceLocked(context)) return@recognizeImageText
                    localGeneration = null
                    speak(result.getOrElse { "La lecture du texte a échoué." })
                }
                return
            }
            if (!app.localAi.canLook) {
                speak("La vision locale n’est pas installée. Active-la dans Réglages et modèles IA.")
                return
            }
            val file = visualFile ?: return
            status.text = "Analyse locale · les détails incertains doivent être vérifiés."
            localGeneration = app.localAi.look(file, visionQuestion(phrase, visualHistory(visualTurns))) { result ->
                if (!active || id != generation || isDeviceLocked(context)) return@look
                localGeneration = null
                val answer = result.getOrElse { it.message ?: "La vision locale n’a pas pu analyser cette image." }
                if (result.isSuccess) {
                    visualTurns.add(phrase to answer)
                    while (visualTurns.size > 3) visualTurns.removeAt(0)
                }
                speak(answer)
            }
            return
        }
        Calculator.answer(phrase)?.let { answer ->
            status.text = answer
            speak(answer)
            return
        }
        val screen = screenQuestion?.invoke(phrase) { reply ->
            if (active && id == generation) {
                status.text = reply
                speak(reply)
            }
        }
        if (screen == true) return
        val commands = early
        val quickReply = if (voiceLanguage == "fr") fastVoiceReply(phrase) else null
        if (commands != null) runCommands(commands, id)
        else if (quickReply != null) speak(quickReply)
        else if (app.localAi.canGenerate) interpretNaturally(phrase, id)
        else {
            val simple = localAssistantReply(phrase, emptyList(), voiceLanguage)
            status.text = simple ?: VoiceActionRunner.examples
            speak(simple ?: "Pour les demandes générales, tu peux installer l’IA locale dans OMNIAI.")
        }
    }

    fun startSavedRoutine(id: String) {
        val routine = app.cloud.data.get(app.cloud.owner, CloudTable.AUTOMATIONS, id)
        val steps = routine?.let(::savedSteps)
        if (steps == null) {
            status.text = "Cette routine est indisponible."
            return
        }
        active = true
        runCommands(steps, ++generation)
    }

    private fun savedSteps(routine: LocalRow): List<VoiceCommand>? {
        val cloud = app.cloud
        if (routine.owner != cloud.owner || !routine.data.optBoolean("enabled")) return null
        val commandId = runCatching { checkedId(routine.data.optString("command_id")) }.getOrNull() ?: return null
        return cloud.data.get(routine.owner, CloudTable.COMMANDS, commandId)?.let { routineSteps(it.data) }
    }

    private fun runCommands(commands: List<VoiceCommand>, id: Int) {
        val cloud = app.cloud
        val actionOwner = cloud.owner
        val actions = commands.flatMap { command ->
            if (command !is VoiceCommand.Routine) listOf(command) else {
                val matches = cloud.data.list(cloud.owner, CloudTable.AUTOMATIONS).filter {
                    VoiceCommands.normalize(it.data.optString("name")) == VoiceCommands.normalize(command.name)
                }
                val steps = matches.singleOrNull()?.let(::savedSteps)
                if (steps == null) {
                    status.text = "Routine introuvable, désactivée ou ambiguë."
                    speak(status.text.toString())
                    return
                }
                steps
            }
        }
        if (actions.isEmpty() || actions.size > 10) {
            speak("Cette suite est vide ou contient trop de commandes.")
            return
        }
        val outcome = mutableListOf<String>()
        fun advance(index: Int) {
            if (!active || generation != id || !isShown || isDeviceLocked(context) || cloud.owner != actionOwner) return
            val command = actions[index]
            if (command == VoiceCommand.Stop) {
                stopAndClose()
                return
            }
            val result = runner.performTracked(command)
            outcome.add(result.message)
            status.text = result.message
            val next = index + 1
            if (!result.canContinue) {
                if (next < actions.size) outcome.add("Suite arrêtée : les commandes restantes n’ont pas été exécutées.")
                if (active && generation == id && isShown) speak(outcome.joinToString(" "))
                return
            }
            if (command is VoiceCommand.Pause) {
                handler.postDelayed({
                    if (active && generation == id && cloud.owner == actionOwner && isShown && !isDeviceLocked(context)) {
                        if (next < actions.size) advance(next) else speak("Pause terminée.")
                    }
                }, command.seconds * 1000L)
            } else if (next == actions.size) speak(outcome.joinToString(" "))
            else handler.postDelayed({ advance(next) }, 350)
        }
        advance(0)
    }

    private fun runTaskPlan(tasks: List<TaskStep>, id: Int) {
        // A single explicit confirmation starts a bounded plan, never a model-generated action.
        // Stop/replacement invalidates generation and cancels the current request.
        speechId = ""
        pendingSpeech = null
        speaking = false
        speech?.stop()
        stopInterruption()
        handler.removeCallbacksAndMessages(null)
        releaseRecognizer()
        val completed = mutableListOf<String>()
        val references = mutableListOf<String>()
        val planOwner = app.cloud.owner
        fun valid() = active && id == generation && isShown && !isDeviceLocked(context) && app.cloud.owner == planOwner
        fun finish(message: String = "") {
            if (!valid()) return
            speak((completed + listOf(message).filter { it.isNotBlank() }).joinToString("\n"))
        }
        fun advance(index: Int) {
            if (!valid()) return
            if (index == tasks.size) { finish(); return }
            phase.text = "TÂCHE ${index + 1}/${tasks.size}"
            val step = tasks[index]
            status.text = (completed + TaskPlan.label(step)).joinToString("\n")
            when (step) {
                is TaskStep.Calculate -> {
                    completed.add("${index + 1}. Résultat : ${step.answer}")
                    handler.post { advance(index + 1) }
                }
                is TaskStep.Pause -> {
                    handler.postDelayed({
                        if (valid()) {
                            completed.add("${index + 1}. Pause terminée.")
                            advance(index + 1)
                        }
                    }, step.seconds * 1000L)
                }
                is TaskStep.Research -> {
                    localGeneration = PublicWebSearch.compare(step.topic) { result ->
                        if (!valid()) return@compare
                        localGeneration = null
                        val report = result.getOrNull()
                        val found = report?.references.orEmpty()
                        if (found.isEmpty()) {
                            finish("Arrêt : aucune source exploitable pour la tâche ${index + 1}.")
                            return@compare
                        }
                        found.take(3).forEach { ref ->
                            references.add("Tâche ${index + 1} · ${ref.provider} : ${ref.title}\n${ref.url}")
                        }
                        webSources.text = references.joinToString("\n\n")
                        android.text.util.Linkify.addLinks(webSources, android.text.util.Linkify.WEB_URLS)
                        webSources.visibility = VISIBLE
                        completed.add("${index + 1}. Extrait à vérifier · ${found.first().provider} : ${found.first().excerpt.take(300)}")
                        handler.post { advance(index + 1) }
                    }
                }
                is TaskStep.Android -> {
                    val result = runner.performTracked(step.command)
                    completed.add("${index + 1}. ${result.message}")
                    if (result.canContinue) {
                        handler.post { advance(index + 1) }
                    } else {
                        val suffix = when (result.state) {
                            ActionState.FAILED -> "Suite arrêtée : l’action a échoué."
                            ActionState.ATTENTION -> "Suite arrêtée : vérification nécessaire."
                            ActionState.HANDOFF -> "Suite transmise à Android. Vérifie dans l’application ouverte."
                            ActionState.COMPLETED -> ""
                        }
                        finish(suffix)
                    }
                }
            }
        }
        advance(0)
    }

    private fun interpretNaturally(phrase: String, id: Int) {
        status.text = "Chargement de l’IA locale…"
        if (!looksLikeAndroidRequest(phrase)) {
            answerNaturally(phrase, id)
            return
        }
        localGeneration = app.localAi.generateFast(modelActionPrompt(phrase), 84) { generated ->
            if (!active || generation != id || isDeviceLocked(context)) return@generateFast
            localGeneration = null
            val action = generated.getOrNull()?.let(::decodeModelAction)?.takeIf {
                it !is VoiceCommand.Draft || matchesSpokenDraft(phrase, it)
            }
            if (action == null) answerNaturally(phrase, id)
            else if (canRunModelActionDirectly(phrase, action)) runCommands(listOf(action), id)
            else {
                proposedAction = action
                confirmAction.text = if (action is VoiceCommand.Draft) "Ouvrir le brouillon à vérifier" else "Confirmer l’action"
                confirmAction.visibility = VISIBLE
                status.text = describeProposal(action)
                speak(status.text.toString())
            }
        }
    }

    private fun searchPublicKnowledge(topic: String, id: Int) {
        phase.text = "RECHERCHE INTERNET"
        status.text = "Consultation des sources pertinentes…"
        localGeneration = PublicWebSearch.compare(topic) { result ->
            if (!active || generation != id || isDeviceLocked(context)) return@compare
            localGeneration = null
            val report = result.getOrElse {
                speak("Recherche indisponible : ${it.message?.take(180).orEmpty()}")
                return@compare
            }
            val sources = report.references
            if (sources.isEmpty()) {
                speak("Aucune source exploitable. " + report.failures.joinToString(" ").take(240))
                return@compare
            }
            webSources.text = sources.mapIndexed { index, ref ->
                "[${index + 1}] ${ref.provider} · ${ref.title}\n${ref.url}"
            }.joinToString("\n\n", prefix = "Sources reçues · extraits à vérifier\n") +
                if (report.failures.isNotEmpty()) "\n\nIndisponibles : " + report.failures.joinToString(" ; ") else ""
            android.text.util.Linkify.addLinks(webSources, android.text.util.Linkify.WEB_URLS)
            webSources.visibility = VISIBLE
            val fallback = sources.take(2).mapIndexed { index, ref -> "[${index + 1}] ${ref.provider} : ${ref.excerpt}" }.joinToString("\n")
            if (!app.localAi.canGenerate) { speak(fallback); return@compare }
            phase.text = "SYNTHÈSE DES SOURCES"
            localGeneration = app.localAi.generateFast(webSynthesisPrompt(topic, sources), 192) { answer ->
                if (!active || generation != id || isDeviceLocked(context)) return@generateFast
                localGeneration = null
                val summary = answer.getOrNull()?.takeIf { validWebSynthesis(it, minOf(4, sources.size)) }
                speak(if (summary != null) "Synthèse locale des extraits, à vérifier. $summary" else fallback)
            }
        }
    }

    private fun answerNaturally(phrase: String, id: Int) {
        val cloud = app.cloud
        val owner = cloud.owner
        val memories = if (cloud.settings(owner).memory) {
            MemoryRecall.relevant(phrase, cloud.data.list(owner, CloudTable.MEMORIES),
                voiceTurns.lastOrNull { it.role == "user" }?.content.orEmpty())
                .map { it.data.optString("content") }
        } else emptyList()
        streamingReply = true
        sentenceStream.clear()
        speechQueue.clear()
        localGeneration = app.localAi.generateStreaming(localAiPrompt(phrase, voiceTurns.toList(), memories, voiceLanguage), voiceTokenBudget(phrase), { partial ->
            if (active && generation == id && !isDeviceLocked(context)) {
                streamDisplay = partial
                speechQueue.addAll(sentenceStream.take(partial))
                drainSpeech()
                status.text = partial
            }
        }) { result ->
            if (!active || generation != id || isDeviceLocked(context)) return@generateStreaming
            localGeneration = null
            val reply = result.getOrElse { it.message ?: "Le modèle n’a pas pu répondre. Tu peux réessayer." }
            if (result.isSuccess) {
                voiceTurns.addLast(LocalAiTurn("user", phrase))
                voiceTurns.addLast(LocalAiTurn("assistant", reply))
                while (voiceTurns.size > 10) voiceTurns.removeFirst()
                speechQueue.addAll(sentenceStream.take(reply, finished = true))
            } else speechQueue.add("La génération s’est interrompue. $reply")
            streamingReply = false
            streamDisplay = reply
            drainSpeech()
            status.text = reply
            if (!speaking && pendingSpeech == null && speechQueue.isEmpty()) resumeListening(id)
        }
    }

    private fun drainSpeech() {
        if (speechUnavailable) { speechQueue.clear(); return }
        if (!speaking && pendingSpeech == null && speechQueue.isNotEmpty()) {
            speak(speechQueue.removeFirst())
            streamDisplay?.let { status.text = it }
        }
    }

    private fun clearProposal() {
        proposedTasks = null
        proposedAction = null
        confirmAction.visibility = GONE
        cancelPlan.visibility = GONE
    }

    private fun describeProposal(action: VoiceCommand) = when (action) {
        is VoiceCommand.Open -> "Ouvrir " + action.name + " ?"
        is VoiceCommand.Settings -> "Ouvrir les réglages " + action.section + " ?"
        is VoiceCommand.Volume -> "Appliquer le changement de volume ?"
        is VoiceCommand.Draft -> when (action.channel) {
            "call" -> "Préparer un appel à vérifier ?"
            "whatsapp" -> "Préparer un brouillon WhatsApp à vérifier ?"
            else -> "Préparer un brouillon SMS à vérifier ?"
        }
        else -> "Exécuter cette action Android ?"
    }

    private fun releaseRecognizer() {
        val old = currentRecognizer ?: return
        currentRecognizer = null
        old.cancel()
        old.destroy()
    }

    private fun chooseVoiceLanguage() {
        pauseForMedia()
        active = true
        val options = voiceLocales.values.toMutableList()
        if (Build.VERSION.SDK_INT >= 34) options.add("Automatique · selon le moteur local")
        android.app.AlertDialog.Builder(context).setTitle("Conversation locale · commandes en français")
            .setItems(options.toTypedArray()) { _, index ->
                automaticVoice = index == voiceLocales.size
                if (!automaticVoice) voiceTag = voiceLocales.keys.elementAt(index)
                voicePrefs.edit().putBoolean("auto", automaticVoice).putString("locale", voiceTag).apply()
                speechUnavailable = false
                status.text = options[index] + " · Touche Micro pour reprendre."
            }.setNegativeButton("Annuler", null).show()
    }

    private fun chooseSpeechRate() {
        pauseForMedia()
        active = true
        val rates = floatArrayOf(0.85f, 1.0f, 1.15f)
        android.app.AlertDialog.Builder(context).setTitle("Débit de la voix locale")
            .setSingleChoiceItems(arrayOf("Lent", "Normal", "Rapide"), rates.indices.firstOrNull { rates[it] == speechRate } ?: 1) { dialog, index ->
                speechRate = safeVoiceRate(rates[index])
                voicePrefs.edit().putFloat("rate", speechRate).apply()
                status.text = "Débit enregistré. Touche Micro pour reprendre."
                dialog.dismiss()
            }.setNegativeButton("Annuler", null).show()
    }

    private fun speak(text: String) {
        status.text = text
        phase.text = "RÉPONSE"
        orb.working()
        pendingSpeech = generation to text
        if (speechUnavailable) {
            pendingSpeech = null
            phase.text = "RÉPONSE ÉCRITE · VOIX INDISPONIBLE"
            resumeListening(generation)
        } else if (speechReady) {
            playPendingSpeech()
        } else prepareSpeech()
    }

    private fun prepareSpeech() {
        if (speech == null) {
            // Ignore callbacks from a voice engine destroyed during a pause or close.
            var created: TextToSpeech? = null
            created = TextToSpeech(context) { result ->
                handler.post {
                    if (active && created != null && speech === created) {
                        speechReady = result == TextToSpeech.SUCCESS
                        speechUnavailable = !speechReady
                        if (speechUnavailable) speechQueue.clear()
                        if (speechReady) {
                            installSpeechListener()
                            playPendingSpeech()
                        } else if (pendingSpeech != null) {
                            pendingSpeech = null
                            phase.text = "RÉPONSE ÉCRITE · VOIX INDISPONIBLE"
                            resumeListening(generation)
                        }
                    }
                }
            }
            speech = created
        }
    }

    private fun playPendingSpeech() {
        val (id, message) = pendingSpeech ?: return
        pendingSpeech = null
        if (!active || id != generation) return
        val engine = speech ?: return
        val set = runCatching {
            val voice = engine.voices.orEmpty().filter {
                it.locale.language == voiceLanguage && !it.isNetworkConnectionRequired &&
                    !it.features.orEmpty().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)
            }.maxWithOrNull(compareBy<android.speech.tts.Voice> { it.quality }.thenByDescending { it.latency })
            voice != null && engine.setVoice(voice) == TextToSpeech.SUCCESS
        }.getOrDefault(false)
        if (!set) {
            speechUnavailable = true
            speechQueue.clear()
            phase.text = "RÉPONSE ÉCRITE · VOIX LOCALE ABSENTE · $voiceTag"
            return resumeListening(id)
        }
        engine.setSpeechRate(speechRate)
        speechId = "omniai-$id-${++speechSequence}"
        spokenAnswer = (if (voiceLanguage == "fr") frenchSpeechText(message) else message).take(TextToSpeech.getMaxSpeechInputLength())
        speaking = engine.speak(spokenAnswer,
            TextToSpeech.QUEUE_FLUSH, null, speechId) == TextToSpeech.SUCCESS
        if (!speaking) {
            speechId = ""
            speechUnavailable = true
            speechQueue.clear()
            phase.text = "RÉPONSE ÉCRITE · VOIX INDISPONIBLE"
            resumeListening(id)
        }
    }

    private fun installSpeechListener() {
        speech?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) {
                handler.post {
                    if (speaking && utteranceId == speechId) monitorInterruption(generation)
                }
            }
            override fun onDone(utteranceId: String) = finished(utteranceId)
            @Deprecated("Android callback")
            override fun onError(utteranceId: String) = finished(utteranceId)
            private fun finished(id: String) {
                handler.post {
                    if (id == speechId) {
                        speechId = ""
                        speaking = false
                        stopInterruption()
                        drainSpeech()
                        if (!speaking && pendingSpeech == null && speechQueue.isEmpty()) resumeListening(generation)
                    }
                }
            }
        })
    }

    private fun resumeListening(id: Int) {
        if (streamingReply || speechQueue.isNotEmpty()) return
        orb.listening(false)
        if (!handsFree || proposedAction != null || proposedTasks != null) return
        handler.postDelayed({
            if (active && id == generation && handsFree && isShown && !isDeviceLocked(context)) listen()
        }, 220)
    }

    private fun monitorInterruption(id: Int) {
        if (!handsFree || !active || !speaking || id != generation || stopRecognizer != null ||
            !isShown || !hasMicrophone(context) || isDeviceLocked(context)) return
        val mic = runCatching { privateVoiceRecognizer(context) }.getOrNull() ?: return
        stopRecognizer = mic
        val answerSpoken = spokenAnswer
        mic.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (stopRecognizer === mic && id == generation) phase.text = "RÉPONSE · MICRO LOCAL"
            }
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
            override fun onError(error: Int) {
                if (stopRecognizer !== mic) return
                stopInterruption()
                phase.text = "RÉPONSE"
                if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
                    handler.postDelayed({ monitorInterruption(id) }, 350)
            }
            override fun onPartialResults(results: Bundle?) = interrupt(results, false)
            override fun onResults(results: Bundle?) = interrupt(results, true)
            private fun interrupt(results: Bundle?, final: Boolean) {
                if (!active || !speaking || id != generation || stopRecognizer !== mic) return
                val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                val next = interruptionRequest(heard, answerSpoken, final)
                if (next == null) {
                    if (final) {
                        stopInterruption()
                        phase.text = "RÉPONSE"
                        handler.postDelayed({ monitorInterruption(id) }, 350)
                    }
                    return
                }
                speaking = false
                speechId = ""
                streamDisplay = null
                speech?.stop()
                stopInterruption()
                localGeneration?.cancel()
                localGeneration = null
                streamingReply = false
                speechQueue.clear()
                sentenceStream.clear()
                pendingSpeech = null
                generation++
                status.text = "Réponse interrompue."
                if (final && !next.isNullOrBlank()) execute(next) else resumeListening(generation)
            }
        })
        runCatching { mic.startListening(recognitionIntent(voiceTag)) }.onFailure { stopInterruption() }
    }

    private fun trackLive(task: AssistantOperation, id: Int) {
        LiveScreenState.trackAnalysis(task)
        fun checkSession() {
            if (!active || id != generation || localGeneration !== task) return
            if (task.canceled || !LiveScreenState.running || isDeviceLocked(context)) {
                task.cancel()
                localGeneration = null
                phase.text = "ANALYSE ARRÊTÉE"
                status.text = "Partage interrompu ou écran indisponible."
            } else handler.postDelayed({ checkSession() }, 500)
        }
        handler.postDelayed({ checkSession() }, 500)
    }

    private fun stopInterruption() {
        val mic = stopRecognizer ?: return
        stopRecognizer = null
        mic.cancel()
        mic.destroy()
    }

    private fun voiceControl(icon: Icon, label: String, action: () -> Unit) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        contentDescription = label
        isFocusable = true
        val main = voiceHome && icon == Icon.MIC
        val size = dp(if (main) 76 else if (voiceHome) 54 else 44)
        val symbol = dp(if (main) 31 else 23)
        addView(FrameLayout(context).apply {
            background = pressedSurface(if (main) Palette.accent else Palette.background, 48, if (main) Palette.accent else Palette.outline)
            addView(Glyph(context,icon,if (main) Palette.onAccent else Palette.text),FrameLayout.LayoutParams(symbol,symbol,Gravity.CENTER))
        },size,size)
        if (!voiceHome) addView(display(label,12f,Palette.muted))
        setOnClickListener { action() }
    }

    private fun display(value: String, size: Float, color: Int) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(color)
        gravity = Gravity.CENTER
        maxLines = 3
        setPadding(0, dp(3), 0, dp(3))
    }

    private fun button(label: String, fill: Int, color: Int, action: () -> Unit) = Button(context).apply {
        text = label
        isAllCaps = false
        setTextColor(color)
        backgroundTintList = null
        background = pressedSurface(fill, 15)
        setOnClickListener { action() }
    }

    private fun dp(value: Int) = (resources.displayMetrics.density * value).toInt()


}

private class VoiceOrb(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var animation: ValueAnimator? = null
    private var pulse = 0f
    private var rms = 0f
    private val knot = context.getDrawable(R.drawable.omniai_knot)!!.mutate()

    fun working() {
        listening(true)
        animation?.duration = 1800
    }

    fun level(value: Float) {
        rms = ((value + 2f) / 12f).coerceIn(0f, 1f)
        invalidate()
    }

    fun listening(enabled: Boolean) {
        animation?.cancel()
        animation = null
        val power = context.getSystemService(android.os.PowerManager::class.java)
        if (enabled && !power.isPowerSaveMode && (Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled())) {
            animation = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 900
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                interpolator = AccelerateDecelerateInterpolator()
                addUpdateListener {
                    pulse = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else {
            pulse = 0f
            rms = 0f
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val d = minOf(width,height)
        val side = (d * (.9f + .025f*pulse + .04f*rms)).toInt()
        val x = width/2
        val y = height*45/100
        knot.setBounds(x-side/2,y-side/2,x+side/2,y+side/2)
        knot.draw(canvas)
        paint.color = Palette.accent
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = d*.006f
        for (i in -17..17) {
            val wave = kotlin.math.abs(kotlin.math.sin(i*1.72f+pulse*6.28f))
            val h = d*(.003f+(.029f+rms*.03f)*wave*(1f-kotlin.math.abs(i)/18f))
            val cx = x+i*d*.019f
            canvas.drawLine(cx,height*.94f-h,cx,height*.94f+h,paint)
        }
    }

    override fun onDetachedFromWindow() {
        listening(false)
        super.onDetachedFromWindow()
    }
}
