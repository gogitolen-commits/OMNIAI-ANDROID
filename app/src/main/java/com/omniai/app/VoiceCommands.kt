package com.omniai.app

import java.text.Normalizer
import java.util.Locale

internal sealed interface VoiceCommand {
    data class Open(val name: String) : VoiceCommand
    data class Settings(val section: String) : VoiceCommand
    data class Volume(val percent: Int? = null, val direction: Int = 0) : VoiceCommand
    data class Timer(val seconds: Int) : VoiceCommand
    data class Alarm(val time: VoiceTime) : VoiceCommand
    data class CalendarDraft(val time: VoiceTime, val title: String) : VoiceCommand
    data class Routine(val name: String) : VoiceCommand
    data class Pause(val seconds: Int) : VoiceCommand
    data class MapSearch(val place: String) : VoiceCommand
    data class Reminder(val time: VoiceTime, val title: String, val delayMinutes: Int? = null) : VoiceCommand
    data class Draft(val channel: String, val recipient: String, val body: String = "") : VoiceCommand
    data object Notifications : VoiceCommand
    data object Help : VoiceCommand
    data object Stop : VoiceCommand
}

internal data class VoiceTime(val hour: Int, val minute: Int, val tomorrow: Boolean)

internal object VoiceCommands {
    private val chain = Regex("\\s*[,;]?\\s+(?:(?:et\\s+)?puis|(?:et\\s+)?ensuite|et(?=\\s+(?:ouvre|lance|baisse|monte|mets|regle|arrete|arrête)\\b))\\s+", RegexOption.IGNORE_CASE)
    private val draft = Regex(
        "^(?:(?:pr[ée]pare|[ée]cris|envoie|compose)\\s+(?:moi\\s+)?)?(?:un\\s+)?(?:message\\s+(?:(?:sur|via)\\s+)?)?(whats\\s*app|sms)\\b(.*)$",
        RegexOption.IGNORE_CASE
    )
    private val bodySeparator = Regex("\\s+(?:pour lui dire que|en disant|disant|avec (?:le texte|comme texte)|message|que)\\s+|\\s*:\\s*", RegexOption.IGNORE_CASE)
    private val recipientPrefix = Regex("^\\s*(?:[àa]|pour)\\s+", RegexOption.IGNORE_CASE)
    private val messageWithChannel = Regex(
        "^(?:dis|[ée]cris(?: un message)?|r[ée]dige(?: un message)?|pr[ée]pare (?:un )?message|r[ée]ponds|envoie(?: (?:un )?message)?)\\s+(?:[àa]|pour)\\s+(.+?)\\s+(?:sur|via|par)\\s+" +
            "(whats\\s*app|sms)(?:(?:\\s*:\\s*|\\s+(?:pour lui dire que|en disant|disant|avec le texte|que)\\s+)(.*))?\\s*$",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val channelFirst = Regex(
        "^(?:(?:[ée]cris|r[ée]dige|pr[ée]pare|envoie|compose)\\s+(?:moi\\s+)?(?:un\\s+)?(?:message\\s+)?(?:sur|via|par)\\s+|(?:sur|via|par)\\s+)" +
            "(whats\\s*app|sms)\\s+(?:(?:[ée]cris|r[ée]dige|pr[ée]pare|envoie|dis)\\s+)?(?:[àa]|pour)\\s+(.+)$",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val timePattern = Regex("\\b(?:a|vers)\\s+([0-9]{1,2}|[a-z-]+)(?:\\s*(?:h(?:eures?)?|:)\\s*([0-9]{1,2}|[a-z-]+)?)?(?=\\s|$)")
    private val timeInOriginal = Regex("(?:\\s+d['’]|\\s+de\\s+|\\s*:\\s*|\\s+pour\\s+)", RegexOption.IGNORE_CASE)
    private val numbers = listOf(
        "zero", "un", "deux", "trois", "quatre", "cinq", "six", "sept", "huit", "neuf", "dix", "onze",
        "douze", "treize", "quatorze", "quinze", "seize", "dix-sept", "dix-huit", "dix-neuf", "vingt",
        "vingt-et-un", "vingt-deux", "vingt-trois"
    )
    private val tens = mapOf("trente" to 30, "quarante" to 40, "cinquante" to 50, "soixante" to 60,
        "soixante-dix" to 70, "quatre-vingts" to 80, "quatre-vingt-dix" to 90, "cent" to 100)

    fun parse(transcript: String): List<VoiceCommand>? {
        val spoken = wakeCommand(transcript)?.takeIf { it.isNotBlank() } ?: transcript
        val input = spoken.trim().replaceFirst(
            Regex("^(?:(?:peux|pourrais|veux)[ -]tu|est[ -]ce que tu peux)\\s+", RegexOption.IGNORE_CASE), "")
        if (input.isEmpty()) return null
        val plan = mutableListOf<VoiceCommand>()
        var start = 0
        for (separator in chain.findAll(input)) {
            val segment = input.substring(start, separator.range.first)
            val command = single(segment) ?: return null
            if (command is VoiceCommand.Draft || command is VoiceCommand.Reminder || command is VoiceCommand.CalendarDraft) break
            plan.add(command)
            if (plan.size == 5) return null
            start = separator.range.last + 1
        }
        plan.add(single(input.substring(start)) ?: return null)
        return plan
    }

    private fun single(raw: String): VoiceCommand? {
        val input = raw.trim().trimEnd(',').trim()
        val normalized = normalize(input.trimEnd('.', '!', '?'), punctuation = true)
        Regex("""(?:(?:mets|lance|demarre|regle) (?:un |le )?)?minuteur (?:de |pour )?([0-9]{1,5}) (secondes?|minutes?|heures?)""")
            .matchEntire(normalized)?.let {
                val factor = when (it.groupValues[2].first()) {
                    'h' -> 3600
                    'm' -> 60
                    else -> 1
                }
                val seconds = it.groupValues[1].toInt() * factor
                return if (seconds in 1..86400) VoiceCommand.Timer(seconds) else null
            }
        if (normalized in setOf("stop", "arrete", "arrete tout", "annule", "annule tout")) return VoiceCommand.Stop
        if (normalized in setOf("aide", "aide-moi", "commandes", "que peux-tu faire")) return VoiceCommand.Help

        if (normalized in setOf("resume mes notifications", "resume les notifications", "lis mes notifications")) {
            return VoiceCommand.Notifications
        }

        messageWithChannel.matchEntire(input)?.let {
            val channel = if (it.groupValues[2].equals("sms", ignoreCase = true)) "sms" else "whatsapp"
            val destination = it.groupValues[1].trim().take(100)
            val body = it.groupValues[3].trim().take(2000)
            return VoiceCommand.Draft(channel, destination, body)
        }
        channelFirst.matchEntire(input)?.let {
            val channel = if (it.groupValues[1].equals("sms", ignoreCase = true)) "sms" else "whatsapp"
            val details = it.groupValues[2].trim()
            val separator = bodySeparator.find(details)
            val destination = separator?.let { match -> details.substring(0, match.range.first).trim() } ?: details
            val message = separator?.let { match -> details.substring(match.range.last + 1).trim() }.orEmpty()
            return VoiceCommand.Draft(channel, destination.take(100), message.take(2000))
        }
        draft.matchEntire(input)?.let {
            val channel = if (it.groupValues[1].lowercase(Locale.ROOT).replace(" ", "") == "sms") "sms" else "whatsapp"
            val details = it.groupValues[2].replaceFirst(recipientPrefix, "").trim()
            val separator = bodySeparator.find(details)
            val destination = separator?.let { match -> details.substring(0, match.range.first).trim() } ?: details
            val message = separator?.let { match -> details.substring(match.range.last + 1).trim() }.orEmpty()
            return VoiceCommand.Draft(channel, destination.take(100), message.take(2_000))
        }
        Regex("^(?:appelle|appeler|compose le num[ée]ro de)\\s+(?:le\\s+)?(.+)$", RegexOption.IGNORE_CASE)
            .matchEntire(input)?.let { return VoiceCommand.Draft("call", it.groupValues[1].take(100)) }

        Regex("^(?:attends?|patiente) ([0-9]{1,2}|[a-z-]+) secondes?$").matchEntire(normalized)?.let {
            val seconds = number(it.groupValues[1])?.takeIf { value -> value in 1..30 } ?: return null
            return VoiceCommand.Pause(seconds)
        }
        Regex("^(?:cherche|trouve|montre) (.+?) sur (?:la carte|maps)$", RegexOption.IGNORE_CASE)
            .matchEntire(input)?.let { return VoiceCommand.MapSearch(it.groupValues[1].trim().take(180)) }
        if (Regex("^(ouvre|affiche|montre) (?:le |mon )?(?:calendrier|agenda)$").matches(normalized)) {
            return VoiceCommand.Settings("calendar")
        }
        Regex("^(?:lance|execute|demarre) (?:la |ma )?routine (.+)$").matchEntire(normalized)?.let {
            return VoiceCommand.Routine(it.groupValues[1])
        }
        if (Regex("^(?:ajoute|cree|prepare) (?:un |une )?(?:rendez-vous|evenement|rdv)\\b").containsMatchIn(normalized)) {
            val time = timeOf(normalized) ?: return null
            val title = input.substringAfter(':', "Rendez-vous").trim().take(200).ifBlank { "Rendez-vous" }
            return VoiceCommand.CalendarDraft(time, title)
        }

        if (Regex("^(?:rappelle[ -]moi|(?:ajoute|cree|programme) (?:un )?rappel)\\b").containsMatchIn(normalized)) {
            val delay = Regex("\\bdans ([0-9]{1,3}|[a-z-]+) (minute|heure)s?\\b").find(normalized)
            val after = delay?.let { match ->
                val amount = number(match.groupValues[1]) ?: return null
                (amount * if (match.groupValues[2] == "heure") 60 else 1).takeIf { it in 1..1440 } ?: return null
            }
            val time = if (after != null) VoiceTime(0, 0, false) else timeOf(normalized) ?: return null
            val title = timeInOriginal.split(input, limit = 2).getOrNull(1)?.trim()?.take(300)
                ?.takeIf { it.isNotBlank() } ?: "Rappel vocal"
            return VoiceCommand.Reminder(time, title, after)
        }
        if (Regex("^(?:(?:mets|programme|ajoute|cree|regle) (?:une |l'|mon )?alarme|reveille-moi)\\b").containsMatchIn(normalized)) {
            return VoiceCommand.Alarm(timeOf(normalized) ?: return null)
        }

        if (Regex("^(?:mets|mettre|regle|regler|augmente|monte|baisse|diminue|coupe|remets|mute|volume)\\b")
                .containsMatchIn(normalized) &&
            (normalized.contains("volume") || normalized in setOf("coupe le son", "remets le son"))) {
            if (normalized.startsWith("coupe") || normalized.startsWith("mute")) return VoiceCommand.Volume(percent = 0)
            if (normalized.startsWith("remets")) return VoiceCommand.Volume(direction = 1)
            if (normalized.startsWith("monte") || normalized.startsWith("augmente")) return VoiceCommand.Volume(direction = 1)
            if (normalized.startsWith("baisse") || normalized.startsWith("diminue")) return VoiceCommand.Volume(direction = -1)
            val value = Regex("\\b(?:a\\s+)?([0-9]{1,3}|[a-z-]+)\\s*(?:%|pour cent)$").find(normalized)
                ?.groupValues?.get(1)?.let(::number)
                ?: Regex("\\ba\\s+([0-9]{1,3}|[a-z-]+)$").find(normalized)?.groupValues?.get(1)?.let(::number)
            if (value != null && value in 0..100) return VoiceCommand.Volume(percent = value)
            return null
        }

        Regex("^(?:ouvre|ouvrir|lance|lancer|demarre|demarrer|affiche|afficher)\\s+(?:(?:l'application|l’appli|l’application|l'appli)\\s+)?(.+)$")
            .matchEntire(normalized)?.let {
                val name = it.groupValues[1].trim().removeSuffix(" s'il te plait").removeSuffix(" stp")
                val section = name.removePrefix("les ").removePrefix("le ")
                val settings = when (section) {
                    "wifi", "wi-fi", "parametres wifi", "parametres wi-fi", "reglages wi-fi" -> "wifi"
                    "bluetooth", "parametres bluetooth", "reglages bluetooth" -> "bluetooth"
                    "reglages", "parametres", "parametres android", "reglages android" -> "settings"
                    "affichage", "parametres d'affichage", "reglages d'affichage" -> "display"
                    "batterie", "parametres de batterie" -> "battery"
                    "stockage", "parametres de stockage" -> "storage"
                    else -> null
                }
                return if (settings != null) VoiceCommand.Settings(settings) else VoiceCommand.Open(name)
            }
        return null
    }

    private fun timeOf(normalized: String): VoiceTime? {
        val match = timePattern.find(normalized) ?: return null
        val hour = number(match.groupValues[1]) ?: return null
        val minutes = match.groupValues[2].takeUnless { it.isEmpty() || it in setOf("de", "du", "demain", "et") }
            ?.let { number(it) ?: return null } ?: 0
        if (hour !in 0..23 || minutes !in 0..59) return null
        return VoiceTime(hour, minutes, normalized.contains("demain"))
    }

    private fun number(token: String): Int? = token.toIntOrNull() ?: tens[token]
        ?: numbers.indexOf(token).takeIf { it >= 0 }

    fun normalize(text: String, punctuation: Boolean = false): String {
        val value = Normalizer.normalize(text.lowercase(Locale.ROOT).replace('’', '\''), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
        return if (punctuation) value.replace(Regex("\\s+"), " ").trim()
            else value.replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
    }
}
