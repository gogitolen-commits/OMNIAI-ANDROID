package com.omniai.app

private val wakePhrase = Regex("^\\s*(?:(?:hey|hé|eh)\\s+)?omnia[ïi]\\b", RegexOption.IGNORE_CASE)

internal fun wakeCommand(utterance: String): String? {
    val trigger = wakePhrase.find(utterance) ?: return null
    return utterance.substring(trigger.range.last + 1).trimStart(' ', ',', '.', ':', '!', '?')
}

internal fun isVoiceInterruption(heard: String, spoken: String): Boolean {
    val phrase = VoiceCommands.normalize(heard)
    if (phrase.isBlank()) return false
    val request = wakeCommand(phrase)
    return request != null && " $spoken ".contains(" $phrase ").not() ||
        phrase in setOf("stop", "arrete", "attends", "un instant") && " $spoken ".contains(" $phrase ").not()
}
