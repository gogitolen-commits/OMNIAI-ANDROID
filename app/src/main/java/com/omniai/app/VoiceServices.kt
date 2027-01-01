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
import android.graphics.Bitmap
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

class OmniaiVoiceService : VoiceInteractionService() {
    private var registered = false
    private val wakeReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != WakeTrialService.DETECTED || isDeviceLocked(context)) return
            if (isActiveService(context, ComponentName(context, OmniaiVoiceService::class.java))) {
                // Do not request screen data or execute a command from the wake signal.
                runCatching { showSession(Bundle(), 0) }
            }
        }
    }

    override fun onReady() {
        super.onReady()
        if (!registered) {
            androidx.core.content.ContextCompat.registerReceiver(this, wakeReceiver,
                android.content.IntentFilter(WakeTrialService.DETECTED),
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
            registered = true
        }
    }

    override fun onShutdown() {
        releaseReceiver()
        super.onShutdown()
    }

    override fun onDestroy() {
        releaseReceiver()
        super.onDestroy()
    }

    private fun releaseReceiver() {
        if (registered) {
            unregisterReceiver(wakeReceiver)
            registered = false
        }
    }
}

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
    private data class VisionRequest(val question: String, val reply: (String) -> Unit) {
        var bounds: android.graphics.Rect? = null
        var bitmap: Bitmap? = null
    }
    private var pendingVision: VisionRequest? = null
    private var screenImage: java.io.File? = null
    private var sceneAnswer = ""
    private var lastLiveSummary: String? = null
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
        }, ::askAboutScreen, ::toggleLive, camera = {
            openFromSession(Intent(sessionContext, VoiceToolActivity::class.java).putExtra("voice_camera", true))
            hide()
        }, cancelScreen = {
            revision++
            waiting = null
            pendingVision?.let { finishVisionRequest(it) }
            screenGeneration?.cancel()
            screenGeneration = null
        }, liveCapture = {
            openFromSession(Intent(sessionContext, LiveVisionConsentActivity::class.java))
            hide()
        }, openImageStudio = { prompt ->
            openFromSession(Intent(sessionContext, ImageStudioActivity::class.java).apply {
                if (prompt != null) putExtra("photo_prompt", prompt)
            })
            hide()
        }).also { panel = it }
    }

    @Suppress("DEPRECATION")
    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        sessionContext.stopService(Intent(sessionContext, WakeTrialService::class.java))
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
                pendingVision?.let { vision ->
                    val bounds = runCatching {
                        if (value == null || structure?.windowNodeCount != 1) null
                        else structure.getWindowNodeAt(0).let {
                            android.graphics.Rect(it.left, it.top, it.left + it.width, it.top + it.height)
                        }
                    }.getOrNull()
                    if (bounds == null) finishVisionRequest(vision, unavailable)
                    else {
                        vision.bounds = bounds
                        examineScreenshot(vision)
                    }
                }
                val callback = waiting
                waiting = null
                callback?.invoke(value)
                if (live && callback == null) {
                    val summary = value?.answer("résume") ?: unavailable
                    if (summary != lastLiveSummary) {
                        lastLiveSummary = summary
                        panel?.screenStatus(summary, true)
                    }
                }
            }
        }
    }

    override fun onHandleScreenshot(screenshot: Bitmap?) {
        val request = pendingVision ?: return
        if (!shown || !contextAllowed() || screenshot == null) {
            finishVisionRequest(request, "Android ne fournit pas l’image de cet écran.")
            return
        }
        request.bitmap = screenshot
        examineScreenshot(request)
    }

    private fun finishVisionRequest(request: VisionRequest, message: String? = null) {
        if (pendingVision !== request) return
        pendingVision = null
        request.bitmap = null
        applyScreenPolicy()
        message?.let(request.reply)
    }

    private fun examineScreenshot(request: VisionRequest) {
        val image = request.bitmap ?: return
        val bounds = request.bounds ?: return
        val revisionAtCapture = revision
        finishVisionRequest(request)
        analyzer.execute {
            val file = runCatching {
                require(image.width > 0 && image.height > 0 && image.width.toLong() * image.height <= 20_000_000)
                require(bounds.intersect(0, 0, image.width, image.height))
                val margin = (sessionContext.resources.displayMetrics.density * 24).toInt()
                bounds.inset(0, margin)
                require(bounds.width() >= 96 && bounds.height() >= 96)
                if (Build.VERSION.SDK_INT >= 28) require(image.width >= bounds.right && image.height >= bounds.bottom)
                val content = Bitmap.createBitmap(image, bounds.left, bounds.top, bounds.width(), bounds.height())
                val software = if (Build.VERSION.SDK_INT >= 26 && content.config == Bitmap.Config.HARDWARE) {
                    content.copy(Bitmap.Config.ARGB_8888, false)
                } else content
                val edge = maxOf(software.width, software.height)
                val (width, height) = visionDimensions(software.width, software.height)
                val reduced = if (edge > maxOf(width, height)) Bitmap.createScaledBitmap(software, width, height, true)
                    else software
                val pixels = (0..8).flatMap { y -> (0..8).map { x ->
                    reduced.getPixel(x * (reduced.width - 1) / 8, y * (reduced.height - 1) / 8)
                } }
                require(pixels.distinct().size >= 4)
                val ocr = com.google.mlkit.vision.text.TextRecognition.getClient(
                    com.google.mlkit.vision.text.latin.TextRecognizerOptions.DEFAULT_OPTIONS
                ).use { recognizer ->
                    val task = recognizer.process(com.google.mlkit.vision.common.InputImage.fromBitmap(reduced, 0))
                    com.google.android.gms.tasks.Tasks.await(task, 8, java.util.concurrent.TimeUnit.SECONDS).text
                }
                require(!ScreenPrivacy.blocksText(ocr))
                storeVisionImage(sessionContext, reduced)
            }.getOrNull()
            main.post {
                if (!shown || !contextAllowed() || revision != revisionAtCapture) file?.delete()
                else if (file == null) request.reply("Android n’a pas fourni une capture exploitable.")
                else {
                    screenImage?.delete()
                    screenImage = file
                    answerScreenImage(file, request.question, request.reply)
                }
            }
        }
    }

    private fun answerScreenImage(file: java.io.File, question: String, reply: (String) -> Unit) {
        val ai = (sessionContext.applicationContext as OmniaiApplication).localAi
        if (!ai.canLook) {
            reply("Installe la vision locale dans OMNIAI pour analyser une image d’écran.")
            return
        }
        panel?.screenStatus("Analyse visuelle sur l’appareil…", false)
        screenGeneration = ai.look(file, visionQuestion(question, sceneAnswer)) { result ->
            screenGeneration = null
            if (shown && contextAllowed() && screenImage == file) {
                val text = result.getOrElse { "La vision locale n’a pas pu analyser cet écran." }
                if (result.isSuccess) sceneAnswer = text.take(450)
                reply(text)
            }
        }
    }

    private fun askAboutScreen(question: String, reply: (String) -> Unit): Boolean {
        val query = VoiceCommands.normalize(question)
        val visionReady = (sessionContext.applicationContext as OmniaiApplication).localAi.canLook
        val visual = isVisualScreenRequest(query, visionReady)
        val followUp = screenImage != null && Regex("\\b(image|capture|bouton|ecran)\\b").containsMatchIn(query)
        if (!visual && !followUp && !isScreenRequest(query)) return false
        pendingVision?.let { finishVisionRequest(it) }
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
        if (visual) {
            val ai = (sessionContext.applicationContext as OmniaiApplication).localAi
            if (!ai.canLook) {
                reply("Installe la vision locale dans OMNIAI. Tu peux encore demander une analyse du texte de l’écran.")
                return true
            }
            if (live) stopLive()
            screenImage?.delete()
            screenImage = null
            sceneAnswer = ""
            report = null
            waiting = null
            revision++
            val request = VisionRequest(question, reply)
            pendingVision = request
            panel?.screenStatus("Demande de capture ponctuelle à Android…", false)
            applyScreenPolicy()
            runCatching { show(Bundle().apply { putBoolean(REFRESH, true) }, SHOW_WITH_ASSIST or SHOW_WITH_SCREENSHOT) }
                .onFailure { finishVisionRequest(request, unavailable) }
            main.postDelayed({ finishVisionRequest(request, unavailable) }, 5_000)
            return true
        }
        if (followUp && requestedTranslation(question) == null) {
            screenImage?.let { answerScreenImage(it, question, reply) }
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
        if (!model.canGenerate || query.startsWith("ou ") || query.startsWith("comment ")) {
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
        lastLiveSummary = null
        remaining = 30
        panel?.screenStatus("Analyse du texte Android en direct.", true)
        main.post(refreshLoop)
        return true
    }

    private fun stopLive() {
        live = false
        lastLiveSummary = null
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
        val blocked = when {
            !contextAllowed() -> SHOW_WITH_SCREENSHOT or SHOW_WITH_ASSIST
            pendingVision == null -> SHOW_WITH_SCREENSHOT
            else -> 0
        }
        setDisabledShowContext(blocked)
    }

    private fun clearLocalState() {
        live = false
        lastLiveSummary = null
        revision++
        main.removeCallbacksAndMessages(null)
        waiting = null
        report = null
        pendingVision?.let { finishVisionRequest(it) }
        screenImage?.delete()
        screenImage = null
        sceneAnswer = ""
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
    private var foreground = false
    private lateinit var panel: VoicePanel
    private val mediaWorker = Executors.newSingleThreadExecutor()
    private var photoOutput: java.io.File? = null
    private var localImage: java.io.File? = null
    private var mediaGeneration = 0
    private var resumeImageVoice = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        window.setBackgroundDrawableResource(android.R.color.transparent)
        photoOutput = savedInstanceState?.getString("camera_file")?.let { java.io.File(it) }
        val voiceHome = intent.getBooleanExtra("voice_home", false)
        panel = VoicePanel(this, { startActivity(it) }, { finish() }, { askForMicrophone() },
            camera = ::takePhoto, gallery = ::choosePhoto, immersive = true,
            voiceHome = voiceHome, openSettings = {
                startActivity(Intent(this, MainActivity::class.java)
                    .putExtra("voice_preferences", true)
                    .putExtra("return_to_voice", true))
            }, openTextChat = {
                startActivity(Intent(this, MainActivity::class.java)
                    .putExtra("open_text_chat", true)
                    .putExtra("return_to_voice", true))
            }, liveCapture = {
                startActivity(Intent(this, LiveVisionConsentActivity::class.java))
            }, openImageStudio = { prompt ->
                startActivity(Intent(this, ImageStudioActivity::class.java).apply {
                    if (prompt != null) putExtra("photo_prompt", prompt)
                })
            })
        if (voiceHome) panel.fitSystemEdges()
        setContentView(panel)
        panel.post {
            val routine = intent.getStringExtra("routine_id")
            val imagePath = intent.getStringExtra("chat_image")
            if (routine != null) {
                if (savedInstanceState == null) panel.startSavedRoutine(routine)
            } else if (imagePath != null) {
                panel.activate(listenNow = false)
                val file = java.io.File(imagePath)
                if (file.parentFile == java.io.File(cacheDir, "vision") && file.isFile) {
                    panel.attachImage(file)
                    resumeVoiceForImage()
                }
            } else if (intent.getBooleanExtra("voice_camera", false) && savedInstanceState == null) {
                panel.activate(listenNow = false)
                takePhoto()
            } else {
                val fromTile = intent.getBooleanExtra("voice_tile", false)
                panel.activate(listenNow = (!voiceHome || fromTile) && foreground &&
                    hasMicrophone(this) && !isDeviceLocked(this) && savedInstanceState == null)
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("camera_file", photoOutput?.absolutePath)
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        stopService(Intent(this, WakeTrialService::class.java))
        if (resumeImageVoice) resumeVoiceForImage()
    }

    private fun resumeVoiceForImage() {
        resumeImageVoice = false
        if (!hasMicrophone(this) || isDeviceLocked(this) || isFinishing || isDestroyed) return
        if (foreground) panel.activate()
        else resumeImageVoice = true
    }

    override fun onPause() {
        foreground = false
        resumeImageVoice = false
        panel.pauseForMedia()
        super.onPause()
    }

    override fun onStop() {
        panel.deactivate()
        super.onStop()
    }

    override fun onDestroy() {
        mediaGeneration++
        mediaWorker.shutdown()
        if (!isChangingConfigurations) photoOutput?.delete()
        localImage?.delete()
        super.onDestroy()
    }

    private fun takePhoto() {
        mediaGeneration++
        resumeImageVoice = false
        runCatching { takeChatPhoto(VOICE_CAMERA) }.onSuccess { photoOutput = it }.onFailure {
            panel.screenStatus("L’appareil photo est indisponible.", false)
        }
    }

    private fun choosePhoto() {
        mediaGeneration++
        resumeImageVoice = false
        runCatching { startActivityForResult(imagePicker(), VOICE_IMAGE) }.onFailure {
            panel.screenStatus("Le sélecteur d’images est indisponible.", false)
        }
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (request != VOICE_IMAGE && request != VOICE_CAMERA) return
        panel.activate(listenNow = false)
        val original = if (request == VOICE_CAMERA) photoOutput.also { photoOutput = null } else null
        if (result != RESULT_OK) {
            original?.delete()
            panel.screenStatus("Sélection annulée. Touche Micro pour reprendre.", false)
            return
        }
        val uri = if (original != null) androidx.core.content.FileProvider.getUriForFile(this, "$packageName.camera", original)
            else data?.data ?: return
        val id = ++mediaGeneration
        mediaWorker.execute {
            val prepared = runCatching { prepareVisionImage(applicationContext, uri) }.getOrNull()
            original?.delete()
            runOnUiThread {
                if (isDestroyed || id != mediaGeneration) prepared?.delete()
                else if (prepared == null) panel.screenStatus("Cette image ne peut pas être lue.", false)
                else {
                    localImage?.delete()
                    localImage = prepared
                    panel.attachImage(prepared)
                    // Only resume automatically when returning directly from the picker.
                    if (foreground) resumeVoiceForImage()
                }
            }
        }
    }

    private fun askForMicrophone() {
        if (hasMicrophone(this)) panel.activate()
        else configureRuntimeAccess(AppAccess.MICROPHONE)
    }

    override fun onRequestPermissionsResult(request: Int, permission: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(request, permission, results)
        if (request == AppAccess.MICROPHONE.request) panel.activate(listenNow = hasMicrophone(this))
    }

    companion object {
        private const val VOICE_CAMERA = 51
        private const val VOICE_IMAGE = 52
    }
}

internal fun hasMicrophone(context: Context) =
    context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

internal fun isDeviceLocked(context: Context) =
    context.getSystemService(KeyguardManager::class.java).isDeviceLocked

internal val voiceLocales = linkedMapOf("fr-FR" to "Français", "en-US" to "English",
    "es-ES" to "Español", "pt-BR" to "Português", "ar-SA" to "العربية")

internal fun supportedVoiceTag(tag: String?): String? = voiceLocales.keys.firstOrNull {
    it.substringBefore('-') == tag?.substringBefore('-')?.lowercase(java.util.Locale.ROOT)
}

internal fun recognitionIntent(tag: String = "fr-FR", automatic: Boolean = false) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)
    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
    .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
    .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
    .apply {
        if (automatic && Build.VERSION.SDK_INT >= 34) {
            putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
            putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_BALANCED)
            putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES, ArrayList(voiceLocales.keys))
        }
    }

internal fun privateVoiceRecognizer(context: Context): SpeechRecognizer? =
    if (Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
        SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
    } else null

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
