package com.omniai.app

import org.json.JSONObject
import org.json.JSONArray
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource

internal fun parseEuropePmc(body: String): List<WebReference> {
    val results = JSONObject(body).optJSONObject("resultList")?.optJSONArray("result") ?: return emptyList()
    return (0 until results.length()).mapNotNull { i ->
        val item = results.optJSONObject(i) ?: return@mapNotNull null
        val source = item.optString("source")
        val id = item.optString("id")
        if (source !in setOf("MED", "PMC") || !Regex("(?:PMC)?[0-9]+").matches(id)) return@mapNotNull null
        val title = item.optString("title")
        val year = item.optString("pubYear").takeIf { Regex("[0-9]{4}").matches(it) }.orEmpty()
        val journal = item.optString("journalTitle")
        reference(title, "Référence scientifique · $journal · $year. Vérifier le contenu de la publication.",
            "https://europepmc.org/article/$source/$id", "Europe PMC")
    }.take(3)
}

internal fun parseNasa(body: String): List<WebReference> {
    val items = JSONObject(body).optJSONObject("collection")?.optJSONArray("items") ?: return emptyList()
    return (0 until items.length()).mapNotNull { i ->
        val item = items.optJSONObject(i)?.optJSONArray("data")?.optJSONObject(0) ?: return@mapNotNull null
        val id = item.optString("nasa_id")
        if (!Regex("[A-Za-z0-9_-]{1,100}").matches(id)) return@mapNotNull null
        val title = item.optString("title")
        val date = item.optString("date_created").take(4).takeIf { Regex("[0-9]{4}").matches(it) }.orEmpty()
        reference(title, "Archive scientifique NASA · $date. " + item.optString("description").take(350),
            "https://images.nasa.gov/details/$id", "NASA")
    }.take(3)
}

internal fun parseUnNews(body: String): List<WebReference> {
    require(body.length <= 256 * 1024)
    // Fail closed rather than allow DTDs, external entities or external schemas.
    require(!body.contains("<!DOCTYPE", true) && !body.contains("<!ENTITY", true))
    val factory = DocumentBuilderFactory.newInstance()
    factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
    factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
    factory.isExpandEntityReferences = false
    val builder = factory.newDocumentBuilder()
    builder.setEntityResolver { _, _ -> InputSource(StringReader("")) }
    val items = builder.parse(InputSource(StringReader(body))).getElementsByTagName("item")
    return (0 until minOf(items.length, 30)).mapNotNull { i ->
        val item = items.item(i) as? org.w3c.dom.Element ?: return@mapNotNull null
        fun field(name: String): String = item.getElementsByTagName(name).item(0)?.textContent.orEmpty().trim()
        val url = field("link")
        val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return@mapNotNull null
        if (uri.scheme != "https" || uri.host != "news.un.org" || uri.userInfo != null || !uri.path.orEmpty().startsWith("/fr/")) return@mapNotNull null
        // Only headlines and publication dates; do not reproduce article text.
        val date = field("pubDate").take(60)
        reference(field("title"), "Titre publié par ONU Info · $date", url, "ONU Info")
    }.take(3)
}

internal fun parseLeagueTable(body: String, season: Int): List<WebReference> {
    val items = JSONArray(body)
    val rows = (0 until minOf(items.length(), 18)).mapNotNull { i ->
        val item = items.optJSONObject(i) ?: return@mapNotNull null
        val name = item.optString("teamName")
        val points = item.optInt("points", -1)
        if (name.isBlank() || points < 0 || !publicSearchAllowed(name)) null
        else name to points
    }
    if (rows.isEmpty()) return emptyList()
    val top = rows.take(5).mapIndexed { index, (name, points) -> "${index + 1}. $name : $points pts" }.joinToString("; ")
    return listOfNotNull(reference("Bundesliga · Saison $season à ${season + 1}", top,
        "https://api.openligadb.de/getbltable/bl1/$season", "OpenLigaDB"))
}
