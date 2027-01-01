package com.omniai.app

import java.text.Normalizer
import java.util.Locale

/** Conservative French ASR number conversion: accepts only complete arithmetic expressions. */
internal object FrenchNumbers {
    private val units = listOf("zero", "un", "deux", "trois", "quatre", "cinq", "six", "sept", "huit", "neuf",
        "dix", "onze", "douze", "treize", "quatorze", "quinze", "seize")
    private val small = buildMap<String, Int> {
        units.forEachIndexed { i, word -> put(word, i) }
        put("une", 1)
        for (i in 17..19) put("dix " + units[i - 10], i)
        for ((word, value) in listOf("vingt" to 20, "trente" to 30, "quarante" to 40, "cinquante" to 50, "soixante" to 60)) {
            put(word, value)
            for (i in 1..9) put(word + (if (i == 1) " et " else " ") + units[i], value + i)
        }
        for (i in 10..19) put("soixante " + (if (i == 11) "et " else "") +
            (if (i <= 16) units[i] else "dix " + units[i - 10]), 60 + i)
        put("quatre vingt", 80)
        put("quatre vingts", 80)
        for (i in 1..19) put("quatre vingt " + (if (i <= 16) units[i] else "dix " + units[i - 10]), 80 + i)
    }
    private fun normalize(s: String): String = Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "")
        .replace(Regex("\\s+"), " ").trim()

    private fun underThousand(s: String): Int? {
        small[s]?.let { return it }
        val parts = s.split(Regex("\\s+cents?\\b|^cents?\\b"), limit = 2)
        if (parts.size != 2) return null
        val prefix = parts[0].trim()
        val hundreds = if (prefix.isEmpty()) 1 else small[prefix]?.takeIf { it in 2..9 } ?: return null
        val suffix = parts[1].trim()
        if (suffix.isEmpty()) return hundreds * 100
        return small[suffix]?.takeIf { it in 1..99 }?.let { hundreds * 100 + it }
    }

    private fun integer(s: String): Int? {
        underThousand(s)?.let { return it }
        val parts = s.split(Regex("\\bmille\\b"), limit = 2)
        if (parts.size != 2) return null
        val prefix = parts[0].trim()
        val thousands = if (prefix.isEmpty()) 1 else underThousand(prefix)?.takeIf { it in 1..999 } ?: return null
        val suffix = parts[1].trim()
        return if (suffix.isEmpty()) thousands * 1000 else
            underThousand(suffix)?.takeIf { it in 1..999 }?.let { thousands * 1000 + it }
    }

    private fun number(s: String): String? {
        if (s.matches(Regex("[0-9]+(?:[.,][0-9]+)?"))) return s
        val parts = s.split(" virgule ")
        if (parts.size !in 1..2) return null
        val whole = integer(parts[0])?.toString() ?: parts[0].takeIf { it.matches(Regex("[0-9]+")) } ?: return null
        if (parts.size == 1) return whole
        val fraction = parts[1].split(" ")
        val digits = if (fraction.all { it in units.take(10) }) fraction.joinToString("") { units.indexOf(it).toString() }
            else integer(parts[1])?.toString() ?: parts[1].takeIf { it.matches(Regex("[0-9]+")) } ?: return null
        return "$whole,$digits"
    }

    fun convertExpression(raw: String): String? {
        if (raw.length > 300) return null
        val normalized = normalize(raw).replace(Regex("(?<=[a-z])-(?=[a-z])"), " ")
            .replace(Regex("\\bpour cent\\b"), "%")
        // Do not silently combine adjacent numbers, unsupported words or prose.
        val pieces = Regex("[+*/^%()-]|[^+*/^%()-]+").findAll(normalized).map { it.value }.toList()
        if (pieces.joinToString("") != normalized) return null
        return pieces.map { piece ->
            val value = piece.trim()
            if (value.isEmpty() || (value.length == 1 && value[0] in "+*/^%()-")) value
            else number(value) ?: return null
        }.joinToString("")
    }
}
