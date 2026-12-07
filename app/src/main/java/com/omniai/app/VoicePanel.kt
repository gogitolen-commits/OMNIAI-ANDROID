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
import java.util.Locale

internal class VoicePanel(
    source: Context,
    launch: (Intent) -> Unit,
    private val close: () -> Unit,
    private val askForMic: () -> Unit,
    private val screenQuestion: ((String, (String) -> Unit) -> Boolean)? = null,
    private val directMode: (() -> Boolean)? = null
) : FrameLayout(ContextThemeWrapper(source, R.style.AppTheme)) {
    private val handler = Handler(Looper.getMainLooper())
    private val runner = VoiceActionRunner(context, launch)
    private val app get() = context.applicationContext as OmniaiApplication
    private var localGeneration: AssistantOperation? = null
    private var proposedAction: VoiceCommand? = null
    private var currentRecognizer: SpeechRecognizer? = null
    private var speech: TextToSpeech? = null
    private var speechReady = false
    private var pendingSpeech: Pair<Int, String>? = null
    private var active = false
    private var generation = 0
    private var wakeMode = false
    private var wakeUntil = 0L
    private var wakeButton: Button? = null
    private var wakeConsent = false
    private val wakeBadge = display("●  MICRO LOCAL · HEY OMNIAI", 13f, Palette.cyan).apply { visibility = GONE }
    private lateinit var surface: View
    private val orb = VoiceOrb(context)
    private val title = display("Assistant vocal", 23f, Palette.text)
    private val status = display("Dis une commande Android.", 15f, Palette.muted).apply { maxLines = 7 }
    private val indicator = display("", 13f, Palette.cyan).apply { visibility = GONE }
    private var liveButton: Button? = null
    private val utterance = display("", 15f, Palette.text)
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
    private val listenButton = button("Micro", Palette.elevated, Palette.text) { listen() }
    private val confirmAction = button("Confirmer l’action", Palette.cyan, Palette.onCyan) {
        val command = proposedAction
        clearProposal()
        if (command != null && active && !isDeviceLocked(context)) runCommands(listOf(command), generation)
    }.apply { visibility = GONE }

    init {
        setBackgroundColor(0x280B0618)
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(19), dp(12), dp(19), dp(16))
            background = rounded(Palette.surface, 32, Palette.outline)
            addView(orb, dp(118), dp(118))
            addView(title, -1, -2)
            addView(indicator, -1, -2)
            addView(wakeBadge, -1, -2)
            addView(status, -1, -2)
            addView(utterance, -1, -2)
            addView(confirmAction, -1, dp(48))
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
            val editor = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(input, LinearLayout.LayoutParams(0, -2, 1f))
                addView(button("Exécuter", Palette.elevated, Palette.text) {
                    val command = input.text.toString().trim()
                    if (command.isNotEmpty()) execute(command)
                }, LinearLayout.LayoutParams(-2, dp(48)).apply { marginStart = dp(8) })
            }
            addView(editor, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            val controls = LinearLayout(context).apply {
                addView(listenButton, LinearLayout.LayoutParams(0, dp(50), 1f).apply { marginEnd = dp(4) })
                addView(button("Arrêter", Palette.cyan, Palette.onCyan) { stopAndClose() },
                    LinearLayout.LayoutParams(0, dp(50), 1f).apply { marginStart = dp(4) })
            }
            addView(controls, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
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
                        generation++
                        handler.removeCallbacksAndMessages(null)
                        releaseRecognizer()
                        orb.listening(false)
                        wakeConsent = true
                        wakeButton?.text = "Autoriser le micro local · 30 s"
                        status.text = "Le micro local attend le mot d’activation pendant 30 secondes, panneau ouvert."
                    }
                }
            }
            wakeButton = trigger
            card.addView(trigger, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(6) })
        }
        val width = if (resources.configuration.screenWidthDp >= 600) dp(560) else -1
        surface = card
        addView(card, LayoutParams(width, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            setMargins(dp(12), dp(8), dp(12), dp(12))
        })
    }

    fun activate(listenNow: Boolean = true) {
        if (!isAttachedToWindow) return
        active = true
        if (listenNow) listen()
        else status.text = "Touche Micro pour parler, ou écris une commande."
    }

    fun screenStatus(message: String, live: Boolean) {
        status.text = message
        indicator.text = if (live) "●  DIRECT · TEXTE ANDROID" else ""
        indicator.visibility = if (live) VISIBLE else GONE
        liveButton?.text = if (live) "Arrêter le direct" else "Analyse en direct"
    }

    fun deactivate() {
        active = false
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
        orb.listening(false)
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

    private fun stopAndClose() {
        deactivate()
        close()
    }

    private fun listen(wake: Boolean = false, localOnly: Boolean = false) {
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
            listenButton.text = "Autoriser le micro"
            listenButton.setOnClickListener { askForMic() }
            return
        }
        listenButton.text = "Micro"
        listenButton.setOnClickListener { listen() }
        generation++
        val id = generation
        handler.removeCallbacksAndMessages(null)
        releaseRecognizer()
        speech?.stop()
        val recognizer = runCatching {
            if ((wake || localOnly) && Build.VERSION.SDK_INT >= 31) SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            else deviceRecognizer(context)
        }.getOrNull()
        if (recognizer == null) {
            endWake("La reconnaissance vocale Android est indisponible. Tu peux écrire la commande.")
            return
        }
        currentRecognizer = recognizer
        wakeMode = wake
        if (wake) {
            wakeBadge.visibility = VISIBLE
            wakeButton?.text = "Arrêter l’écoute Hey OMNIAI"
            handler.postDelayed({ if (id == generation) endWake("Écoute terminée.") },
                (wakeUntil - SystemClock.elapsedRealtime()).coerceAtLeast(0))
        }
        status.text = if (wake) "Dis « Hey OMNIAI », puis ta commande." else "À l’écoute…"
        utterance.text = ""
        orb.listening(true)
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) {
                if (id == generation) orb.level(rmsdB)
            }
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() {
                if (id == generation && !wakeMode) status.text = "Reconnaissance en cours…"
            }
            override fun onError(error: Int) {
                if (!active || id != generation) return
                releaseRecognizer()
                orb.listening(false)
                if (wakeMode) {
                    if (error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || error == SpeechRecognizer.ERROR_NO_MATCH) retryWake(id)
                    else endWake("Écoute locale indisponible. Vérifie le moteur vocal Android.")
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
                if (!active || id != generation) return
                val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                releaseRecognizer()
                orb.listening(false)
                if (wakeMode) {
                    val request = wakeCommand(heard.orEmpty())
                    if (request == null) retryWake(id)
                    else if (!isDeviceLocked(context) && isShown) {
                        resetWake()
                        if (request.isBlank()) listen(localOnly = true) else execute(request)
                    } else endWake("Écoute arrêtée.")
                } else if (heard.isNullOrBlank()) status.text = "Aucune commande reconnue."
                else execute(heard)
            }
            override fun onPartialResults(partialResults: Bundle?) {
                if (active && id == generation && !wakeMode) {
                    utterance.text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull().orEmpty().take(180)
                }
            }
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        val started = runCatching { recognizer.startListening(recognitionIntent()) }.isSuccess
        if (!started) {
            releaseRecognizer()
            orb.listening(false)
            endWake("Le micro est indisponible. Tu peux écrire la commande.")
        }
    }

    private fun retryWake(id: Int) {
        status.text = "En attente de « Hey OMNIAI »…"
        handler.postDelayed({
            if (id == generation && active && isShown && wakeUntil > SystemClock.elapsedRealtime() &&
                !isDeviceLocked(context)) listen(wake = true)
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
        handler.removeCallbacksAndMessages(null)
        releaseRecognizer()
        resetWake()
        orb.listening(false)
        status.text = message
    }

    private fun execute(phrase: String) {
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
        orb.listening(false)
        speech?.stop()
        utterance.text = phrase.take(160)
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
        val commands = VoiceCommands.parse(phrase)
        if (commands != null) runCommands(commands, id)
        else if (app.localAi.ready) interpretNaturally(phrase, id)
        else {
            val simple = localAssistantReply(phrase, emptyList(), "fr")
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
        if (actions.size > 10) {
            status.text = "Cette suite contient trop de commandes."
            return
        }
        val outcome = mutableListOf<String>()
        fun advance(index: Int) {
            if (!active || generation != id || isDeviceLocked(context)) return
            val command = actions[index]
            if (command == VoiceCommand.Stop) {
                stopAndClose()
                return
            }
            val response = runner.perform(command)
            outcome.add(response)
            status.text = response
            val next = index + 1
            if (command is VoiceCommand.Pause) {
                handler.postDelayed({
                    if (active && generation == id && !isDeviceLocked(context)) {
                        if (next < actions.size) advance(next) else speak("Pause terminée.")
                    }
                }, command.seconds * 1000L)
            } else if (next == actions.size) speak(outcome.joinToString(" "))
            else handler.postDelayed({ advance(next) }, 350)
        }
        advance(0)
    }

    private fun interpretNaturally(phrase: String, id: Int) {
        status.text = "Chargement de l’IA locale…"
        if (!looksLikeAndroidRequest(phrase)) {
            answerNaturally(phrase, id)
            return
        }
        localGeneration = app.localAi.generate(modelActionPrompt(phrase), 84) { generated ->
            if (!active || generation != id || isDeviceLocked(context)) return@generate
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

    private fun answerNaturally(phrase: String, id: Int) {
        val cloud = app.cloud
        val owner = cloud.owner
        val memories = if (cloud.settings(owner).memory) {
            MemoryRecall.relevant(phrase, cloud.data.list(owner, CloudTable.MEMORIES))
                .map { it.data.optString("content") }
        } else emptyList()
        localGeneration = app.localAi.generate(localAiPrompt(phrase, emptyList(), memories, "fr"), 112) { result ->
            if (!active || generation != id || isDeviceLocked(context)) return@generate
            localGeneration = null
            val reply = result.getOrElse { "Le modèle n’a pas pu répondre. Tu peux réessayer." }
            status.text = reply
            speak(reply)
        }
    }

    private fun clearProposal() {
        proposedAction = null
        confirmAction.visibility = GONE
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

    private fun speak(text: String) {
        pendingSpeech = generation to text
        if (speechReady) {
            playPendingSpeech()
        } else if (speech == null) {
            speech = TextToSpeech(context) { result ->
                handler.post {
                    if (active && speech != null) {
                        speechReady = result == TextToSpeech.SUCCESS
                        if (speechReady) playPendingSpeech()
                    }
                }
            }
        }
    }

    private fun playPendingSpeech() {
        val (id, message) = pendingSpeech ?: return
        pendingSpeech = null
        if (!active || id != generation) return
        val engine = speech ?: return
        if (engine.setLanguage(Locale.FRANCE) >= TextToSpeech.LANG_AVAILABLE) {
            engine.speak(message.take(TextToSpeech.getMaxSpeechInputLength()),
                TextToSpeech.QUEUE_FLUSH, null, "omniai-" + id)
        }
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

    fun level(value: Float) {
        rms = ((value + 2f) / 12f).coerceIn(0f, 1f)
        invalidate()
    }

    fun listening(enabled: Boolean) {
        animation?.cancel()
        animation = null
        if (enabled) {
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
        val x = width / 2f
        val y = height / 2f
        val radius = minOf(x, y) * (0.70f + pulse * 0.12f + rms * 0.09f)
        paint.style = Paint.Style.FILL
        paint.shader = RadialGradient(x, y, radius * 1.25f,
            intArrayOf(0xEA4D2DDD.toInt(), 0x994823D2.toInt(), 0x00101020), null, Shader.TileMode.CLAMP)
        canvas.drawCircle(x, y, radius * 1.25f, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = resources.displayMetrics.density * 1.5f
        paint.color = Palette.cyan
        paint.alpha = (150 + pulse * 95).toInt()
        canvas.drawCircle(x, y, radius * 0.72f, paint)
        paint.color = Palette.accent
        paint.alpha = (90 + pulse * 80).toInt()
        canvas.drawCircle(x, y, radius * 0.97f, paint)
        drawInfinity(canvas, x, y, radius * 0.45f, paint)
    }

    override fun onDetachedFromWindow() {
        listening(false)
        super.onDetachedFromWindow()
    }
}
