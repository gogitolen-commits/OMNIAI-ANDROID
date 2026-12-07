package com.omniai.app

private val wakePhrase = Regex("^\\s*(?:hey|hé|eh)\\s+omnia[ïi]\\b", RegexOption.IGNORE_CASE)

internal fun wakeCommand(utterance: String): String? {
    val trigger = wakePhrase.find(utterance) ?: return null
    return utterance.substring(trigger.range.last + 1).trimStart(' ', ',', '.', ':', '!', '?')
}
