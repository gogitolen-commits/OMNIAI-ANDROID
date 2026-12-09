package com.omniai.app

import java.io.InputStream
import java.io.IOException

internal fun visibleStreamText(raw: String): String {
    var text = raw.replace(Regex("<think>[\\s\\S]*?</think>"), "").substringBefore("<think>")
        .substringBefore("<|im_end|>").substringBefore("<|im_start|>").substringBefore("[end of text]")
    for (marker in listOf("<think>", "<|im_end|>", "<|im_start|>", "[end of text]")) {
        for (length in marker.length - 1 downTo 1) if (text.endsWith(marker.take(length))) {
            text = text.dropLast(length)
            break
        }
    }
    return text.trim()
}

internal class SpokenSentences {
    private var consumed = 0
    fun clear() { consumed = 0 }
    fun take(text: String, finished: Boolean = false): List<String> {
        if (text.length < consumed) return emptyList()
        val tail = text.substring(consumed)
        val end = if (finished) tail.length else Regex("[.!?](?=\\s)").findAll(tail).lastOrNull()?.range?.last?.plus(1) ?: 0
        if (end == 0) return emptyList()
        consumed += end
        return tail.take(end).trim().takeIf { it.isNotEmpty() }?.let { listOf(it) }.orEmpty()
    }
}

/** Strict bounded HTTP/1.1 framing for the private Unix socket, independent of Android networking. */
internal fun httpLine(input: InputStream): String {
    val out = StringBuilder()
    while (true) {
        val c = input.read()
        if (c < 0) throw IOException("Réponse locale interrompue.")
        if (c == 10) return out.toString().removeSuffix("\r")
        if (out.length >= 8192) throw IOException("En-tête local trop long.")
        out.append(c.toChar())
    }
}

internal class ChunkedBody(private val input: InputStream) : InputStream() {
    private var remaining = 0
    private var separator = false
    private var ended = false
    override fun read(): Int {
        if (ended) return -1
        if (remaining == 0) {
            if (separator && httpLine(input).isNotEmpty()) throw IOException("Trame locale invalide.")
            remaining = httpLine(input).substringBefore(';').trim().toIntOrNull(16)
                ?.takeIf { it in 0..1_048_576 } ?: throw IOException("Taille de trame locale invalide.")
            if (remaining == 0) { ended = true; return -1 }
            separator = true
        }
        val value = input.read()
        if (value < 0) throw IOException("Trame locale incomplète.")
        remaining--
        return value
    }
}

internal fun keepModelWarm(available: Long, low: Boolean, saving: Boolean, thermal: Int): Boolean =
    !low && !saving && thermal < 2 && available >= 900L * 1024 * 1024
