package com.omniai.app

/** Only explicit, bounded reading-speed presets are persisted on this device. */
internal fun safeVoiceRate(value: Float): Float =
    if (value in setOf(0.85f, 1.0f, 1.15f)) value else 1.0f
