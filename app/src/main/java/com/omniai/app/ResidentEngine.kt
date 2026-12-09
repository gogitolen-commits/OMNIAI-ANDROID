package com.omniai.app

import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Build
import androidx.annotation.RequiresApi
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** Single request at a time, private app-directory Unix socket, no TCP listener or remote endpoint. */
internal class ResidentEngine(private val executable: File, private val directory: File) {
    private var process: Process? = null
    private var loaded: String? = null
    private var weightsBytes = 0L
    private var epoch = 0L
    private val socketFile = File(directory, "engine.sock")
    private val timer = Executors.newSingleThreadScheduledExecutor()
    private var eviction: ScheduledFuture<*>? = null
    val supported get() = executable.isFile
    val residentBytes get() = if (Build.VERSION.SDK_INT >= 26 && process?.isAlive == true) weightsBytes else 0L

    @Synchronized fun release() {
        epoch++
        eviction?.cancel(false)
        eviction = null
        if (Build.VERSION.SDK_INT >= 26) process?.destroyForcibly() else process?.destroy()
        process = null
        loaded = null
        weightsBytes = 0
        socketFile.delete()
    }

    @RequiresApi(28)
    @Synchronized private fun ensure(model: File, threads: Int): Process {
        epoch++
        eviction?.cancel(false)
        if (loaded == model.path && process?.isAlive == true) return process!!
        release()
        directory.mkdirs()
        check(socketFile.path.toByteArray().size < 104) { "Chemin du moteur local trop long." }
        process = ProcessBuilder(executable.path, "-m", model.path, "--host", socketFile.path,
            "-c", "3072", "-np", "1", "-t", threads.toString(), "-ngl", "0", "--no-warmup",
            "--no-webui", "--no-slots", "--log-disable", "--no-cache-idle-slots")
            .directory(executable.parentFile).redirectOutput(File("/dev/null")).redirectError(File("/dev/null"))
            .apply { environment()["LD_LIBRARY_PATH"] = executable.parentFile!!.path }.start()
        loaded = model.path
        weightsBytes = model.length()
        return process!!
    }

    @RequiresApi(28)
    fun complete(model: File, threads: Int, prompt: String, tokens: Int, request: AssistantOperation,
        progress: ((String) -> Unit)?): String {
        val running = ensure(model, threads)
        request.attach(running) // Stop must terminate a native generation immediately.
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(45)
        val socket = LocalSocket()
        try {
            while (!socketFile.exists()) {
                check(!request.canceled && running.isAlive) { "Le moteur local n’a pas démarré." }
                check(System.nanoTime() < deadline) { "Chargement du moteur local trop long." }
                Thread.sleep(30)
            }
            // Socket creation precedes model loading. Wait for actual engine readiness.
            while (true) {
                check(!request.canceled && running.isAlive && System.nanoTime() < deadline) { "Le moteur local n’est pas prêt." }
                val ready = LocalSocket().use { health ->
                    health.soTimeout = 3000
                    health.connect(LocalSocketAddress(socketFile.path, LocalSocketAddress.Namespace.FILESYSTEM))
                    health.outputStream.write("GET /health HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n".toByteArray())
                    httpLine(health.inputStream).startsWith("HTTP/1.1 200 ")
                }
                if (ready) break
                Thread.sleep(100)
            }
            socket.soTimeout = 150_000
            socket.connect(LocalSocketAddress(socketFile.path, LocalSocketAddress.Namespace.FILESYSTEM))
            val body = JSONObject().put("prompt", prompt).put("n_predict", tokens).put("stream", true)
                .put("cache_prompt", false).put("temperature", 0.3).put("repeat_penalty", 1.1)
                .put("top_p", 0.9).toString().toByteArray(Charsets.UTF_8)
            socket.outputStream.apply {
                write(("POST /completion HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/json\r\n" +
                    "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n").toByteArray(Charsets.US_ASCII))
                write(body); flush()
            }
            val input = socket.inputStream.buffered()
            val status = httpLine(input)
            check(status.startsWith("HTTP/1.1 200 ") || status.startsWith("HTTP/1.0 200 ")) {
                "Le moteur local est indisponible (${status.take(40)})."
            }
            val headers = mutableMapOf<String, String>()
            var headerBytes = 0
            while (true) {
                val line = httpLine(input)
                if (line.isEmpty()) break
                headerBytes += line.length
                check(headerBytes < 32_768)
                headers[line.substringBefore(':').lowercase()] = line.substringAfter(':').trim()
            }
            val reader = (if (headers["transfer-encoding"]?.lowercase() == "chunked") ChunkedBody(input) else input).bufferedReader()
            val output = StringBuilder()
            var stopped = false
            var received = 0
            while (true) {
                check(!request.canceled)
                val line = reader.readLine() ?: break
                received += line.length
                check(received <= 1_048_576) { "Réponse locale trop longue." }
                if (!line.startsWith("data: ")) continue
                val json = line.removePrefix("data: ")
                if (json == "[DONE]") { stopped = true; break }
                val data = JSONObject(json)
                check(!data.has("error")) { "La génération locale a échoué." }
                output.append(data.optString("content"))
                check(output.length <= 65_536)
                progress?.invoke(visibleStreamText(output.toString()))
                if (data.optBoolean("stop")) { stopped = true; break }
            }
            check(stopped) { "La réponse locale a été interrompue." }
            return visibleStreamText(output.toString()).takeIf { it.isNotBlank() } ?: error("Réponse locale vide.")
        } catch (failure: Exception) {
            release()
            throw failure
        } finally {
            socket.close()
            request.detach()
            synchronized(this) {
                if (process === running && running.isAlive) {
                    val version = ++epoch
                    eviction = timer.schedule({ synchronized(this) { if (epoch == version) release() } }, 45, TimeUnit.SECONDS)
                }
            }
        }
    }
}
