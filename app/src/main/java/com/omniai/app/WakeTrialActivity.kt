package com.omniai.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.ScrollView
import androidx.core.content.ContextCompat
import androidx.core.app.NotificationManagerCompat
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** User-visible model installation and one-shot opt-in activation. */
class WakeTrialActivity : Activity() {
    private val worker = Executors.newSingleThreadExecutor()
    private val canceled = AtomicBoolean(false)
    private var installing = false
    private lateinit var status: TextView
    private lateinit var install: Button
    private lateinit var start: Button
    private lateinit var trialStatus: TextView
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val observer = object : Runnable {
        override fun run() {
            val state = WakeTrialService.currentStatus
            trialStatus.text = state.label
            start.isEnabled = !installing && WakeModel.ready(this@WakeTrialActivity) &&
                state != WakeTrialStatus.STARTING && state != WakeTrialStatus.LISTENING
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
            setBackgroundColor(Palette.background)
        }
        fun label(value: String, size: Float = 16f) = TextView(this).apply {
            text = value
            textSize = size
            setTextColor(Palette.text)
        }.also { column.addView(it, -1, -2) }
        fun button(value: String, action: () -> Unit) = Button(this).apply {
            text = value
            isAllCaps = false
            setOnClickListener { action() }
        }.also { column.addView(it, -1, -2) }
        label("OMNIAI · réveil vocal expérimental", 24f)
        label("Détection locale pendant 5 minutes au maximum, dans les autres applications, téléphone déverrouillé. Le micro reste signalé par Android et une notification avec Arrêter. Aucun enregistrement ni envoi audio. Après le premier mot reconnu, l’écoute s’arrête. La détection du nom peut échouer.")
        label("Le modèle français Vosk est gratuit (Apache 2.0). Téléchargement d’environ 42 Mo, espace libre supplémentaire requis.")
        status = label("")
        trialStatus = label(WakeTrialService.currentStatus.label)
        install = button("Installer le modèle vocal") { installModel() }
        start = button("Activer l’écoute · 5 min") { consent() }
        button("Arrêter l’écoute") {
            stopService(Intent(this, WakeTrialService::class.java))
            status.text = "Demande d’arrêt envoyée."
        }
        // A manual path remains available even if Vosk misrecognizes the name.
        // Stop the trial before asking the voice panel to acquire the microphone.
        button("Ouvrir l’assistant vocal manuellement") {
            if (isDeviceLocked(this)) {
                status.text = "Déverrouille le téléphone pour ouvrir l’assistant."
                return@button
            }
            stopService(Intent(this, WakeTrialService::class.java))
            startActivity(Intent(this, VoiceToolActivity::class.java).putExtra("voice_home", true))
        }
        button("Retour") { finish() }
        setContentView(ScrollView(this).apply { addView(column) })
        refresh()
    }

    override fun onResume() {
        super.onResume()
        if (::start.isInitialized && !installing) refresh()
        handler.removeCallbacks(observer)
        handler.post(observer)
    }

    override fun onPause() {
        handler.removeCallbacks(observer)
        super.onPause()
    }

    private fun refresh() {
        val ready = WakeModel.ready(this)
        status.text = if (ready) "Modèle installé. Tu choisis quand activer l’écoute." else "Modèle non installé."
        install.isEnabled = !ready && !installing
        val state = WakeTrialService.currentStatus
        start.isEnabled = ready && !installing && state != WakeTrialStatus.STARTING && state != WakeTrialStatus.LISTENING
    }

    private fun installModel() {
        if (installing || WakeModel.ready(this)) return
        installing = true
        install.isEnabled = false
        start.isEnabled = false
        status.text = "Téléchargement et contrôle d’intégrité…"
        worker.execute {
            val result = runCatching { WakeModel.install(applicationContext) { canceled.get() } }
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                installing = false
                refresh()
                if (result.isFailure) status.text = "Installation non vérifiée ou interrompue. Vérifie le réseau et l’espace libre."
            }
        }
    }

    private fun consent() {
        if (!WakeModel.ready(this) || isDeviceLocked(this)) return
        if (!hasMicrophone(this)) {
            configureRuntimeAccess(AppAccess.MICROPHONE)
            status.text = "Autorise le micro, puis active l’écoute."
            return
        }
        if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) {
            configureRuntimeAccess(AppAccess.REMINDERS)
            status.text = "Les notifications sont nécessaires pour afficher et arrêter l’écoute."
            return
        }
        AlertDialog.Builder(this).setTitle("Activer le microphone local ?")
            .setMessage("Le microphone reste actif pendant cinq minutes au maximum, même si tu ouvres une autre application. Dis « OMNIAI » ou « Hey OMNIAI », puis attends la détection. Évite d’activer l’écoute en présence de personnes qui ne sont pas d’accord. Tu peux arrêter à tout moment dans la notification. L’écran verrouillé arrête l’écoute.")
            .setNegativeButton("Annuler", null)
            .setPositiveButton("Activer") { _, _ ->
                if (isDeviceLocked(this) || !hasMicrophone(this)) return@setPositiveButton
                val result = runCatching {
                    ContextCompat.startForegroundService(this, Intent(this, WakeTrialService::class.java)
                        .setAction(WakeTrialService.START))
                }
                status.text = if (result.isSuccess) "Demande d’activation envoyée. Vérifie la notification du micro." else "Android a refusé l’activation."
            }.show()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        canceled.set(true)
        worker.shutdown()
        super.onDestroy()
    }
}
