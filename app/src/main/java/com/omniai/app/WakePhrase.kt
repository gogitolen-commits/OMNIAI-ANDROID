package com.omniai.app

// Accept spaced spellings produced by French ASR, without fuzzy matching arbitrary names.
private val wakePhrase = Regex("^\\s*(?:(?:hey|hé|eh)\\s+)?(?:omnia[ïi]|omni[ -]+a[ïi]|omni[ -]+a[ -]+i)(?![\\p{L}\\p{N}_])", RegexOption.IGNORE_CASE)

internal fun wakeCommand(utterance: String): String? {
    val trigger = wakePhrase.find(utterance) ?: return null
    return utterance.substring(trigger.range.last + 1).trimStart(' ', ',', '.', ':', '!', '?')
}

internal fun isVoiceInterruption(heard: String, spoken: String): Boolean {
    fun canonical(value: String) = VoiceCommands.normalize(value)
        .replace(Regex("\\bomni (?:ai|a i)\\b"), "omniai")
    val phrase = canonical(heard)
    if (phrase.isBlank()) return false
    val request = wakeCommand(phrase)
    val playback = canonical(spoken)
    return (request != null || phrase in setOf("stop", "arrete", "attends", "un instant")) &&
        !" $playback ".contains(" $phrase ")
}
