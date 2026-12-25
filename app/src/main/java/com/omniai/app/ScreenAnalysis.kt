package com.omniai.app

import android.app.assist.AssistContent
import android.app.assist.AssistStructure
import android.content.Context
import android.os.Build
import android.text.InputType
import android.view.View
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import java.util.ArrayDeque

internal fun isScreenContextEnabled(context: Context) =
    context.getSharedPreferences("screen_tools", Context.MODE_PRIVATE).getBoolean("assist_context", false)

internal fun setScreenContextEnabled(context: Context, enabled: Boolean) {
    context.getSharedPreferences("screen_tools", Context.MODE_PRIVATE).edit().putBoolean("assist_context", enabled).apply()
}

internal data class VisibleItem(val text: String, val area: String = "", val clickable: Boolean = false)
internal data class ScreenReport(val source: String, val items: List<VisibleItem>) {
    fun excerpt() = items.take(16).joinToString("\n") {
        it.text + if (it.area.isNotBlank()) " [${it.area}${if (it.clickable) ", sélectionnable" else ""}]" else ""
    }.take(1_800)

    fun statedSetting(question: String): String? {
        val inquiry = VoiceCommands.normalize(question)
        if (!Regex("^quel(?:le)?s? ").containsMatchIn(inquiry)) return null
        val state = Regex("\\b(desactive|active)(?:e|es|s)?\\b").find(inquiry)?.groupValues?.get(1) ?: return null
        val pattern = Regex("\\b" + state + "(?:e|es|s)?\\b")
        return items.map { it.text }.filter { pattern.containsMatchIn(VoiceCommands.normalize(it)) }
            .takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    fun answer(question: String): String {
        val input = VoiceCommands.normalize(question)
        if (input.contains("erreur")) {
            val error = items.firstOrNull {
                Regex("\\b(erreur|echec|impossible|error|refuse|indisponible)\\b")
                    .containsMatchIn(VoiceCommands.normalize(it.text))
            }
            if (error != null) return "$source affiche « ${error.text} ». Vérifie les indications de l’application avant de réessayer."
        }
        if (input.startsWith("ou ") || input.startsWith("comment ")) {
            val ignored = setOf("est", "trouve", "trouver", "bouton", "comment", "ouvre", "ecran", "aller", "dans", "avec")
            val requested = input.split(" ").filter { it.length > 2 && it !in ignored }
            val match = items.map { item ->
                val text = VoiceCommands.normalize(item.text)
                val matched = requested.count { " $text ".contains(" $it ") }
                item to if (matched == 0) 0 else matched * 2 + if (item.clickable) 1 else 0
            }.filter { it.second > 0 }.maxByOrNull { it.second }
            if (match != null) {
                val item = match.first
                val position = item.area.let { if (it.isBlank()) "" else " $it" }
                return "Dans $source, cherche « ${item.text} »$position." +
                    if (item.clickable) " Android indique que cet élément est sélectionnable." else ""
            }
            val visible = items.filter { it.clickable }.take(3).joinToString(", ") { "« ${it.text} »" }
            return "Je ne trouve pas cet élément dans $source." +
                if (visible.isEmpty()) "" else " Boutons visibles : $visible."
        }
        val labels = items.take(if (input.startsWith("resume")) 4 else 6).joinToString("\n") {
            "• " + it.text + if (it.clickable && input.startsWith("explique")) " · élément sélectionnable" else ""
        }
        return if (labels.isEmpty()) "Aucun texte lisible dans $source."
        else "$source\n$labels"
    }
}

internal object ScreenPrivacy {
    private val blockedSource = Regex(
        "bank|banque|bancaire|banking|revolut|paypal|boursorama|fortuneo|credit.?agricole|caisse.?epargne|banquepopulaire|boursobank|n26|passkey|passwordmanager|bitwarden|1password|keepass|authenticator|wallet",
        RegexOption.IGNORE_CASE
    )
    private val blockedLabel = Regex(
        "\\b(mot de passe|password|passcode|passkey|code (?:pin|secret|de securite)|pin code|carte bancaire|" +
            "carte de credit|credit card|debit card|card number|bank account|bank balance|banque|bancaire|" +
            "releve de compte|solde disponible|cryptogramme|iban|bic swift|cvv|cvc|carte de paiement|" +
            "payment details|account balance|token d authentification|code de verification)\\b"
    )
    private val longNumber = Regex("(?<![0-9])(?:[0-9][ .-]?){13,19}(?![0-9])")
    private val accountNumber = Regex("(?i)\\b[A-Z]{2}[0-9]{2}(?:[ -]?[A-Z0-9]){11,30}\\b")

    fun blocksSource(value: String) = blockedSource.containsMatchIn(value)

    fun blocksText(value: String) = blockedLabel.containsMatchIn(VoiceCommands.normalize(value)) ||
        longNumber.containsMatchIn(value) || accountNumber.containsMatchIn(value)

    fun blocksAutofill(value: String) = Regex(
        "password|creditcard|bankaccount|securitycode|onetimecode|transaction|payment", RegexOption.IGNORE_CASE
    ).containsMatchIn(value)

    fun isPasswordType(type: Int): Boolean {
        val variation = type and InputType.TYPE_MASK_VARIATION
        return when (type and InputType.TYPE_MASK_CLASS) {
            InputType.TYPE_CLASS_TEXT -> variation in setOf(InputType.TYPE_TEXT_VARIATION_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)
            InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            else -> false
        }
    }
}

internal fun captureAssistText(context: Context, structure: AssistStructure?, content: AssistContent?): ScreenReport? {
    if (Build.VERSION.SDK_INT < 26 || structure == null) return null
    return runCatching {
        val name = structure.activityComponent ?: return null
        val app = name.packageName
        val host = content?.webUri?.host.orEmpty()
        if (app == context.packageName || ScreenPrivacy.blocksSource(app) || ScreenPrivacy.blocksSource(host)) return null
        val visible = linkedMapOf<String, VisibleItem>()
        val queue = ArrayDeque<Triple<AssistStructure.ViewNode, Int, Int>>()
        val totalWindows = structure.windowNodeCount
        if (totalWindows == 0 || totalWindows > 8) return null
        for (i in 0 until totalWindows) {
            val window = structure.getWindowNodeAt(i)
            if (ScreenPrivacy.blocksText(window.title?.toString().orEmpty())) return null
            queue.add(Triple(window.rootViewNode, 0, window.height.coerceAtLeast(1)))
        }
        var visited = 0
        while (queue.isNotEmpty()) {
            if (++visited > 2000) return null
            val (node, parentTop, windowHeight) = queue.removeFirst()
            if (node.visibility != View.VISIBLE) continue
            if (node.isAssistBlocked || ScreenPrivacy.isPasswordType(node.inputType)) return null
            if (node.autofillHints.orEmpty().any(ScreenPrivacy::blocksAutofill)) return null
            val resource = node.idEntry.orEmpty()
            if (ScreenPrivacy.blocksSource(resource) || ScreenPrivacy.blocksText(resource.replace('_', ' '))) return null
            val top = node.top + parentTop
            val editable = node.inputType != InputType.TYPE_NULL || node.className.orEmpty().contains("EditText")
            if (!editable) {
                val texts = listOf(node.text?.toString(), node.contentDescription?.toString()).filterNotNull()
                for (text in texts) {
                    if (ScreenPrivacy.blocksText(text)) return null
                    val label = text.lineSequence().map { it.trim() }.filter { it.length in 2..260 }
                    for (value in label) {
                        if (visible.size < 30 && value !in visible) visible[value] = VisibleItem(value,
                            when {
                                top < windowHeight / 3 -> "en haut de l’écran"
                                top < 2 * windowHeight / 3 -> "au milieu de l’écran"
                                else -> "en bas de l’écran"
                            }, node.isClickable)
                    }
                }
            }
            if (node.childCount > 2000 - visited - queue.size) return null
            for (i in 0 until node.childCount) queue.add(Triple(node.getChildAt(i), top, windowHeight))
        }
        val label = runCatching { context.packageManager.getApplicationInfo(app, 0).loadLabel(context.packageManager).toString() }
            .getOrElse { app.substringAfterLast('.') }
        if (ScreenPrivacy.blocksText(label) || ScreenPrivacy.blocksSource(label)) return null
        if (visible.isEmpty()) null else ScreenReport(label, visible.values.toList())
    }.getOrNull()
}

internal fun requestedTranslation(question: String): String? {
    val normalized = VoiceCommands.normalize(question)
    if (!normalized.startsWith("tradui")) return null
    return when {
        normalized.endsWith("anglais") -> TranslateLanguage.ENGLISH
        normalized.endsWith("espagnol") -> TranslateLanguage.SPANISH
        normalized.endsWith("allemand") -> TranslateLanguage.GERMAN
        normalized.endsWith("portugais") -> TranslateLanguage.PORTUGUESE
        normalized.endsWith("arabe") -> TranslateLanguage.ARABIC
        normalized.endsWith("italien") -> TranslateLanguage.ITALIAN
        else -> TranslateLanguage.FRENCH
    }
}

internal fun translateLocally(source: String, target: String, result: (Result<String>) -> Unit) {
    if (source.isBlank() || ScreenPrivacy.blocksText(source)) {
        result(Result.failure(IllegalArgumentException("Texte sensible ou indisponible.")))
        return
    }
    val identifier = LanguageIdentification.getClient()
    identifier.identifyLanguage(source).addOnCompleteListener { outcome ->
        identifier.close()
        val origin = if (outcome.isSuccessful) TranslateLanguage.fromLanguageTag(outcome.result) else null
        if (origin == null) {
            result(Result.failure(IllegalStateException("Impossible d’identifier la langue du texte.")))
            return@addOnCompleteListener
        }
        if (origin == target) {
            result(Result.success(source))
            return@addOnCompleteListener
        }
        val options = TranslatorOptions.Builder().setSourceLanguage(origin).setTargetLanguage(target).build()
        val translator = Translation.getClient(options)
        translator.downloadModelIfNeeded(DownloadConditions.Builder().build())
            .continueWithTask { downloaded ->
                if (!downloaded.isSuccessful) throw downloaded.exception ?: IllegalStateException("Modèle indisponible.")
                translator.translate(source)
            }.addOnCompleteListener { translated ->
                translator.close()
                if (translated.isSuccessful) result(Result.success(translated.result))
                else result(Result.failure(IllegalStateException("Le modèle de traduction doit d’abord être téléchargé.")))
            }
    }
}
