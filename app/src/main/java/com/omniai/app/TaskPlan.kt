package com.omniai.app

/** Explicit, bounded plans. No model-generated commands, private context, or dynamic execution of web text. */
internal sealed interface TaskStep {
    data class Calculate(val expression: String, val answer: String) : TaskStep
    data class Research(val topic: String) : TaskStep
    data class Pause(val seconds: Int) : TaskStep
    data class Android(val command: VoiceCommand) : TaskStep
}

internal object TaskPlan {
    private val prefix = Regex("^(?:encha[îi]ne|encha[îi]ner)(?:\\s+les\\s+t[âa]ches)?\\s*[: ,]\\s*", RegexOption.IGNORE_CASE)
    private val separator = Regex("\\s*;\\s*|\\s*,?\\s+(?:et\\s+)?(?:puis|ensuite)\\s+", RegexOption.IGNORE_CASE)

    private fun withoutWakeWord(text: String) = (wakeCommand(text) ?: text).trim()

    fun requested(text: String): Boolean = prefix.containsMatchIn(withoutWakeWord(text))

    fun parse(text: String): List<TaskStep>? {
        val input = withoutWakeWord(text)
        if (!requested(input) || input.length > 1200) return null
        val parts = separator.split(input.replaceFirst(prefix, ""))
        if (parts.size !in 2..5 || parts.any { it.isBlank() }) return null
        val steps = parts.mapIndexed { index, raw ->
            val part = raw.trim()
            val answer = Calculator.answer(part)
            if (answer != null) {
                if (!Regex("^(?:≈ )?-?[0-9]+(?:,[0-9]+)?$").matches(answer)) return null
                return@mapIndexed TaskStep.Calculate(part, answer)
            }
            // Map commands are more specific than a generic "cherche" request.
            val parsedAction = VoiceCommands.parse(part)?.singleOrNull()
            if (parsedAction is VoiceCommand.MapSearch) {
                if (index != parts.lastIndex || !publicSearchAllowed(parsedAction.place)) return null
                return@mapIndexed TaskStep.Android(parsedAction)
            }
            val topic = publicSearchTopic(part)
            if (topic != null) {
                if (part.length > 180 || !publicSearchAllowed(topic)) return null
                return@mapIndexed TaskStep.Research(topic)
            }
            val action = parsedAction ?: return null
            // Launching another app leaves the foreground: it must be terminal. A draft always needs human review.
            when (action) {
                is VoiceCommand.Pause -> TaskStep.Pause(action.seconds)
                is VoiceCommand.Volume, is VoiceCommand.Reminder -> TaskStep.Android(action)
                is VoiceCommand.Open, is VoiceCommand.Settings, is VoiceCommand.Draft,
                is VoiceCommand.Timer, is VoiceCommand.CalendarDraft, is VoiceCommand.MapSearch -> if (index == parts.lastIndex) TaskStep.Android(action) else return null
                else -> return null
            }
        }
        if (steps.filterIsInstance<TaskStep.Pause>().sumOf { it.seconds } > 60) return null
        return steps
    }

    fun label(step: TaskStep): String = when (step) {
        is TaskStep.Calculate -> "Calculer : " + step.expression
        is TaskStep.Research -> "Rechercher sur Internet : " + step.topic
        is TaskStep.Pause -> "Attendre ${step.seconds} secondes"
        is TaskStep.Android -> when (val command = step.command) {
            is VoiceCommand.Timer -> "Minuteur de ${command.seconds} secondes"
            is VoiceCommand.Pause -> "Attendre ${command.seconds} secondes"
            is VoiceCommand.MapSearch -> "Ouvrir la carte : " + command.place
            is VoiceCommand.Reminder -> "Enregistrer un rappel : " + command.title +
                (command.delayMinutes?.let { " dans $it minutes" } ?: " à ${command.time.hour} h ${command.time.minute.toString().padStart(2, '0')}" + if (command.time.tomorrow) " demain" else "")
            is VoiceCommand.Open -> "Ouvrir " + command.name
            is VoiceCommand.Settings -> "Ouvrir les réglages " + command.section
            is VoiceCommand.Volume -> command.percent?.let { "Régler le volume à $it %" }
                ?: if (command.direction > 0) "Augmenter le volume" else "Baisser le volume"
            is VoiceCommand.Draft -> if (command.channel == "call") {
                "Préparer un appel à vérifier : " + command.recipient.ifBlank { "destinataire à choisir" }
            } else {
                "Préparer un brouillon " + command.channel + " pour " +
                    command.recipient.ifBlank { "un destinataire à choisir" } + " : " + command.body.ifBlank { "(texte à rédiger)" }
            }
            is VoiceCommand.CalendarDraft -> "Préparer un rendez-vous à vérifier : " + command.title +
                " à ${command.time.hour} h ${command.time.minute.toString().padStart(2, '0')}"
            else -> "Action non prise en charge"
        }
    }
}

internal fun liveVisualFollowup(normalized: String): Boolean =
    Regex("^(?:et\\s+)?(?:sa|son|ses|leur|leurs|ce|cet|cette|ces)\\s+(?:couleur|forme|taille|bouton|image|graphique|texte|objet|nombre|position)\\b").containsMatchIn(normalized) ||
        Regex("^et\\s+(?:ou|combien|quelle couleur|quelle forme|quel texte)\\b").containsMatchIn(normalized)
