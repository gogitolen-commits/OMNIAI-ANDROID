package com.omniai.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer

internal enum class WakeTrialStatus(val label: String) {
    STARTING("Chargement du modèle vocal…"),
    LISTENING("Micro actif · dis OMNIAI, puis attends."),
    DETECTED("Mot d’activation détecté · écoute arrêtée."),
    EXPIRED("Durée maximale atteinte · écoute arrêtée."),
    STOPPED("Écoute arrêtée."),
    UNAVAILABLE("Écoute indisponible · vérifie le micro, les notifications et le modèle.")
}

/**
 * Experimental one-shot wake session. Explicit foreground start, five-minute limit,
 * visible notification with stop, unlocked interactive device only. No saved or sent audio.
 */
class WakeTrialService : Service() {
    private val running = AtomicBoolean(false)
    private var worker: Thread? = null
    private val main = Handler(Looper.getMainLooper())
    private val deadlineStop = Runnable { stopTrial(WakeTrialStatus.EXPIRED) }
    private var screenReceiverRegistered = false
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) stopTrial(WakeTrialStatus.STOPPED)
        }
    }

    override fun onCreate() {
        super.onCreate()
        ContextCompat.registerReceiver(this, screenReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        screenReceiverRegistered = true
    }

    private fun stopTrial(status: WakeTrialStatus) {
        running.set(false)
        currentStatus = status
        runCatching { recorder?.stop() }
        stopSelf()
    }
    @Volatile private var recorder: AudioRecord? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            stopTrial(WakeTrialStatus.STOPPED)
            return START_NOT_STICKY
        }
        if (intent?.action != START || !allowed() || !WakeModel.ready(this)) {
            stopTrial(WakeTrialStatus.UNAVAILABLE)
            return START_NOT_STICKY
        }
        if (!running.compareAndSet(false, true)) return START_NOT_STICKY
        currentStatus = WakeTrialStatus.STARTING
        createChannel()
        if (!allowed()) {
            stopTrial(WakeTrialStatus.UNAVAILABLE)
            return START_NOT_STICKY
        }
        try {
            ServiceCompat.startForeground(this, LISTEN_ID, listeningNotification(),
                if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
        } catch (_: RuntimeException) {
            stopTrial(WakeTrialStatus.UNAVAILABLE)
            return START_NOT_STICKY
        }
        main.postDelayed(deadlineStop, 5 * 60_000L)
        worker = Thread({ listenOnce() }, "omniai-local-wake").apply { start() }
        return START_NOT_STICKY
    }

    private fun allowed(): Boolean =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED &&
        NotificationManagerCompat.from(this).areNotificationsEnabled() &&
        (Build.VERSION.SDK_INT < 26 || getSystemService(NotificationManager::class.java)
            .getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE) &&
        getSystemService(PowerManager::class.java).isInteractive && !isDeviceLocked(this)

    @android.annotation.SuppressLint("MissingPermission")
    private fun listenOnce() {
        var detected = false
        var failed = false
        try {
            val deadline = SystemClock.elapsedRealtime() + 5 * 60_000L
            Model(WakeModel.directory(this).absolutePath).use { model ->
                Recognizer(model, 16000f).use { recognizer ->
                    check(running.get() && allowed())
                    val size = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT)
                    check(size > 0)
                    val audio = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(size, 6400))
                    recorder = audio
                    try {
                        check(audio.state == AudioRecord.STATE_INITIALIZED)
                        check(running.get() && allowed())
                        audio.startRecording()
                        check(audio.recordingState == AudioRecord.RECORDSTATE_RECORDING)
                        check(running.get() && allowed())
                        currentStatus = WakeTrialStatus.LISTENING
                        val buffer = ShortArray(1600)
                        try {
                            while (running.get() && allowed() && SystemClock.elapsedRealtime() < deadline) {
                                val count = audio.read(buffer, 0, buffer.size)
                                if (count < 0) error("Microphone unavailable")
                                if (count > 0 && recognizer.acceptWaveForm(buffer, count)) {
                                    val text = JSONObject(recognizer.result).optString("text")
                                    if (isWakeTrialPhrase(text)) {
                                        detected = true
                                        break
                                    }
                                }
                            }
                        } finally { buffer.fill(0) }
                    } finally {
                        recorder = null
                        runCatching { audio.stop() }
                        audio.release()
                    }
                }
            }
        } catch (_: Exception) {
            failed = running.get()
        } catch (_: LinkageError) {
            failed = running.get()
        } finally {
            val active = running.getAndSet(false)
            if (active && detected && allowed()) {
                currentStatus = WakeTrialStatus.DETECTED
                // The microphone has been released before requesting the assistant session.
                notifyResult(true)
                sendBroadcast(Intent(DETECTED).setPackage(packageName))
            } else if (active && failed && allowed()) {
                currentStatus = WakeTrialStatus.UNAVAILABLE
                notifyResult(false)
            } else if (active) currentStatus = WakeTrialStatus.STOPPED
            main.removeCallbacks(deadlineStop)
            stopSelf()
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "Activation vocale locale", NotificationManager.IMPORTANCE_DEFAULT))
        }
    }

    private fun openPanel(): PendingIntent = PendingIntent.getActivity(this, 53,
        Intent(this, VoiceToolActivity::class.java).putExtra("voice_home", true).putExtra("voice_tile", true),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun listeningNotification(): Notification {
        val stop = PendingIntent.getService(this, 54, Intent(this, WakeTrialService::class.java).setAction(STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_omniai)
            .setContentTitle("OMNIAI · micro local actif")
            .setContentText("Dis OMNIAI. Arrêt après 5 minutes ou au verrouillage.")
            .setOngoing(true).setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(openPanel()).addAction(0, "Arrêter", stop).build()
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun notifyResult(detected: Boolean) {
        if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) return
        val notification = NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_omniai)
            .setContentTitle(if (detected) "OMNIAI détecté" else "OMNIAI · écoute interrompue")
            .setContentText(if (detected) "Ouvrir le vocal si Android ne l’a pas affiché." else "Ouvre OMNIAI pour vérifier le moteur local.")
            .setContentIntent(openPanel()).setAutoCancel(true).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).build()
        runCatching { NotificationManagerCompat.from(this).notify(RESULT_ID, notification) }
    }

    override fun onDestroy() {
        running.set(false)
        if (currentStatus == WakeTrialStatus.STARTING || currentStatus == WakeTrialStatus.LISTENING)
            currentStatus = WakeTrialStatus.STOPPED
        main.removeCallbacksAndMessages(null)
        runCatching { recorder?.stop() }
        if (screenReceiverRegistered) {
            unregisterReceiver(screenReceiver)
            screenReceiverRegistered = false
        }
        super.onDestroy()
    }

    companion object {
        @Volatile internal var currentStatus = WakeTrialStatus.STOPPED
            private set
        internal const val START = "com.omniai.app.WAKE_TRIAL_START"
        internal const val STOP = "com.omniai.app.WAKE_TRIAL_STOP"
        internal const val DETECTED = "com.omniai.app.WAKE_TRIAL_DETECTED"
        private const val CHANNEL = "wake_trial"
        private const val LISTEN_ID = 5301
        private const val RESULT_ID = 5302
    }
}
