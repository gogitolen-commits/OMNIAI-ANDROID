package com.omniai.app

import android.text.Html
import android.content.Intent
import android.net.Uri
import android.os.Build
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

internal object KnowledgeSearch {
    private val prefix = Regex(
        "^(?:recherche|cherche) sur (?:internet|le web|wikip[ée]dia)\\s*:?\\s+(.+)$",
        RegexOption.IGNORE_CASE
    )

    fun query(message: String): String? = prefix.matchEntire(message.trim())?.groupValues?.get(1)?.trim()?.take(240)

    fun browserIntent(terms: String): Intent = Intent(Intent.ACTION_VIEW,
        Uri.Builder().scheme("https").authority("duckduckgo.com")
            .appendQueryParameter("q", terms.take(240)).appendQueryParameter("kp", "1").build())

    fun generalRequest(message: String) = !message.startsWith("recherche sur wikip", ignoreCase = true) &&
        !message.startsWith("cherche sur wikip", ignoreCase = true)

    fun search(terms: String, language: String, operation: AssistantOperation): String {
        val edition = language.takeIf { it in setOf("fr", "en", "es") } ?: "fr"
        val host = "https://$edition.wikipedia.org"
        val query = URLEncoder.encode(terms, "UTF-8")
        val url = URL("$host/w/api.php?action=query&list=search&srsearch=$query&srlimit=4&srnamespace=0&formatversion=2&format=json")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("User-Agent", "OMNIAI/1.6 (https://github.com/gogitolen-commits/OMNIAI-ANDROID)")
        }
        operation.attachConnection(connection)
        try {
            check(!operation.canceled)
            val status = connection.responseCode
            if (status != 200) throw HttpFailure(status)
            val data = connection.inputStream.bufferedReader(Charsets.UTF_8).use {
                val output = StringBuilder()
                val buffer = CharArray(2048)
                while (true) {
                    val count = it.read(buffer)
                    if (count < 0) break
                    check(!operation.canceled && output.length + count <= 65_536)
                    output.append(buffer, 0, count)
                }
                JSONObject(output.toString())
            }
            val rows = data.getJSONObject("query").getJSONArray("search")
            if (rows.length() == 0) return "Aucun article Wikipédia trouvé. Essaie avec d’autres mots-clés."
            return (0 until minOf(rows.length(), 4)).joinToString("\n\n") { i ->
                val row = rows.getJSONObject(i)
                val title = row.getString("title")
                val text = clean(row.optString("snippet"))
                "${i + 1}. $title\n$text\n$host/?curid=${row.getLong("pageid")}"
            }
        } finally {
            operation.detachConnection()
            connection.disconnect()
        }
    }

    @Suppress("DEPRECATION")
    private fun clean(html: String): String {
        val plain = if (Build.VERSION.SDK_INT >= 24) Html.fromHtml(html, Html.FROM_HTML_MODE_COMPACT)
            else Html.fromHtml(html)
        return plain.toString().replace(Regex("\\s+"), " ").trim().take(350)
    }
}
