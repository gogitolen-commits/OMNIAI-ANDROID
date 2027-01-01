package com.omniai.app

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/** French offline speech model; archive is pinned before extraction. No audio is sent to this server. */
internal object WakeModel {
    const val URL_FR = "https://alphacephei.com/vosk/models/vosk-model-small-fr-0.22.zip"
    private const val HASH = "cabf6180e177eb9b3a9a9d43a437bd5e549f3a7d09525e5d69a3fed787be12ad"
    private const val ROOT = "vosk-model-small-fr-0.22"
    fun directory(context: Context) = File(context.noBackupFilesDir, "wake-fr")
    fun ready(context: Context): Boolean = File(directory(context), ".verified").readTextOrNull() == HASH &&
        File(directory(context), "am/final.mdl").isFile && File(directory(context), "conf/model.conf").isFile
    private fun File.readTextOrNull() = runCatching { if (length() == 64L) readText() else null }.getOrNull()

    @Synchronized fun install(context: Context, canceled: () -> Boolean) {
        check(!canceled())
        if (ready(context)) return
        val target = directory(context)
        val staging = File(target.parentFile, "wake-fr-staging")
        val zip = File(context.cacheDir, "wake-model.zip")
        val conn = URL(URL_FR).openConnection() as HttpURLConnection
        try {
            staging.deleteRecursively()
            check(staging.mkdirs())
            conn.connectTimeout = 15_000
            conn.readTimeout = 20_000
            conn.instanceFollowRedirects = false
            check(conn.responseCode == 200)
            val digest = MessageDigest.getInstance("SHA-256")
            var bytes = 0L
            val buffer = ByteArray(64 * 1024)
            conn.inputStream.use { input -> zip.outputStream().use { out ->
                while (true) {
                    check(!canceled())
                    val count = input.read(buffer)
                    if (count < 0) break
                    bytes += count
                    check(bytes <= 50_000_000)
                    digest.update(buffer, 0, count)
                    out.write(buffer, 0, count)
                }
            } }
            check(digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) } == HASH) {
                "Empreinte du modèle vocal incorrecte."
            }
            var total = 0L
            var entries = 0
            ZipInputStream(zip.inputStream().buffered()).use { archive ->
                while (true) {
                    check(!canceled())
                    val entry = archive.nextEntry ?: break
                    check(++entries <= 128)
                    if (entry.name == "$ROOT/" && entry.isDirectory) continue
                    check(entry.name.startsWith("$ROOT/"))
                    val name = entry.name.removePrefix("$ROOT/").trimEnd('/')
                    check(name.isNotEmpty() && !name.contains('\\') && name.split('/').all {
                        it.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")) && it != ".."
                    })
                    val file = File(staging, name).canonicalFile
                    check(file.path.startsWith(staging.canonicalPath + File.separator))
                    if (entry.isDirectory) check(file.isDirectory || file.mkdirs())
                    else {
                        check(file.parentFile!!.isDirectory || file.parentFile!!.mkdirs())
                        check(!file.exists())
                        file.outputStream().use { out ->
                            while (true) {
                                check(!canceled())
                                val count = archive.read(buffer)
                                if (count < 0) break
                                total += count
                                check(total <= 160_000_000)
                                out.write(buffer, 0, count)
                            }
                        }
                    }
                    archive.closeEntry()
                }
            }
            check(File(staging, "am/final.mdl").isFile && File(staging, "conf/model.conf").isFile)
            check(!canceled())
            File(staging, ".verified").writeText(HASH)
            check(!target.exists() || target.deleteRecursively())
            check(staging.renameTo(target))
        } finally {
            conn.disconnect()
            zip.delete()
            staging.deleteRecursively()
        }
    }
}

/** Exact final recognition only. Never treat a partial utterance or message as an activation. */
internal fun isWakeTrialPhrase(text: String): Boolean =
    VoiceCommands.normalize(text) in setOf("omniai", "omni ai", "omni a i", "hey omniai", "hey omni ai",
        "hey omni a i", "he omniai", "he omni ai", "he omni a i")

// Repeated standalone "omni" weights the incomplete name against forced completions.
internal const val WAKE_GRAMMAR = """["omni ai", "hé omni ai", "hey omni ai", "je parle", "non omni ai", "stop omni ai", "désactive omni ai", "omni air", "ouvre chrome", "[unk]", "omni", "hé omni", "bonne nuit", "somme", "lier", "un homme nie", "oh mais aïe", "omni aïe", "omni", "omni", "omni", "omni", "omni", "omni", "omni", "omni"]"""
internal const val NAME_CONFIDENCE = 0.64
internal const val PREFIX_LIMIT = 0.12
internal const val SHORT_CALL_CONFIDENCE = 0.45

internal fun acceptsWakeResult(result: org.json.JSONObject): Boolean = runCatching {
    val text = result.getString("text")
    val words = result.getJSONArray("result")
    if (words.length() !in 2..3) return false
    val tokens = (0 until words.length()).map { words.getJSONObject(it) }
    if (tokens.joinToString(" ") { it.getString("word") } != text) return false
    val prefix = tokens.first()
    val short = text in setOf("[unk] omni ai", "[unk] omni aïe") &&
        prefix.getDouble("end") - prefix.getDouble("start") in 0.001..PREFIX_LIMIT
    if (!short && !isWakeTrialPhrase(text.replaceSuffixForWake())) return false
    val name = tokens.takeLast(2)
    name.first().getDouble("conf") in NAME_CONFIDENCE..1.0 &&
        name.last().getDouble("conf") in (if (short) SHORT_CALL_CONFIDENCE else NAME_CONFIDENCE)..1.0
}.getOrDefault(false)

private fun String.replaceSuffixForWake() = if (endsWith(" aïe")) removeSuffix(" aïe") + " ai" else this
