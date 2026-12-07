package com.omniai.app

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.app.assist.AssistContent
import android.app.assist.AssistStructure
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.View
import android.view.WindowManager
import androidx.annotation.RequiresApi
import java.util.concurrent.Executors

class OmniaiVoiceService : VoiceInteractionService()

class OmniaiVoiceSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = OmniaiVoiceSession(this)
}

private class OmniaiVoiceSession(private val sessionContext: Context) : VoiceInteractionSession(sessionContext) {
    private val main = Handler(Looper.getMainLooper())
    private val analyzer = Executors.newSingleThreadExecutor()
    private var panel: VoicePanel? = null
    private var shown = false
    private var live = false
    private var revision = 0
    private var remaining = 0
    private var report: ScreenReport? = null
    private var waiting: ((ScreenReport?) -> Unit)? = null
    private var screenGeneration: AssistantOperation? = null
    private val refreshLoop = object : Runnable {
        override fun run() {
            if (!shown || !live) return
            if (!contextAllowed() || remaining-- <= 0) {
                stopLive()
                return
            }
            requestContext()
            main.postDelayed(this, 4_000)
        }
    }

    override fun onCreate() {
        super.onCreate()
        applyScreenPolicy()
    }

    override fun onCreateContentView(): View {
        return VoicePanel(sessionContext, ::openFromSession, { hide() }, {
            openFromSession(Intent(sessionContext, MainActivity::class.java).putExtra("voice_settings", true))
            hide()
        }, ::askAboutScreen, ::toggleLive).also { panel = it }
    }

    @Suppress("DEPRECATION")
    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        val wasShown = shown
        shown = true
        applyScreenPolicy()
        window?.window?.apply {
            clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        if (!wasShown && args?.getBoolean(REFRESH) != true) panel?.post { if (shown) panel?.activate() }
    }

    override fun onHide() {
        shown = false
        clearLocalState()
        panel?.deactivate()
        super.onHide()
    }

    override fun onDestroy() {
        shown = false
        clearLocalState()
        analyzer.shutdownNow()
        panel?.deactivate()
        panel = null
        super.onDestroy()
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onHandleAssist(data: Bundle?, structure: AssistStructure?, content: AssistContent?) {
        inspect(structure, content)
    }

    @RequiresApi(29)
    override fun onHandleAssist(state: AssistState) {
        if (state.isFocused) inspect(state.assistStructure, state.assistContent)
    }

    private fun inspect(structure: AssistStructure?, content: AssistContent?) {
        if (!shown || !contextAllowed()) return
        val requested = ++revision
        report = null
        analyzer.execute {
            val value = captureAssistText(sessionContext, structure, content)
            main.post {
                if (!shown || requested != revision || !contextAllowed()) return@post
                report = value
                val callback = waiting
                waiting = null
                callback?.invoke(value)
                if (live && callback == null) {
                    panel?.screenStatus(value?.answer("résume") ?: unavailable, true)
                }
            }
        }
    }

    private fun askAboutScreen(question: String, reply: (String) -> Unit): Boolean {
        val query = VoiceCommands.normalize(question)
        val instruction = isScreenRequest(query)
        if (!instruction) return false
        screenGeneration?.cancel()
        screenGeneration = null
        if (Build.VERSION.SDK_INT < 26) {
            reply("Le contexte d’écran exige Android 8 ou supérieur. L’OCR local reste accessible dans OMNIAI.")
            return true
        }
        if (!contextAllowed()) {
            reply("Active le contexte d’écran dans l’onglet Android d’OMNIAI, puis utilise le geste Assistant.")
            return true
        }
        val answer: (ScreenReport?) -> Unit = { current ->
            if (current == null) reply(unavailable)
            else {
                val target = requestedTranslation(question)
                if (target == null) explainScreen(current, question, query, reply)
                else {
                    panel?.screenStatus("Traduction locale en cours…", live)
                    translateLocally(current.excerpt(), target) {
                        if (shown && contextAllowed()) reply(it.getOrElse { error -> error.message.orEmpty() })
                    }
                }
            }
        }
        val cached = report
        if (cached != null) answer(cached) else {
            waiting = answer
            requestContext()
            main.postDelayed({
                if (waiting === answer) {
                    waiting = null
                    answer(null)
                }
            }, 4_000)
        }
        return true
    }

    private fun explainScreen(report: ScreenReport, question: String, query: String, reply: (String) -> Unit) {
        val setting = report.statedSetting(question)
        if (setting != null) {
            reply(setting)
            return
        }
        val model = (sessionContext.applicationContext as OmniaiApplication).localAi
        val fallback = report.answer(question)
        if (!model.ready || query.startsWith("ou ") || query.startsWith("comment ")) {
            reply(fallback)
            return
        }
        panel?.screenStatus("Analyse de l’écran sur l’appareil…", live)
        screenGeneration = model.generate(screenAnalysisPrompt(question, report.source, report.excerpt()), 112) { result ->
            screenGeneration = null
            if (shown && contextAllowed()) reply(result.getOrDefault(fallback))
        }
    }

    private fun toggleLive(): Boolean {
        if (live) {
            stopLive()
            return false
        }
        if (!contextAllowed()) {
            panel?.screenStatus("Le contexte d’écran doit être autorisé dans l’onglet Android.", false)
            return false
        }
        live = true
        remaining = 30
        panel?.screenStatus("Analyse du texte Android en direct.", true)
        main.post(refreshLoop)
        return true
    }

    private fun stopLive() {
        live = false
        main.removeCallbacks(refreshLoop)
        revision++
        report = null
        waiting = null
        screenGeneration?.cancel()
        screenGeneration = null
        panel?.screenStatus("Analyse en direct arrêtée.", false)
    }

    private fun requestContext() {
        if (!shown || !contextAllowed()) return
        applyScreenPolicy()
        runCatching { show(Bundle().apply { putBoolean(REFRESH, true) }, SHOW_WITH_ASSIST) }
    }

    private fun contextAllowed() = Build.VERSION.SDK_INT >= 26 && isScreenContextEnabled(sessionContext) && !isDeviceLocked(sessionContext)

    private fun applyScreenPolicy() {
        setDisabledShowContext(if (contextAllowed()) SHOW_WITH_SCREENSHOT else SHOW_WITH_SCREENSHOT or SHOW_WITH_ASSIST)
    }

    private fun clearLocalState() {
        live = false
        revision++
        main.removeCallbacksAndMessages(null)
        waiting = null
        report = null
        screenGeneration?.cancel()
        screenGeneration = null
    }

    private fun openFromSession(intent: Intent) {
        if (Build.VERSION.SDK_INT >= 26) startAssistantActivity(intent)
        else sessionContext.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    companion object {
        private const val REFRESH = "omniai_context_refresh"
        private const val unavailable = "Android ne partage pas de texte exploitable pour cet écran. Il peut être protégé."
    }
}

class VoiceToolActivity : Activity() {
    private lateinit var panel: VoicePanel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawableResource(android.R.color.transparent)
        panel = VoicePanel(this, { startActivity(it) }, { finish() }, { askForMicrophone() })
        setContentView(panel)
        panel.post {
            val routine = intent.getStringExtra("routine_id")
            if (routine != null) {
                if (savedInstanceState == null) panel.startSavedRoutine(routine)
            } else if (hasMicrophone(this) || savedInstanceState != null) panel.activate()
            else askForMicrophone()
        }
    }

    override fun onStop() {
        panel.deactivate()
        super.onStop()
    }

    private fun askForMicrophone() {
        if (hasMicrophone(this)) panel.activate()
        else requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), MICROPHONE_REQUEST)
    }

    override fun onRequestPermissionsResult(request: Int, permission: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(request, permission, results)
        if (request == MICROPHONE_REQUEST) panel.activate()
    }

    companion object {
        private const val MICROPHONE_REQUEST = 41
    }
}

internal fun hasMicrophone(context: Context) =
    context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

internal fun isDeviceLocked(context: Context) =
    context.getSystemService(KeyguardManager::class.java).isDeviceLocked

internal fun recognitionIntent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fr-FR")
    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
    .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
    .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)

internal fun deviceRecognizer(context: Context): SpeechRecognizer? {
    if (Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
        return SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
    }
    val service = context.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
        .firstOrNull { it.serviceInfo.enabled && it.serviceInfo.packageName != context.packageName }?.serviceInfo
        ?: return null
    return SpeechRecognizer.createSpeechRecognizer(context, ComponentName(service.packageName, service.name))
}

class OmniaiRecognitionBridge : RecognitionService() {
    private var delegate: SpeechRecognizer? = null

    override fun onStartListening(intent: Intent, callback: Callback) {
        if (isDeviceLocked(this)) {
            callback.error(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
            return
        }
        release()
        val recognizer = deviceRecognizer(this)
        if (recognizer == null) {
            callback.error(SpeechRecognizer.ERROR_CLIENT)
            return
        }
        delegate = recognizer
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { callback.readyForSpeech(params ?: Bundle()) }
            override fun onBeginningOfSpeech() { callback.beginningOfSpeech() }
            override fun onRmsChanged(rmsdB: Float) { callback.rmsChanged(rmsdB) }
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() { callback.endOfSpeech() }
            override fun onPartialResults(partialResults: Bundle?) { callback.partialResults(partialResults ?: Bundle()) }
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
            override fun onError(error: Int) {
                callback.error(error)
                release()
            }
            override fun onResults(results: Bundle?) {
                callback.results(results ?: Bundle())
                release()
            }
        })
        recognizer.startListening(Intent(intent).putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true))
    }

    override fun onStopListening(callback: Callback) { delegate?.stopListening() }
    override fun onCancel(callback: Callback) { release() }

    override fun onDestroy() {
        release()
        super.onDestroy()
    }

    private fun release() {
        delegate?.destroy()
        delegate = null
    }
}
