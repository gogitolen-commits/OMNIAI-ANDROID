package com.omniai.app

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.security.MessageDigest

class DiffusionIntegrityTest {
    private val hash = MessageDigest.getInstance("SHA-256").digest("abc".toByteArray())
        .joinToString("") { "%02x".format(it.toInt() and 255) }

    @Test fun rejectsUnsafeOrDuplicateCatalogEntries() {
        for (bad in listOf("", "$hash 3 ../weights", "$hash 3 /weights", "$hash -1 weights", "bad 3 weights",
            "$hash 3 weights\n$hash 3 weights")) {
            assertTrue(runCatching { parseDiffusionManifest(bad) }.isFailure)
        }
    }

    @Test fun checksCompleteExactFileSetAndContent() {
        val folder = java.nio.file.Files.createTempDirectory("diffusion-test").toFile()
        try {
            val weights = parseDiffusionManifest("$hash 3 weights.bin")
            assertTrue(runCatching { verifyDiffusionWeights(folder, weights) }.isFailure)
            val file = File(folder, "weights.bin").apply { writeText("abc") }
            verifyDiffusionWeights(folder, weights)
            file.writeText("abd")
            assertTrue(runCatching { verifyDiffusionWeights(folder, weights) }.isFailure)
            file.writeText("abc")
            assertTrue(runCatching { verifyDiffusionWeights(folder, weights) { true } }.isFailure)
            File(folder, "extra.bin").writeText("x")
            assertTrue(runCatching { verifyDiffusionWeights(folder, weights) }.isFailure)
        } finally { folder.deleteRecursively() }
    }
}
