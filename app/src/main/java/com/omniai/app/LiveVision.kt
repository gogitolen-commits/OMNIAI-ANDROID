package com.omniai.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.view.WindowManager
import android.widget.Toast
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

// Only the latest privacy-filtered frame and text are retained in RAM during a visible session.
internal object LiveScreenState {
    @Volatile var running = false
        private set
    private data class Frame(val text: String, val at: Long, val image: Bitmap?, val id: Long)
    private var sequence = 0L
    private val turns = mutableListOf<Pair<String, String>>()
    @Volatile private var frame: Frame? = null
    private var analysis: AssistantOperation? = null
    @Synchronized fun start() { stop(); running = true }
    @Synchronized fun clear() { analysis?.cancel(); analysis = null; frame?.image?.recycle(); frame = null; turns.clear() }
    @Synchronized fun stop() { running = false; analysis?.cancel(); analysis = null; clear() }
    @Synchronized fun trackAnalysis(request: AssistantOperation) {
        analysis?.cancel()
        analysis = request
        if (!running) { request.cancel(); analysis = null }
    }
    @Synchronized fun update(text: String, at: Long = SystemClock.elapsedRealtime(), image: Bitmap? = null,
                             identical: Boolean = false) {
        val old = frame
        val reuse = identical && old != null && freshLiveFrame(old.at, at) && old.text == text.take(1800)
        if (!running || text.isBlank() || ScreenPrivacy.blocksText(text)) {
            clear()
            image?.recycle()
            return
        }
        old?.image?.recycle()
        if (!reuse) turns.clear()
        frame = Frame(text.take(1800), at, image, if (reuse) old!!.id else ++sequence)
    }
    @Synchronized fun frameId(now: Long = SystemClock.elapsedRealtime()): Long? =
        frame?.takeIf { running && freshLiveFrame(it.at, now) }?.id
    @Synchronized fun context(id: Long, now: Long = SystemClock.elapsedRealtime()): String =
        if (frameId(now) == id) visualHistory(turns) else ""
    @Synchronized fun remember(id: Long, question: String, answer: String, now: Long = SystemClock.elapsedRealtime()) {
        if (frameId(now) != id || ScreenPrivacy.blocksText(question) || ScreenPrivacy.blocksText(answer)) return
        turns.add(question.take(180) to answer.take(220))
        while (turns.size > 3) turns.removeAt(0)
    }
    internal data class Snapshot(val id: Long, val bitmap: Bitmap, val text: String)
    @Synchronized fun snapshot(expectedId: Long, now: Long = SystemClock.elapsedRealtime()): Snapshot? {
        val current = frame?.takeIf { running && freshLiveFrame(it.at, now) && it.id == expectedId } ?: return null
        val bitmap = current.image?.copy(Bitmap.Config.ARGB_8888, false) ?: return null
        return Snapshot(current.id, bitmap, current.text)
    }
    @Synchronized fun image(now: Long = SystemClock.elapsedRealtime()): Bitmap? =
        frame?.takeIf { running && freshLiveFrame(it.at, now) }?.image?.copy(Bitmap.Config.ARGB_8888, false)
    fun current(now: Long = SystemClock.elapsedRealtime()): String? {
        val value = frame ?: return null
        return value.text.takeIf { running && freshLiveFrame(value.at, now) }
    }
}

class LiveVisionConsentActivity : Activity() {
    private var durationMinutes = 2
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (savedInstanceState != null) { finish(); return }
        if (LiveScreenState.running) {
            stopService(Intent(this, LiveVisionService::class.java))
            finish()
            return
        }
        if (Build.VERSION.SDK_INT < 29) {
            Toast.makeText(this, "Vision Live nécessite Android 10 ou supérieur.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        val hero = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER
            setBackgroundColor(Palette.background)
            val unit = resources.displayMetrics.density
            addView(OmniaiMark(this@LiveVisionConsentActivity), -1, (96*unit).toInt())
            addView(android.widget.TextView(this@LiveVisionConsentActivity).apply {
                text = "Vision Live"
                textSize = 22f
                setTextColor(Palette.text)
                setPadding(0,0,0,(12*unit).toInt())
            })
        }
        AlertDialog.Builder(this).setCustomTitle(hero)
            .setMessage("Choisis une application à partager si Android le propose. Sinon, tout l’écran peut être visible. Évite les écrans privés, mots de passe et paiements. OMNIAI garde uniquement la dernière image acceptée et son texte en mémoire pendant la session. Sur ta demande, une image temporaire sert à l’analyse locale puis est supprimée ; aucune capture n’est synchronisée. Tu peux arrêter le partage dans la notification.")
            .setNegativeButton("Annuler") { _, _ -> finish() }
            .setPositiveButton("Continuer") { _, _ ->
                AlertDialog.Builder(this).setTitle("Durée de Vision Live")
                    .setItems(arrayOf("2 minutes", "5 minutes", "10 minutes")) { _, selected ->
                        durationMinutes = listOf(2, 5, 10)[selected]
                        requestNotificationAccess()
                    }.setNegativeButton("Annuler") { _, _ -> finish() }
                    .setOnCancelListener { finish() }.show()
            }.setOnCancelListener { finish() }.show()
    }

    private fun requestNotificationAccess() {
                if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 71)
                else requestProjection()
    }

    private fun requestProjection() {
        if (Build.VERSION.SDK_INT < 29 || !getSystemService(NotificationManager::class.java).areNotificationsEnabled()) {
            Toast.makeText(this, "Autorise les notifications OMNIAI pour pouvoir arrêter Vision Live.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        val manager = getSystemService(MediaProjectionManager::class.java)
        runCatching { startActivityForResult(manager.createScreenCaptureIntent(), 72) }
            .onFailure { Toast.makeText(this, "Le partage d’écran est indisponible.", Toast.LENGTH_LONG).show(); finish() }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 71 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) requestProjection()
        else finish()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (Build.VERSION.SDK_INT >= 29 && requestCode == 72 && resultCode == RESULT_OK && data != null && !isDeviceLocked(this)) {
            runCatching {
                startForegroundService(Intent(this, LiveVisionService::class.java)
                    .putExtra("consent", data).putExtra("result", resultCode).putExtra("duration_minutes", durationMinutes))
            }.onFailure {
                Toast.makeText(this, "Android a refusé le partage d’écran.", Toast.LENGTH_LONG).show()
            }
        }
        finish()
    }
}

class LiveVisionService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var startedAt = 0L
    private var durationMinutes = 2
    private val power by lazy { getSystemService(android.os.PowerManager::class.java) }
    private var lastRead = 0L
    private var busy = false
    private var stopping = false
    private var visible = true
    private var epoch = 0
    private var cachedBitmap: Bitmap? = null
    private var cachedText: String? = null

    private fun clearOcrCache() {
        cachedBitmap?.recycle()
        cachedBitmap = null
        cachedText = null
    }

    private fun publishFrame(bitmap: Bitmap, text: String, at: Long, identical: Boolean = false) {
        val preview = if (text.isNotBlank() && !ScreenPrivacy.blocksText(text)) runCatching {
            val (w, h) = visionDimensions(bitmap.width, bitmap.height)
            val resized = Bitmap.createScaledBitmap(bitmap, w, h, true)
            if (resized === bitmap) bitmap.copy(Bitmap.Config.ARGB_8888, false) else resized
        }.getOrNull() else null
        LiveScreenState.update(text, at, preview, identical)
    }
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private var recognizerUsed = false
    private var recognizerClosed = false
    private val watchdog = object : Runnable {
        override fun run() {
            if (stopping) return
            if (Build.VERSION.SDK_INT < 29 || isDeviceLocked(this@LiveVisionService) ||
                !getSystemService(NotificationManager::class.java).areNotificationsEnabled() ||
                getSystemService(NotificationManager::class.java).getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE ||
                SystemClock.elapsedRealtime() - startedAt >= durationMinutes * 60_000L) {
                finishCapture()
            } else main.postDelayed(this, 500)
        }
    }
    private val callback = object : MediaProjection.Callback() {
        override fun onStop() { finishCapture() }
        override fun onCapturedContentResize(width: Int, height: Int) {
            if (!stopping && width > 0 && height > 0) {
                epoch++
                clearOcrCache()
                LiveScreenState.clear()
                runCatching { resize(width, height) }.onFailure { finishCapture() }
            }
        }
        override fun onCapturedContentVisibilityChanged(isVisible: Boolean) {
            visible = isVisible
            if (!isVisible) {
                epoch++
                clearOcrCache()
                LiveScreenState.clear()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) { finishCapture(); return START_NOT_STICKY }
        if (projection != null || stopping) return START_NOT_STICKY
        if (Build.VERSION.SDK_INT < 29 || isDeviceLocked(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        @Suppress("DEPRECATION")
        val consent = intent?.getParcelableExtra<Intent>("consent")
        if (consent == null || intent?.getIntExtra("result", Activity.RESULT_CANCELED) != Activity.RESULT_OK) {
            stopSelf()
            return START_NOT_STICKY
        }
        durationMinutes = liveDuration(intent?.getIntExtra("duration_minutes", 2) ?: 2)
        runCatching {
            startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            val manager = getSystemService(MediaProjectionManager::class.java)
            val session = manager.getMediaProjection(Activity.RESULT_OK, consent)
                ?: error("Consentement invalide")
            projection = session
            session.registerCallback(callback, main)
            val metrics = resources.displayMetrics
            val size = if (Build.VERSION.SDK_INT >= 30) {
                getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds.let { it.width() to it.height() }
            } else {
                @Suppress("DEPRECATION")
                android.util.DisplayMetrics().also { getSystemService(WindowManager::class.java).defaultDisplay.getRealMetrics(it) }
                    .let { it.widthPixels to it.heightPixels }
            }
            val (w, h) = liveFrameSize(size.first, size.second)
            val capture = newReader(w, h)
            reader = capture
            display = session.createVirtualDisplay("OMNIAI Vision Live", w, h, metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, capture.surface, null, main)
                ?: error("Capture indisponible")
            startedAt = SystemClock.elapsedRealtime()
            LiveScreenState.start()
            main.post(watchdog)
        }.onFailure { finishCapture() }
        return START_NOT_STICKY
    }

    @androidx.annotation.RequiresApi(26)
    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Vision Live · partage d’écran", NotificationManager.IMPORTANCE_LOW))
        check(manager.getNotificationChannel(CHANNEL).importance != NotificationManager.IMPORTANCE_NONE) { "Notification désactivée" }
        val stop = PendingIntent.getService(this, 1, Intent(this, LiveVisionService::class.java).setAction(STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(this, 2, Intent(this, VoiceToolActivity::class.java).putExtra("voice_home", true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_omniai)
            .setContentTitle("OMNIAI · Vision Live active")
            .setContentText("Lecture locale · arrêt automatique après $durationMinutes min")
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "Arrêter le partage", stop).build()).build()
    }

    private fun newReader(w: Int, h: Int): ImageReader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2).apply {
        setOnImageAvailableListener({ source -> consume(source) }, main)
    }

    private fun resize(width: Int, height: Int) {
        val virtual = display ?: return
        val (w, h) = liveFrameSize(width, height)
        if (reader?.width == w && reader?.height == h) return
        epoch++
        val old = reader
        val next = newReader(w, h)
        reader = next
        try {
            virtual.surface = null
            virtual.resize(w, h, resources.displayMetrics.densityDpi)
            virtual.surface = next.surface
        } finally { old?.close() }
    }

    private fun consume(source: ImageReader) {
        val frame = runCatching { source.acquireLatestImage() }.getOrNull() ?: return
        val now = SystemClock.elapsedRealtime()
        val bitmap = frame.use { image ->
            if (source !== reader || stopping || !visible || busy || now - lastRead < liveReadInterval(power.isPowerSaveMode, if (Build.VERSION.SDK_INT >= 29) power.currentThermalStatus else 0) || isDeviceLocked(this)) return
            lastRead = now
            runCatching {
                val plane = image.planes.first()
                val stride = plane.pixelStride
                require(stride == 4)
                val padded = plane.rowStride / stride
                require(padded >= image.width && padded <= 4096)
                // Copy only the valid pixels from each row. Some devices omit padding
                // after the last row of the ImageReader buffer.
                val rowBytes = image.width * stride
                val packed = java.nio.ByteBuffer.allocate(rowBytes * image.height)
                val sourceBuffer = plane.buffer.duplicate()
                val limit = sourceBuffer.limit()
                val base = sourceBuffer.position()
                for (row in 0 until image.height) {
                    val offset = base + row * plane.rowStride
                    require(offset + rowBytes <= limit)
                    sourceBuffer.limit(limit)
                    sourceBuffer.position(offset)
                    sourceBuffer.limit(offset + rowBytes)
                    packed.put(sourceBuffer)
                }
                packed.flip()
                Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888).apply {
                    copyPixelsFromBuffer(packed)
                }
            }.getOrNull()
        } ?: run { clearOcrCache(); LiveScreenState.clear(); return }
        val previous = cachedBitmap
        val previousText = cachedText
        if (previous != null && previousText != null &&
            runCatching { previous.sameAs(bitmap) }.getOrDefault(false)) {
            try { publishFrame(bitmap, previousText, now, identical = true) } finally { bitmap.recycle() }
            return
        }
        clearOcrCache()
        val version = epoch
        busy = true
        recognizerUsed = true
        val task = runCatching { recognizer.process(InputImage.fromBitmap(bitmap, 0)) }.getOrElse {
            bitmap.recycle(); busy = false; LiveScreenState.clear(); return
        }
        task.addOnCompleteListener {
            busy = false
            if (!stopping && visible && version == epoch && !isDeviceLocked(this)) {
                if (it.isSuccessful) {
                    val text = it.result.text
                    publishFrame(bitmap, text, now)
                    // Keep one exact, privacy-filtered bitmap only in this consented session.
                    if (text.isNotBlank() && !ScreenPrivacy.blocksText(text)) {
                        cachedBitmap = runCatching { bitmap.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
                        cachedText = if (cachedBitmap != null) text else null
                    }
                }
                else LiveScreenState.clear()
            }
            bitmap.recycle()
            if (stopping) closeRecognizer()
        }
    }

    private fun closeRecognizer() {
        if (recognizerUsed && !recognizerClosed && !busy) {
            recognizerClosed = true
            recognizer.close()
        }
    }

    private fun finishCapture() {
        if (stopping) return
        stopping = true
        LiveScreenState.stop()
        clearOcrCache()
        epoch++
        main.removeCallbacksAndMessages(null)
        display?.release(); display = null
        reader?.close(); reader = null
        projection?.let { p -> runCatching { p.unregisterCallback(callback); p.stop() } }
        projection = null
        closeRecognizer()
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE)
        else @Suppress("DEPRECATION") stopForeground(true)
        stopSelf()
    }

    override fun onDestroy() { finishCapture(); super.onDestroy() }

    companion object {
        private const val STOP = "com.omniai.app.STOP_VISION_LIVE"
        private const val CHANNEL = "omniai_vision_live"
        private const val NOTIFICATION_ID = 23411
    }
}

internal fun liveFrameSize(width: Int, height: Int): Pair<Int, Int> {
    require(width > 0 && height > 0)
    val scale = minOf(1.0, 1440.0 / maxOf(width, height))
    return (width * scale).toInt().coerceAtLeast(1) to (height * scale).toInt().coerceAtLeast(1)
}

internal fun liveDuration(minutes: Int): Int = if (minutes in listOf(2, 5, 10)) minutes else 2

internal fun liveReadInterval(powerSave: Boolean, thermal: Int): Long =
    if (powerSave || thermal >= 3) 3_000L else 1_000L

internal fun freshLiveFrame(at: Long, now: Long): Boolean = now - at in 0L..5_000L
