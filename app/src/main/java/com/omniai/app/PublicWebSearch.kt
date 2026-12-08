package com.omniai.app

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

internal data class WebReference(val title: String, val excerpt: String, val url: String)

// Only send an explicitly requested public topic; never add memories, screen text or contacts.
internal fun publicSearchTopic(phrase: String): String? {
    val match = Regex("^(?:omniai[, ]+)?(?:recherche|cherche|trouve|verifie|vérifie)(?:\\s+sur (?:internet|le web|wikipédia|wikipedia))?\\s+(.+)$", RegexOption.IGNORE_CASE)
        .matchEntire(phrase.trim()) ?: return null
    return match.groupValues[1].trim().trimEnd('?').take(180).takeIf { it.isNotBlank() }
}

internal fun publicSearchAllowed(topic: String): Boolean {
    val normalized = VoiceCommands.normalize(topic)
    if (topic.contains('@') || Regex("\\d(?:[ .-]?\\d){7,}").containsMatchIn(topic) ||
        ScreenPrivacy.blocksText(topic)) return false
    // This initial provider is limited to general public knowledge, not personal or risky searches.
    return !Regex("\\b(?:arme|armes|fusil|pistolet|munition|munitions|couteau|explosif|bombe|drogue|drogues|cocaine|cannabis|alcool|tabac|vape|pari|paris sportifs|casino|pornographie|porno|suicide|automutilation|adresse personnelle|numero de telephone|acheter|fabriquer|contourner|pirater)\\b").containsMatchIn(normalized)
}

internal fun parsePublicReferences(body: String): List<WebReference> {
    val pages = JSONObject(body).optJSONObject("query")?.optJSONArray("pages") ?: return emptyList()
    val ranked = (0 until pages.length()).mapNotNull { pages.optJSONObject(it) }
        .sortedBy { it.optInt("index", Int.MAX_VALUE) }
    return ranked.mapNotNull { page ->
        val id = page.optLong("pageid", -1)
        val title = page.optString("title").trim()
        val excerpt = page.optString("extract").trim()
        if (id <= 0 || title.isBlank() || excerpt.isBlank() ||
            !publicSearchAllowed(title) || !publicSearchAllowed(excerpt)) null
        else WebReference(title.take(150), excerpt.take(650), "https://fr.wikipedia.org/?curid=$id")
    }.take(3)
}

internal object PublicWebSearch {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    fun lookup(topic: String, callback: (Result<List<WebReference>>) -> Unit): AssistantOperation {
        val request = AssistantOperation()
        worker.execute {
            val answer = runCatching {
                check(!request.canceled)
                require(publicSearchAllowed(topic)) { "Choisis un sujet de connaissance publique, sans données privées ni recherche à risque." }
                val encoded = URLEncoder.encode(topic, "UTF-8")
                val address = "https://fr.wikipedia.org/w/api.php?action=query&format=json&formatversion=2" +
                    "&generator=search&gsrnamespace=0&gsrlimit=3&gsrsearch=$encoded" +
                    "&prop=extracts&exintro=1&explaintext=1&exchars=750&exlimit=3"
                val connection = (URL(address).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 8_000
                    readTimeout = 12_000
                    setRequestProperty("User-Agent", "OMNIAI-Android/2.4 (https://github.com/gogitolen-commits/OMNIAI-ANDROID)")
                    setRequestProperty("Accept", "application/json")
                }
                request.attachConnection(connection)
                try {
                    check(!request.canceled)
                    check(connection.responseCode == 200) { "La source en ligne est indisponible." }
                    val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                        val out = StringBuilder()
                        val buffer = CharArray(4096)
                        while (true) {
                            check(!request.canceled)
                            val count = reader.read(buffer)
                            if (count < 0) break
                            check(out.length + count <= 128 * 1024)
                            out.append(buffer, 0, count)
                        }
                        out.toString()
                    }
                    parsePublicReferences(body)
                } finally {
                    request.detachConnection()
                    connection.disconnect()
                }
            }
            main.post { if (!request.canceled) callback(answer) }
        }
        return request
    }
}
