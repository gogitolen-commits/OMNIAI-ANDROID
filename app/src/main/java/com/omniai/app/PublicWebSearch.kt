package com.omniai.app

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

internal data class WebReference(val title: String, val excerpt: String, val url: String, val provider: String = "Wikipédia")

// Only send an explicitly requested public topic; never add memories, screen text or contacts.
internal fun publicSearchTopic(phrase: String): String? {
    val match = Regex("^(?:omniai[, ]+)?(?:recherche|cherche|trouve|verifie|vérifie)(?:\\s+sur (?:internet|le web|wikipédia|wikipedia))?\\s+(.+)$", RegexOption.IGNORE_CASE)
        .matchEntire(phrase.trim()) ?: return null
    return match.groupValues[1].trim().trimEnd('?').take(180).takeIf { it.isNotBlank() }
}

internal fun publicSearchAllowed(topic: String, publicEvidence: Boolean = false): Boolean {
    val normalized = VoiceCommands.normalize(topic)
    if (topic.contains('@') || (!publicEvidence && Regex("\\d(?:[ .-]?\\d){7,}").containsMatchIn(topic)) ||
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
            !publicSearchAllowed(title, publicEvidence = true) || !publicSearchAllowed(excerpt, publicEvidence = true)) null
        else WebReference(title.take(150), excerpt.take(650), "https://fr.wikipedia.org/?curid=$id")
    }.take(3)
}

internal enum class PublicSource { WIKIPEDIA, WIKIDATA, WEATHER, SCIENCE, ECONOMY, BOOKS, EUROPE_PMC, NASA, NEWS, FOOTBALL, BIODIVERSITY, EARTHQUAKES }

internal data class PublicQuery(val source: PublicSource, val term: String, val indicator: String = "")

internal fun routePublicQuery(topic: String): PublicQuery {
    val clean = topic.trim()
    val norm = VoiceCommands.normalize(clean)
    if (norm in setOf("seismes recents", "derniers seismes")) return PublicQuery(PublicSource.EARTHQUAKES, "séismes")
    Regex("^(?:GBIF|espèce|espece) +(.+)$", RegexOption.IGNORE_CASE).matchEntire(clean)?.let {
        return PublicQuery(PublicSource.BIODIVERSITY, it.groupValues[1])
    }
    if (norm == "actualites" || norm == "actualites onu" || norm == "dernieres actualites" || norm == "actualites du jour")
        return PublicQuery(PublicSource.NEWS, "ONU")
    if (norm == "classement bundesliga" || norm == "classement de la bundesliga")
        return PublicQuery(PublicSource.FOOTBALL, "bl1")
    val pmc = Regex("^(?:Europe PMC|publications en biologie)(?: sur)? +(.+)$", RegexOption.IGNORE_CASE).matchEntire(clean)
    if (pmc != null) return PublicQuery(PublicSource.EUROPE_PMC, pmc.groupValues[1].trim())
    val nasa = Regex("^(?:NASA|images NASA|archives NASA|vidéos NASA)(?: sur)? +(.+)$", RegexOption.IGNORE_CASE).matchEntire(clean)
    if (nasa != null) return PublicQuery(PublicSource.NASA, nasa.groupValues[1].trim(), if (norm.startsWith("videos nasa")) "video" else "image")
    val weather = Regex("^(?:la )?(?:météo|meteo|température|temperature|prévisions météo)(?:\\s+(?:actuelle|aujourd'hui))?\\s+(?:à|a|de|pour|au|en)\\s+(.+)$", RegexOption.IGNORE_CASE).matchEntire(clean)
    if (weather != null) return PublicQuery(PublicSource.WEATHER, weather.groupValues[1].trim())
    val science = Regex("^(?:articles scientifiques|publications scientifiques|études scientifiques|etudes scientifiques)(?:\\s+sur)?\\s+(.+)$", RegexOption.IGNORE_CASE).matchEntire(clean)
    if (science != null) return PublicQuery(PublicSource.SCIENCE, science.groupValues[1].trim())
    val books = Regex("^(?:livres|ouvrages)(?:\\s+sur)?\\s+(.+)$", RegexOption.IGNORE_CASE).matchEntire(clean)
    if (books != null) return PublicQuery(PublicSource.BOOKS, books.groupValues[1].trim())
    val economy = Regex("^(?:le |la )?(population|pib)\\s+(?:du|de la|de|des|d['’])\\s*(.+)$", RegexOption.IGNORE_CASE).matchEntire(clean)
    if (economy != null) return PublicQuery(PublicSource.ECONOMY, economy.groupValues[2].trim(),
        if (economy.groupValues[1].equals("pib", true)) "NY.GDP.MKTP.CD" else "SP.POP.TOTL")
    if (clean.startsWith("Wikidata ", true)) return PublicQuery(PublicSource.WIKIDATA, clean.substringAfter(' ').trim())
    return PublicQuery(PublicSource.WIKIPEDIA, clean)
}

private fun enc(value: String) = URLEncoder.encode(value, "UTF-8")
private fun plain(value: String) = value.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim()
internal fun reference(title: String, excerpt: String, url: String, provider: String): WebReference? {
    if (title.isBlank() || excerpt.isBlank() || !publicSearchAllowed(title, publicEvidence = true) || !publicSearchAllowed(excerpt, publicEvidence = true)) return null
    return WebReference(title.take(150), excerpt.take(650), url, provider)
}

internal fun parseWikidata(body: String): List<WebReference> {
    val items = JSONObject(body).optJSONArray("search") ?: return emptyList()
    return (0 until items.length()).mapNotNull { i ->
        val item = items.optJSONObject(i) ?: return@mapNotNull null
        val id = item.optString("id")
        if (!Regex("Q[0-9]+").matches(id)) return@mapNotNull null
        reference(item.optString("label"), item.optString("description"), "https://www.wikidata.org/wiki/$id", "Wikidata")
    }.take(3)
}

internal fun parseScience(body: String): List<WebReference> {
    val items = JSONObject(body).optJSONObject("message")?.optJSONArray("items") ?: return emptyList()
    return (0 until items.length()).mapNotNull { i ->
        val item = items.optJSONObject(i) ?: return@mapNotNull null
        val doi = item.optString("DOI")
        if (!Regex("10\\.[0-9]{4,9}/[A-Za-z0-9._;()/:-]+").matches(doi)) return@mapNotNull null
        val title = plain(item.optJSONArray("title")?.optString(0).orEmpty())
        val year = item.optJSONObject("published")?.optJSONArray("date-parts")?.optJSONArray(0)?.optInt(0, 0) ?: 0
        val journal = plain(item.optJSONArray("container-title")?.optString(0).orEmpty())
        reference(title, "Publication" + (if (year > 0) " ($year)" else "") + ". " + journal + ". DOI : " + doi,
            "https://doi.org/$doi", "Crossref")
    }.take(3)
}

internal fun parseBooks(body: String): List<WebReference> {
    val items = JSONObject(body).optJSONArray("docs") ?: return emptyList()
    return (0 until items.length()).mapNotNull { i ->
        val item = items.optJSONObject(i) ?: return@mapNotNull null
        val key = item.optString("key")
        if (!Regex("/works/OL[0-9]+W").matches(key)) return@mapNotNull null
        val title = item.optString("title")
        val author = item.optJSONArray("author_name")?.optString(0).orEmpty()
        val year = item.optInt("first_publish_year", 0)
        reference(title, "Ouvrage" + (if (author.isNotBlank()) " de $author" else "") + (if (year > 0) ", première publication : $year." else "."),
            "https://openlibrary.org$key", "Open Library")
    }.take(3)
}

internal object PublicWebSearch {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private fun get(address: String, request: AssistantOperation, accept: String = "application/json"): String {
        check(!request.canceled)
        val connection = (URL(address).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 7_000
            readTimeout = 10_000
            setRequestProperty("User-Agent", "OMNIAI-Android/2.6 (https://github.com/gogitolen-commits/OMNIAI-ANDROID)")
            setRequestProperty("Accept", accept)
        }
        request.attachConnection(connection)
        try {
            check(!request.canceled)
            check(connection.responseCode == 200) { "Source ${URL(address).host} : HTTP ${connection.responseCode}." }
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val out = StringBuilder()
                val buffer = CharArray(4096)
                while (true) {
                    check(!request.canceled)
                    val count = reader.read(buffer)
                    if (count < 0) break
                    check(out.length + count <= 256 * 1024)
                    out.append(buffer, 0, count)
                }
                out.toString()
            }
        } finally {
            request.detachConnection()
            connection.disconnect()
        }
    }

    private fun wikipedia(term: String, request: AssistantOperation) = parsePublicReferences(get(
        "https://fr.wikipedia.org/w/api.php?action=query&format=json&formatversion=2" +
            "&generator=search&gsrnamespace=0&gsrlimit=3&gsrsearch=${enc(term)}" +
            "&prop=extracts&exintro=1&explaintext=1&exchars=750&exlimit=3", request))

    private fun wikidata(term: String, request: AssistantOperation) = parseWikidata(get(
        "https://www.wikidata.org/w/api.php?action=wbsearchentities&format=json&language=fr&uselang=fr&limit=3&search=${enc(term)}", request))

    private fun weather(term: String, request: AssistantOperation): List<WebReference> {
        val locations = JSONObject(get("https://geocoding-api.open-meteo.com/v1/search?count=5&language=fr&format=json&name=${enc(term)}", request))
            .optJSONArray("results") ?: return emptyList()
        // Never silently choose between several different cities with the same name.
        val matches = (0 until locations.length()).mapNotNull { locations.optJSONObject(it) }
        val exact = matches.filter { VoiceCommands.normalize(it.optString("name")) == VoiceCommands.normalize(term) }
        val place = (if (exact.isNotEmpty()) exact else matches).singleOrNull()
            ?: error("Lieu ambigu : précise la ville.")
        val lat = place.optDouble("latitude")
        val lon = place.optDouble("longitude")
        require(lat.isFinite() && lat in -90.0..90.0 && lon.isFinite() && lon in -180.0..180.0)
        val data = JSONObject(get("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,relative_humidity_2m,wind_speed_10m&timezone=auto", request))
        val current = data.optJSONObject("current") ?: return emptyList()
        val temp = current.optDouble("temperature_2m")
        val humidity = current.optDouble("relative_humidity_2m")
        val wind = current.optDouble("wind_speed_10m")
        if (!listOf(temp, humidity, wind).all { it.isFinite() }) return emptyList()
        val title = place.optString("name") + ", " + place.optString("country")
        val time = current.optString("time")
        val excerpt = "Estimation météo à $time (heure locale) : $temp °C, humidité $humidity %, vent $wind km/h."
        // Coordinates come from public city search, never from device location.
        return listOfNotNull(reference(title, excerpt, "https://open-meteo.com/", "Open-Meteo"))
    }

    private fun economy(query: PublicQuery, request: AssistantOperation): List<WebReference> {
        val term = VoiceCommands.normalize(query.term)
        val countries = mapOf("gabon" to "GA", "france" to "FR", "cameroun" to "CM", "senegal" to "SN",
            "tchad" to "TD", "congo" to "CG", "guinee equatoriale" to "GQ", "cote d ivoire" to "CI",
            "canada" to "CA", "etats unis" to "US", "chine" to "CN")
        val code = countries[term] ?: query.term.uppercase(java.util.Locale.ROOT).takeIf { Regex("[A-Z]{2}").matches(it) }
            ?: error("Indique un pays reconnu ou son code ISO à deux lettres.")
        val array = org.json.JSONArray(get("https://api.worldbank.org/v2/country/$code/indicator/${query.indicator}?format=json&mrnev=1&per_page=1", request))
        val item = array.optJSONArray(1)?.optJSONObject(0) ?: return emptyList()
        val value = item.optDouble("value")
        if (!value.isFinite()) return emptyList()
        val formatted = java.text.NumberFormat.getNumberInstance(java.util.Locale.FRANCE).apply { maximumFractionDigits = 0 }.format(value)
        val name = item.optJSONObject("country")?.optString("value").orEmpty()
        val label = if (query.indicator == "SP.POP.TOTL") "Population" else "PIB nominal en dollars américains"
        return listOfNotNull(reference("$label · $name", "$label : $formatted (année ${item.optString("date")}).",
            "https://data.worldbank.org/indicator/${query.indicator}?locations=$code", "Banque mondiale"))
    }

    fun lookup(topic: String, callback: (Result<List<WebReference>>) -> Unit): AssistantOperation {
        val request = AssistantOperation()
        worker.execute {
            val answer = runCatching {
                require(publicSearchAllowed(topic)) { "Choisis un sujet public sans données privées." }
                val query = routePublicQuery(topic)
                require(publicSearchAllowed(query.term))
                fetch(query, request)
            }
            main.post { if (!request.canceled) callback(answer) }
        }
        return request
    }
    private fun fetch(query: PublicQuery, request: AssistantOperation): List<WebReference> {
        return when (query.source) {
                    PublicSource.BIODIVERSITY -> parseGbif(get("https://api.gbif.org/v1/species/match?name=${enc(query.term)}", request))
                    PublicSource.EARTHQUAKES -> parseEarthquakes(get("https://earthquake.usgs.gov/earthquakes/feed/v1.0/summary/2.5_day.geojson", request))
                    PublicSource.EUROPE_PMC -> parseEuropePmc(get("https://www.ebi.ac.uk/europepmc/webservices/rest/search?format=json&pageSize=3&resultType=lite&query=${enc(query.term)}", request))
                    PublicSource.NASA -> parseNasa(get("https://images-api.nasa.gov/search?media_type=${if (query.indicator == "video") "video" else "image"}&page_size=5&q=${enc(query.term)}", request))
                    PublicSource.NEWS -> parseUnNews(get("https://news.un.org/feed/subscribe/fr/news/all/rss.xml", request, "application/rss+xml, application/xml"))
                    PublicSource.FOOTBALL -> {
                        val calendar = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("Europe/Berlin"))
                        val season = calendar.get(java.util.Calendar.YEAR) - if (calendar.get(java.util.Calendar.MONTH) < 6) 1 else 0
                        parseLeagueTable(get("https://api.openligadb.de/getbltable/bl1/$season", request), season)
                    }
                    PublicSource.WEATHER -> weather(query.term, request)
                    PublicSource.ECONOMY -> economy(query, request)
                    PublicSource.WIKIDATA -> wikidata(query.term, request)
                    PublicSource.SCIENCE -> parseScience(get("https://api.crossref.org/works?rows=3&select=DOI,title,published,container-title&query.bibliographic=${enc(query.term)}", request))
                    PublicSource.BOOKS -> parseBooks(get("https://openlibrary.org/search.json?limit=3&fields=key,title,author_name,first_publish_year&q=${enc(query.term)}", request))
                    PublicSource.WIKIPEDIA -> wikipedia(query.term, request)
                }
    }

    fun compare(topic: String, callback: (Result<WebSearchReport>) -> Unit): AssistantOperation {
        val request = AssistantOperation()
        worker.execute {
            val result = runCatching {
                require(publicSearchAllowed(topic)) { "Choisis un sujet public sans données privées." }
                val sources = mutableListOf<WebReference>()
                val failures = mutableListOf<String>()
                for (query in publicSourcePlan(routePublicQuery(topic))) {
                    check(!request.canceled)
                    runCatching { fetch(query, request) }.onSuccess { sources.addAll(it.take(2)) }
                        .onFailure { failures.add("${query.source} : ${it.message?.take(120) ?: "indisponible"}") }
                }
                WebSearchReport(sources.distinctBy { it.url }.take(6), failures)
            }
            main.post { if (!request.canceled) callback(result) }
        }
        return request
    }

}
