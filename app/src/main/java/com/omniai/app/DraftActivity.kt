package com.omniai.app

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
import android.speech.RecognitionListener
import android.speech.SpeechRecognizer
import android.app.AlertDialog
import android.text.InputFilter
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.widget.addTextChangedListener
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

class DraftActivity : Activity() {
    private lateinit var phone: EditText
    private var text: EditText? = null
    private var channel = "sms"
    private var mic: SpeechRecognizer? = null
    private var rewrite: AssistantOperation? = null
    private lateinit var activityStatus: TextView
    private lateinit var recipientLabel: TextView
    private lateinit var openButton: Button
    private val edits = ArrayDeque<String>()
    private data class RetainedDraft(val number: String, val message: String?, val recipient: String, val edits: List<String>)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        val retained = lastNonConfigurationInstance as? RetainedDraft
        channel = intent.getStringExtra("channel")?.takeIf { it in setOf("sms", "whatsapp", "call") } ?: "sms"
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val root = ScrollView(this).apply { setBackgroundColor(Palette.background) }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(22), dp(22), dp(20))
        }
        root.addView(panel)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        val title = when (channel) {
            "whatsapp" -> "Brouillon WhatsApp"
            "call" -> "Préparer un appel"
            else -> "Brouillon SMS"
        }
        panel.addView(TextView(this).apply {
            this.text = title
            textSize = 28f
            setTextColor(Palette.text)
            setPadding(0, 0, 0, dp(14))
        })
        val spoken = intent.getStringExtra("recipient").orEmpty()
        val number = verifiedPhone(spoken)
        recipientLabel = TextView(this).apply {
                this.text = if (spoken.isNotBlank() && number == null) getString(R.string.voice_recipient_heard, spoken)
                    else "Choisis le destinataire du brouillon."
                textSize = 16f
                setTextColor(Palette.muted)
                setPadding(0, 0, 0, dp(8))
        }
        panel.addView(recipientLabel)
        phone = field("Numéro de téléphone", InputType.TYPE_CLASS_PHONE, 30).apply {
            setText(retained?.number ?: number)
        }
        phone.addTextChangedListener {
            recipientLabel.text = "Destinataire : vérifie le numéro saisi."
            refreshOpenLabel()
        }
        if (retained != null) recipientLabel.text = retained.recipient
        panel.addView(phone)
        addButton(panel, "Choisir dans les contacts") { pickPhone() }
        if (channel != "call") {
            text = field("Texte du message", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE, 2000)
                .apply { setText(retained?.message ?: intent.getStringExtra("draft").orEmpty()) }
                .also { panel.addView(it) }
            addButton(panel, "Corriger à la voix") { dictate() }
            addButton(panel, "Annuler la dernière correction") { undoEdit() }
            addButton(panel, "Reformuler sur cet appareil") { reformulate() }
        }
        retained?.edits?.let { edits.addAll(it.takeLast(5)) }
        openButton = addButton(panel, "Continuer", primary = true) { handoff() }
        refreshOpenLabel()
        activityStatus = TextView(this).apply {
            setTextColor(Palette.cyan)
            accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        panel.addView(activityStatus)
        addButton(panel, "Annuler") { finish() }
        setContentView(root)
    }

    private fun refreshOpenLabel() {
        if (!::openButton.isInitialized) return
        val blank = phone.text.toString().isBlank()
        openButton.text = when (channel) {
            "whatsapp" -> if (blank) "Choisir le destinataire dans WhatsApp" else "Ouvrir ce contact dans WhatsApp"
            "call" -> "Ouvrir le composeur"
            else -> if (blank) "Choisir le destinataire dans Messages" else "Ouvrir ce SMS dans Messages"
        }
    }

    private fun handoff() {
        val entered = phone.text.toString()
        val number = verifiedPhone(entered)
        if (entered.isNotBlank() && number == null) {
            phone.error = "Vérifie le numéro."
            return
        }
        if (channel == "call" && number == null) {
            phone.error = "Choisis un contact ou saisis le numéro à composer."
            return
        }
        val message = text?.text?.toString().orEmpty()
        try {
            when (channel) {
                "call" -> startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number.orEmpty(), null)))
                "sms" -> startActivity(Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number.orEmpty(), null))
                    .putExtra("sms_body", message))
                else -> {
                    val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, message)
                    val link = number?.let(::whatsappInternationalNumber)?.let {
                        Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/" + it.drop(1)).buildUpon()
                            .appendQueryParameter("text", message).build())
                    }
                    // A numbered target must never silently become a generic share.
                    if (number != null && link == null) {
                        phone.error = "Pour ouvrir ce contact directement, saisis le numéro international avec + et l’indicatif du pays."
                        return
                    }
                    val packages = listOf("com.whatsapp", "com.whatsapp.w4b")
                    val target = link ?: share
                    val whatsapp = packages.map { Intent(target).setPackage(it) }
                        .firstOrNull { it.resolveActivity(packageManager) != null }
                    if (whatsapp == null) {
                        notice("WhatsApp ne peut pas ouvrir ce brouillon. Vérifie l’application et le numéro.")
                        return
                    }
                    startActivity(whatsapp)
                }
            }
            finish()
        } catch (_: ActivityNotFoundException) {
            notice("Aucune application compatible n’a été trouvée.")
        } catch (_: SecurityException) {
            notice("Android a refusé l’ouverture de cette application.")
        }
    }

    private fun pickPhone() {
        try {
            startActivityForResult(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI), PICK)
        } catch (_: ActivityNotFoundException) {
            notice("Le sélecteur de contacts est indisponible. Tu peux saisir le numéro.")
        } catch (_: SecurityException) {
            notice("Android a refusé l’ouverture des contacts.")
        }
    }

    private fun dictate() {
        if (!hasMicrophone(this)) {
            configureRuntimeAccess(AppAccess.MICROPHONE)
            return
        }
        if (mic != null) {
            stopDictation()
            return
        }
        val current = runCatching { privateVoiceRecognizer(this) }.getOrNull()
        if (current == null) {
            notice("La dictée locale n’est pas disponible. Tu peux modifier le texte.")
            return
        }
        mic = current
        activityStatus.text = "● Micro local actif · dis « remplace … par … », « ajoute … » ou dicte le message complet"
        current.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onPartialResults(partialResults: Bundle?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
            override fun onError(error: Int) {
                if (mic === current) {
                    stopDictation()
                    notice("La dictée locale n’a pas abouti.")
                }
            }
            override fun onResults(results: Bundle?) {
                if (mic !== current) return
                val replacement = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                stopDictation()
                if (!replacement.isNullOrBlank()) when (val edit = editDictatedDraft(text?.text?.toString().orEmpty(), replacement)) {
                    is DraftEdit.Text -> applyEdit(edit.value)
                    DraftEdit.Undo -> undoEdit()
                    is DraftEdit.Clarify -> activityStatus.text = edit.reason
                }
            }
        })
        runCatching { current.startListening(recognitionIntent()) }.onFailure { stopDictation() }
    }

    private fun stopDictation() {
        val previous = mic
        mic = null
        previous?.cancel()
        previous?.destroy()
        activityStatus.text = ""
    }

    private fun applyEdit(value: String) {
        val original = text?.text?.toString().orEmpty()
        if (original == value) return
        edits.addLast(original)
        while (edits.size > 5) edits.removeFirst()
        text?.setText(value)
        activityStatus.text = "Brouillon corrigé. Vérifie le texte avant l’envoi."
    }

    private fun undoEdit() {
        if (edits.isNotEmpty()) text?.setText(edits.removeLast())
        else activityStatus.text = "Aucune correction à annuler."
    }

    private fun reformulate() {
        val original = text?.text?.toString()?.trim().orEmpty()
        if (original.isBlank() || rewrite != null) return
        val ai = (application as OmniaiApplication).localAi
        if (!ai.ready) {
            notice("Installe le modèle local depuis OMNIAI pour reformuler.")
            return
        }
        activityStatus.text = "Reformulation en cours…"
        rewrite = ai.generate(rewriteMessagePrompt(original), 112) {
            rewrite = null
            if (isFinishing || isDestroyed) return@generate
            activityStatus.text = ""
            it.onSuccess { proposal ->
                AlertDialog.Builder(this).setTitle("Reformulation proposée")
                    .setMessage(proposal.take(2000))
                    .setNegativeButton("Garder mon texte", null)
                    .setPositiveButton("Utiliser") { _, _ ->
                        if (text?.text?.toString() == original) applyEdit(proposal.take(2000))
                        else notice("Le brouillon a changé. Relance la reformulation pour conserver tes corrections.")
                    }
                    .show()
            }.onFailure { notice("La reformulation a échoué. Ton brouillon est disponible.") }
        }
    }

    // Retain only plain data in RAM across a configuration change, not a disk-backed draft.
    @Suppress("DEPRECATION")
    override fun onRetainNonConfigurationInstance(): Any = RetainedDraft(
        phone.text.toString(), text?.text?.toString(), recipientLabel.text.toString(), edits.toList()
    )

    override fun onStop() {
        stopDictation()
        rewrite?.cancel()
        rewrite = null
        super.onStop()
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (result != RESULT_OK) return
        if (request == PICK) {
            val uri = data?.data?.takeIf { it.scheme == "content" } ?: return
            val column = ContactsContract.CommonDataKinds.Phone.NUMBER
            val normalized = ContactsContract.CommonDataKinds.Phone.NORMALIZED_NUMBER
            val selected = try {
                contentResolver.query(uri, arrayOf(column, normalized, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) (it.getString(1)?.takeIf { number -> number.startsWith("+") } ?: it.getString(0)) to it.getString(2)
                    else null
                }
            } catch (_: RuntimeException) {
                null
            }
            if (selected != null) {
                phone.setText(selected.first)
                recipientLabel.text = "Contact choisi : ${selected.second.orEmpty()} · ${selected.first}"
            }
            else notice("Android n’a pas transmis le numéro sélectionné.")
        }
    }

    private fun field(label: String, type: Int, max: Int) = EditText(this).apply {
        hint = label
        inputType = type
        filters = arrayOf(InputFilter.LengthFilter(max))
        minHeight = dp(52)
        setTextColor(Palette.text)
        setHintTextColor(Palette.muted)
        background = rounded(Palette.surface, 16, Palette.outline)
        setPadding(dp(14), dp(10), dp(14), dp(10))
    }

    private fun addButton(panel: LinearLayout, label: String, primary: Boolean = false, click: () -> Unit): Button {
        val button = Button(this).apply {
            this.text = label
            isAllCaps = false
            setTextColor(if (primary) Palette.onCyan else Palette.text)
            backgroundTintList = null
            background = pressedSurface(if (primary) Palette.cyan else Palette.elevated, 15)
            minHeight = dp(48)
            setOnClickListener { click() }
        }
        panel.addView(button, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(9) })
        return button
    }

    private fun notice(value: String) = Toast.makeText(this, value, Toast.LENGTH_LONG).show()
    private fun dp(value: Int) = (resources.displayMetrics.density * value).toInt()

    companion object {
        private const val PICK = 30
    }
}

internal fun verifiedPhone(value: String): String? {
    val trimmed = value.trim()
    if (!Regex("^\\+?[0-9][0-9 ().-]*$").matches(trimmed)) return null
    val digits = trimmed.filter { it in '0'..'9' }
    if (digits.length !in 3..15) return null
    return if (trimmed.startsWith("+")) "+$digits" else digits
}

/** A direct WhatsApp target needs an explicit international prefix, never an inferred country. */
internal fun whatsappInternationalNumber(value: String): String? {
    val number = verifiedPhone(value) ?: return null
    val digits = when {
        number.startsWith("+") -> number.drop(1)
        number.startsWith("00") -> number.drop(2)
        else -> return null
    }
    return if (digits.length in 7..15 && digits.first() != '0') "+$digits" else null
}
