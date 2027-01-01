package com.omniai.app

import java.io.File
import java.security.MessageDigest

/** A release must pin the actual reviewed model files in an APK asset. No arbitrary weights. */
internal data class DiffusionWeight(val name: String, val bytes: Long, val sha256: String)

internal fun parseDiffusionManifest(text: String): List<DiffusionWeight> {
    require(text.length in 1..16384)
    val lines = text.lineSequence().map(String::trim).filter { it.isNotEmpty() }.toList()
    require(lines.size in 1..64)
    val entries = lines.map { line ->
        val fields = line.split(Regex("\\s+"))
        require(fields.size == 3)
        val (hash, size, name) = fields
        require(Regex("[a-f0-9]{64}").matches(hash))
        require(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}").matches(name))
        val bytes = size.toLongOrNull() ?: error("Taille invalide.")
        require(bytes in 1..8_000_000_000L)
        DiffusionWeight(name, bytes, hash)
    }
    require(entries.map { it.name }.distinct().size == entries.size)
    require(entries.sumOf { it.bytes } <= 12_000_000_000L)
    return entries
}

internal fun verifyDiffusionWeights(directory: File, entries: List<DiffusionWeight>, canceled: () -> Boolean = { false }) {
    require(entries.isNotEmpty())
    check(directory.isDirectory) { "Modèle de diffusion non installé." }
    val files = directory.listFiles() ?: error("Modèle de diffusion inaccessible.")
    check(files.map { it.name }.toSet() == entries.map { it.name }.toSet()) { "Modèle incomplet ou fichiers inattendus." }
    for (entry in entries) {
        check(!canceled())
        val file = File(directory, entry.name)
        check(file.isFile && file.canonicalFile == File(directory.canonicalFile, entry.name) && file.length() == entry.bytes) {
            "Modèle de diffusion : taille ou fichier invalide."
        }
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { stream ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                check(!canceled())
                val n = stream.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        val hash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        check(hash == entry.sha256) { "Modèle de diffusion : empreinte incorrecte." }
    }
}
