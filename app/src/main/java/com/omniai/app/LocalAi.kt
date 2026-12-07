package com.omniai.app

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.StatFs
import androidx.annotation.RequiresApi
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal class LocalAi(context: Context) {
    private val power = context.getSystemService(PowerManager::class.java)
    private val directory = File(context.noBackupFilesDir, "local-ai")
    private val model = File(directory, "qwen3.5-0.8b-q4_k_m.gguf")
    private val partial = File(directory, "qwen3.5-0.8b-q4_k_m.part")
    private val runtime = File(context.applicationInfo.nativeLibraryDir, "libomniai_inference.so")
    private val downloader = Executors.newSingleThreadExecutor()
    private val inference = Executors.newSingleThreadExecutor()
    private val deadlines = Executors.newSingleThreadScheduledExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val downloading = AtomicBoolean()
    private val downloadCanceled = AtomicBoolean()
    private val connection = AtomicReference<HttpURLConnection?>()
    @Volatile var status: String? = null
        private set

    val supported get() = Build.VERSION.SDK_INT >= 28 && runtime.isFile
    val ready get() = supported && model.length() == MODEL_SIZE
    val isDownloading get() = downloading.get()

    fun download() {
        if (!supported || ready || !downloading.compareAndSet(false, true)) return
        downloadCanceled.set(false)
        status = "Préparation du téléchargement…"
        downloader.execute {
            try {
                installModel()
                status = "Modèle installé."
            } catch (failure: Exception) {
                status = if (downloadCanceled.get()) "Téléchargement interrompu. Tu peux le reprendre."
                    else failure.message.takeIf { failure is ModelDownloadError }
                        ?: "Téléchargement interrompu. Réessaie avec une connexion stable."
            } finally {
                connection.getAndSet(null)?.disconnect()
                downloading.set(false)
            }
        }
    }

    fun cancelDownload() {
        downloadCanceled.set(true)
        connection.getAndSet(null)?.disconnect()
    }

    fun remove() {
        if (!downloading.compareAndSet(false, true)) return
        downloader.execute {
            try {
                status = if ((!model.exists() || model.delete()) && (!partial.exists() || partial.delete())) null
                    else "Impossible d’effacer le modèle."
            } finally {
                downloading.set(false)
            }
        }
    }

    fun generate(prompt: String, maxTokens: Int, result: (Result<String>) -> Unit): AssistantOperation {
        val request = AssistantOperation()
        inference.execute {
            val answer = runCatching {
                check(!request.canceled)
                if (Build.VERSION.SDK_INT >= 28) complete(prompt, maxTokens, request)
                else error("Le modèle IA local nécessite Android 9 ou supérieur.")
            }
            main.post { if (!request.canceled) result(answer) }
        }
        return request
    }

    private fun installModel() {
        check(directory.isDirectory || directory.mkdirs())
        if (partial.length() > MODEL_SIZE) partial.delete()
        val remaining = MODEL_SIZE - partial.length()
        if (StatFs(directory.path).availableBytes < remaining + 32L * 1024 * 1024) {
            throw ModelDownloadError("Libère assez d’espace pour installer le modèle de $MODEL_SIZE_MB Mo.")
        }
        if (remaining > 0) {
            val response = openDownload(partial.length())
            val append = response.responseCode == 206
            var received = if (append) partial.length() else 0
            response.inputStream.use { source ->
                FileOutputStream(partial, append).use { file ->
                    val buffer = ByteArray(128 * 1024)
                    var oldPercent = -1
                    while (true) {
                        if (downloadCanceled.get()) throw IOException("Interrupted")
                        val size = source.read(buffer)
                        if (size < 0) break
                        received += size
                        if (received > MODEL_SIZE) throw ModelDownloadError("La taille du modèle ne correspond pas.")
                        file.write(buffer, 0, size)
                        val percent = (received * 100 / MODEL_SIZE).toInt()
                        if (percent != oldPercent) {
                            status = "Téléchargement du modèle · $percent %"
                            oldPercent = percent
                        }
                    }
                    file.fd.sync()
                }
            }
            connection.getAndSet(null)?.disconnect()
        }
        if (partial.length() != MODEL_SIZE || downloadCanceled.get()) throw IOException("Incomplete download")
        status = "Vérification du modèle…"
        val digest = MessageDigest.getInstance("SHA-256")
        partial.inputStream().use { source ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                if (downloadCanceled.get()) throw IOException("Interrupted")
                val size = source.read(buffer)
                if (size < 0) break
                digest.update(buffer, 0, size)
            }
        }
        val actual = digest.digest().joinToString("") { String.format(Locale.ROOT, "%02x", it.toInt() and 255) }
        if (actual != MODEL_SHA256) {
            partial.delete()
            throw ModelDownloadError("L’intégrité du modèle a échoué. Relance le téléchargement.")
        }
        check(partial.renameTo(model))
    }

    private fun openDownload(offset: Long): HttpURLConnection {
        var url = URL(MODEL_URL)
        repeat(6) {
            val host = url.host.lowercase(Locale.ROOT)
            val allowed = host == "huggingface.co" || host.endsWith(".huggingface.co") ||
                host == "hf.co" || host.endsWith(".hf.co")
            if (url.protocol != "https" || !allowed || url.userInfo != null || url.port !in listOf(-1, 443)) {
                throw ModelDownloadError("Le téléchargement a été redirigé vers une adresse inconnue.")
            }
            if (downloadCanceled.get()) throw IOException("Interrupted")
            val response = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 30_000
                setRequestProperty("Accept-Encoding", "identity")
                if (offset > 0) setRequestProperty("Range", "bytes=$offset-")
            }
            connection.set(response)
            when (response.responseCode) {
                in 300..399 -> {
                    val location = response.getHeaderField("Location") ?: throw IOException("Missing redirect")
                    response.disconnect()
                    url = URL(url, location)
                }
                200 -> return response
                206 -> {
                    val range = response.getHeaderField("Content-Range").orEmpty()
                    if (!range.startsWith("bytes $offset-") || !range.endsWith("/$MODEL_SIZE")) {
                        throw IOException("Unexpected model range")
                    }
                    return response
                }
                else -> throw IOException("Model HTTP " + response.responseCode)
            }
        }
        throw IOException("Too many model redirects")
    }

    @RequiresApi(28)
    private fun complete(prompt: String, maxTokens: Int, request: AssistantOperation): String {
        check(ready) { "Installe le modèle IA d’abord." }
        val promptFile = File.createTempFile("prompt-", ".txt", directory)
        try {
            promptFile.writeText(prompt, Charsets.UTF_8)
            val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, if (power.isPowerSaveMode) 2 else 3)
            val contextSize = inferContextSize(prompt.length)
            check(!request.canceled)
            val process = ProcessBuilder(
                runtime.absolutePath, "-m", model.absolutePath, "-f", promptFile.absolutePath,
                "-c", contextSize, "-n", maxTokens.toString(), "-t", threads.toString(), "-ngl", "0",
                "--no-conversation", "--no-display-prompt", "--simple-io", "--no-warmup",
                "--temp", "0.3", "--top-p", "0.9", "--repeat-penalty", "1.1"
            ).directory(runtime.parentFile).redirectError(File("/dev/null")).apply {
                environment()["LD_LIBRARY_PATH"] = runtime.parentFile!!.absolutePath
            }.start()
            request.attach(process)
            val timeout = AtomicBoolean(false)
            val timer = deadlines.schedule({
                timeout.set(true)
                process.destroyForcibly()
            }, 150, TimeUnit.SECONDS)
            try {
                process.outputStream.close()
                val output = process.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    val value = StringBuilder()
                    val buffer = CharArray(2048)
                    while (true) {
                        val size = reader.read(buffer)
                        if (size < 0) break
                        if (value.length + size > 64 * 1024) error("Réponse du modèle trop longue.")
                        value.append(buffer, 0, size)
                    }
                    value.toString()
                }
                val result = process.waitFor()
                check(!timeout.get()) { "Le modèle local prend trop de temps. Réessaie avec une demande plus courte." }
                check(result == 0) { "Le modèle local a échoué. Vérifie que ton téléphone a assez de mémoire disponible." }
                return output.substringBefore("[end of text]").substringBefore("<|im_end|>")
                    .substringBefore("<|im_start|>").trim()
                    .takeIf { it.isNotBlank() } ?: error("Le modèle local n’a pas généré de réponse.")
            } finally {
                timer.cancel(false)
                request.detach()
                process.destroy()
            }
        } finally {
            promptFile.delete()
        }
    }

    private class ModelDownloadError(message: String) : IOException(message)

    companion object {
        const val MODEL_NAME = "Qwen3.5-0.8B · Q4_K_M"
        const val MODEL_SIZE_MB = 533
        private const val MODEL_SIZE = 532_517_120L
        private const val MODEL_SHA256 = "bd258782e35f7f458f8aced1adc053e6e92e89bc735ba3be89d38a06121dc517"
        private const val MODEL_URL = "https://huggingface.co/unsloth/Qwen3.5-0.8B-GGUF/resolve/" +
            "6ab461498e2023f6e3c1baea90a8f0fe38ab64d0/Qwen3.5-0.8B-Q4_K_M.gguf"
    }
}

internal class AssistantOperation {
    private val network = AtomicReference<HttpURLConnection?>()

    fun attachConnection(connection: HttpURLConnection) {
        network.set(connection)
        if (canceled) network.getAndSet(null)?.disconnect()
    }

    fun detachConnection() { network.set(null) }

    private val canceledState = AtomicBoolean()
    private val process = AtomicReference<Process?>()
    val canceled get() = canceledState.get()

    fun attach(running: Process) {
        process.set(running)
        if (canceled) stopProcess(process.getAndSet(null))
    }

    fun detach() { process.set(null) }

    fun cancel() {
        canceledState.set(true)
        network.getAndSet(null)?.let { connection ->
            Thread({ connection.disconnect() }, "omniai-network-stop").start()
        }
        stopProcess(process.getAndSet(null))
    }

    private fun stopProcess(running: Process?) {
        if (Build.VERSION.SDK_INT >= 26) running?.destroyForcibly() else running?.destroy()
    }
}

internal fun inferContextSize(promptCharacters: Int) = when {
    promptCharacters <= 1000 -> "1024"
    promptCharacters <= 1800 -> "1536"
    else -> "3072"
}
