package com.omniai.app

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
import android.speech.RecognizerIntent
import android.text.InputFilter
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

class DraftActivity : Activity() {
    private lateinit var phone: EditText
    private var text: EditText? = null
    private var channel = "sms"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
        if (spoken.isNotBlank() && number == null) {
            panel.addView(TextView(this).apply {
                this.text = getString(R.string.voice_recipient_heard, spoken)
                textSize = 16f
                setTextColor(Palette.muted)
                setPadding(0, 0, 0, dp(8))
            })
        }
        phone = field("Numéro de téléphone", InputType.TYPE_CLASS_PHONE, 30).apply {
            setText(number)
        }
        panel.addView(phone)
        addButton(panel, "Choisir dans les contacts") { pickPhone() }
        if (channel != "call") {
            text = field("Texte du message", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE, 2000)
                .apply { setText(intent.getStringExtra("draft").orEmpty()) }
                .also { panel.addView(it) }
            addButton(panel, "Dicter le texte") { dictate() }
        }
        addButton(panel, when (channel) {
            "whatsapp" -> "Ouvrir dans WhatsApp"
            "call" -> "Ouvrir le composeur"
            else -> "Ouvrir dans Messages"
        }, primary = true) { handoff() }
        addButton(panel, "Annuler") { finish() }
        setContentView(root)
    }

    private fun handoff() {
        val entered = phone.text.toString()
        val number = verifiedPhone(entered)
        if (entered.isNotBlank() && number == null) {
            phone.error = "Vérifie le numéro."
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
                    val link = number?.takeIf { it.startsWith("+") }?.let {
                        Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/" + it.drop(1)).buildUpon()
                            .appendQueryParameter("text", message).build())
                    }
                    val packages = listOf("com.whatsapp", "com.whatsapp.w4b")
                    val whatsapp = listOfNotNull(link, share).flatMap { target ->
                        packages.map { Intent(target).setPackage(it) }
                    }.firstOrNull { it.resolveActivity(packageManager) != null } ?: throw ActivityNotFoundException()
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
        val recognizer = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fr-FR")
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        try {
            startActivityForResult(recognizer, DICTATION)
        } catch (_: ActivityNotFoundException) {
            notice("La dictée Android est indisponible.")
        } catch (_: SecurityException) {
            notice("Android a refusé l’ouverture de la dictée.")
        }
    }

    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (result != RESULT_OK) return
        if (request == DICTATION) {
            val dictated = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull() ?: return
            text?.append(if (text?.length() == 0) dictated else " $dictated")
        }
        if (request == PICK) {
            val uri = data?.data?.takeIf { it.scheme == "content" } ?: return
            val column = ContactsContract.CommonDataKinds.Phone.NUMBER
            val selected = try {
                contentResolver.query(uri, arrayOf(column), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                }
            } catch (_: RuntimeException) {
                null
            }
            if (selected != null) phone.setText(selected)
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

    private fun addButton(panel: LinearLayout, label: String, primary: Boolean = false, click: () -> Unit) {
        panel.addView(Button(this).apply {
            this.text = label
            isAllCaps = false
            setTextColor(if (primary) Palette.onCyan else Palette.text)
            backgroundTintList = null
            background = pressedSurface(if (primary) Palette.cyan else Palette.elevated, 15)
            minHeight = dp(48)
            setOnClickListener { click() }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(9) })
    }

    private fun notice(value: String) = Toast.makeText(this, value, Toast.LENGTH_LONG).show()
    private fun dp(value: Int) = (resources.displayMetrics.density * value).toInt()

    companion object {
        private const val PICK = 30
        private const val DICTATION = 31
    }
}

internal fun verifiedPhone(value: String): String? {
    val trimmed = value.trim()
    if (!Regex("^\\+?[0-9][0-9 ().-]*$").matches(trimmed)) return null
    val digits = trimmed.filter { it in '0'..'9' }
    if (digits.length !in 3..15) return null
    return if (trimmed.startsWith("+")) "+$digits" else digits
}
