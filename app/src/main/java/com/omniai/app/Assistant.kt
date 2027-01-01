package com.omniai.app

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URL
import java.text.Normalizer
import java.util.Locale

internal object ScriptClient {
    const val DEFAULT_ENDPOINT = "https://script.google.com/macros/s/AKfycbwNs4rbdFZdJnJ11HyTm_RWU7EGI8m32FkeuZ7vfJxOatzoaaJd4T9VbLudncomjk1a4Q/exec"
    private const val GOOGLE_SCRIPT = "script.google.com"
    private const val GOOGLE_CONTENT = "script.googleusercontent.com"

    fun deployment(input: String): URL {
        val url = runCatching { URL(input.trim()) }.getOrNull()
        require(url != null && secureHost(url, GOOGLE_SCRIPT) &&
            Regex("^/macros/s/[A-Za-z0-9_-]+/exec$").matches(url.path) &&
            url.query == null && url.ref == null) {
            "Utilise l’URL de déploiement HTTPS Google Apps Script qui se termine par /exec."
        }
        return url
    }

    fun answer(endpoint: URL, message: String, prior: List<LocalRow>, memories: List<LocalRow>, language: String,
               operation: AssistantOperation): String {
        val history = JSONArray(prior.takeLast(12).map {
            JSONObject().put("role", it.data.getString("role")).put("content", it.data.getString("content").take(2000))
        })
        val context = JSONArray(memories.map { it.data.getString("content").take(800) })
        val payload = JSONObject().put("message", message).put("prompt", message)
            .put("history", history).put("memories", context).put("language", language)
        return readAnswer(exchange(endpoint, payload) { url, method, body ->
            request(url, method, body, operation = operation)
        }.text)
    }

    fun diagnose(endpoint: URL): String {
        val payload = JSONObject().put("mode", "diagnostic").put("message", "Test de connexion OMNIAI")
            .put("prompt", "Test de connexion OMNIAI").put("history", JSONArray()).put("memories", JSONArray())
        return listOf("GET" to null, "POST JSON" to payload).joinToString("\n") { (method, body) ->
            val outcome = runCatching {
                val response = exchange(endpoint, body)
                val data = parseJson(response.text)
                val service = data?.optString("service")?.takeIf { it.isNotBlank() }
                val status = data?.optString("status")?.takeIf { it.isNotBlank() }
                if (service != null && status != null) {
                    require(status.equals("ok", ignoreCase = true)) {
                        "Le service $service signale le statut $status."
                    }
                    "HTTP ${response.status} · $service · $status"
                } else {
                    readAnswer(response.text)
                    "HTTP ${response.status} · réponse reçue"
                }
            }
            "$method · ${outcome.getOrElse(::scriptError)}"
        }
    }

    internal fun exchange(
        endpoint: URL,
        payload: JSONObject?,
        transport: (URL, String, JSONObject?) -> HttpResponse = { url, method, body -> request(url, method, body) }
    ): HttpResponse {
        var url = endpoint
        var method = if (payload == null) "GET" else "POST"
        repeat(5) {
            val response = transport(url, method, payload.takeIf { method == "POST" })
            if (response.status in setOf(301, 302, 303, 307, 308)) {
                val redirect = response.location?.let { URL(url, it) }
                    ?: throw ScriptFailure("HTTP ${response.status} · redirection sans destination.")
                if (secureHost(redirect, "accounts.google.com")) {
                    throw ScriptFailure("HTTP ${response.status} · Google demande une connexion. Vérifie l’accès dans Chrome.")
                }
                method = redirectMethod(method, response.status, redirect)
                url = redirect
            } else {
                when (response.status) {
                    401 -> throw ScriptFailure("HTTP 401 · Google exige une authentification pour ce déploiement.")
                    403 -> throw ScriptFailure("HTTP 403 · Google refuse l’accès à ce déploiement.")
                    in 200..299 -> return response
                    else -> {
                        val detail = runCatching { serverError(parseJson(response.text)) }.getOrNull()
                        throw ScriptFailure(listOfNotNull("HTTP ${response.status}", detail).joinToString(" · "))
                    }
                }
            }
        }
        throw ScriptFailure("Trop de redirections Apps Script.")
    }

    fun redirectMethod(method: String, status: Int, url: URL): String {
        if (status in setOf(301, 302, 303) || method == "GET") {
            check(secureHost(url, GOOGLE_CONTENT) || secureHost(url, GOOGLE_SCRIPT)) {
                "Redirection Apps Script hors des domaines autorisés."
            }
            return "GET"
        }
        check(secureHost(url, GOOGLE_SCRIPT)) { "Le script a redirigé une requête contenant des données." }
        return method
    }

    fun readAnswer(text: String): String {
        val body = text.trim()
        check(body.isNotBlank()) { "Le script a renvoyé une réponse vide." }
        check(!body.startsWith("<")) {
            "Apps Script a renvoyé une page HTML. Vérifie l’URL /exec, l’accès et la réponse de doPost."
        }
        val json = parseJson(body) ?: return body
        serverError(json)?.let { throw ScriptFailure(it) }
        if (json.optString("mode") == "diagnostic" && json.optString("status") == "ok") {
            return "Le serveur OMNIAI a répondu en mode diagnostic."
        }
        return sequenceOf("reply", "text", "response", "answer", "result", "output")
            .mapNotNull { json.opt(it) as? String }.firstOrNull { it.isNotBlank() }
            ?: error("Le JSON Apps Script doit contenir le texte de la réponse.")
    }

    private fun parseJson(body: String): JSONObject? {
        val value = body.trim()
        if (!value.startsWith("{")) return null
        return runCatching { JSONObject(value) }.getOrElse { error("Apps Script a renvoyé du JSON invalide.") }
    }

    private fun serverError(data: JSONObject?): String? {
        if (data == null || (!data.has("error") && data.optBoolean("ok", true))) return null
        return (data.optJSONObject("error")?.optString("message")
            ?: (data.opt("error") as? String) ?: data.optString("message"))
            .trim().take(200).ifBlank { "Le script a signalé une erreur." }
    }

    private fun secureHost(url: URL, host: String) = url.protocol == "https" &&
        url.host.equals(host, ignoreCase = true) && url.userInfo == null && url.port in listOf(-1, 443)
}

internal class ScriptFailure(message: String) : IOException(message)

internal fun scriptError(error: Throwable) = when (error) {
    is ScriptFailure -> error.message ?: "Échec Apps Script."
    is java.net.UnknownHostException -> "DNS · le nom du serveur Apps Script ne peut pas être résolu."
    is java.net.SocketTimeoutException -> "Délai dépassé pendant la connexion ou la lecture de la réponse."
    is javax.net.ssl.SSLHandshakeException -> "TLS · échec de la vérification du certificat HTTPS."
    is javax.net.ssl.SSLException -> "TLS · la connexion HTTPS a échoué."
    is java.net.ConnectException -> "Connexion refusée ou serveur inaccessible."
    is java.net.NoRouteToHostException -> "Aucune route réseau vers Apps Script."
    is IOException -> "Erreur réseau Apps Script (${error.javaClass.simpleName})."
    else -> errorText(error)
}

internal object MemoryRecall {
    private val recallWords = Regex("[\\p{L}\\p{N}]+")
    private val instruction = Regex(
        "^(?:souviens[ -]toi\\s+(?:que\\s+|de\\s+)?|retiens\\s+(?:que\\s+)?|mémorise\\s+(?:que\\s+)?)(.+)$",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    )
    private val commonWords = setOf(
        "avec", "dans", "cette", "quel", "quelle", "quels", "quelles", "sont", "pour", "peux", "peut", "quoi",
        "mon", "mes", "moi", "une", "des", "les", "est", "sur", "aux", "que", "qui", "bon", "and", "the", "what"
    )

    fun explicitMemory(message: String): String? = instruction.matchEntire(message.trim())
        ?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }

    fun category(content: String): String {
        val normalized = normalize(content)
        return when {
            Regex("\\b(prefer|favori|aime|favorite)").containsMatchIn(normalized) -> "preference"
            Regex("\\b(projet|project|developp)").containsMatchIn(normalized) -> "project"
            else -> "fact"
        }
    }

    fun fingerprint(content: String) = recallWords.findAll(normalize(content)).joinToString(" ") { it.value }

    fun duplicate(content: String, memories: List<LocalRow>, excluding: String? = null): Boolean {
        val key = fingerprint(content)
        return key.isNotEmpty() && memories.any { !it.deleted && it.id != excluding && fingerprint(it.data.optString("content")) == key }
    }

    fun relevant(question: String, memories: List<LocalRow>, previousQuestion: String = ""): List<LocalRow> {
        val wanted = words(memoryQuery(question, previousQuestion))
        if (wanted.isEmpty()) return emptyList()
        val candidates = memories.filterNot { it.deleted }.distinctBy { fingerprint(it.data.optString("content")) }
            .map { it to words(it.data.optString("content")) }
        val frequency = candidates.flatMap { it.second }.groupingBy { it }.eachCount()
        val queryPhrases = fingerprint(question).split(" ").zipWithNext()
            .filter { (a, b) -> a.length >= 3 && b.length >= 3 && a !in commonWords && b !in commonWords }
            .map { (a, b) -> " $a $b " }
        return candidates.mapNotNull { (row, terms) ->
            val matches = wanted.intersect(terms)
            if (matches.isEmpty()) null else {
                val content = " " + fingerprint(row.data.optString("content")) + " "
                val phraseBonus = queryPhrases.count(content::contains).coerceAtMost(3) * 0.5
                row to (matches.sumOf { 1.0 / (frequency[it] ?: 1) } *
                    (1.0 + matches.size.toDouble() / wanted.size) + phraseBonus)
            }
        }.sortedWith(compareByDescending<Pair<LocalRow, Double>> { it.second }
            .thenByDescending { it.first.data.optString("created_at") }).take(4).map { it.first }
    }

    private fun normalize(text: String) = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "")

    private fun words(text: String) = recallWords.findAll(normalize(text)).map { it.value }
        .filter { it.length >= 3 && it !in commonWords }
        .map { when {
            it.startsWith("prefer") || it.startsWith("favori") -> "prefer"
            it.length > 4 && it.endsWith("s") -> it.dropLast(1)
            else -> it
        } }.toSet()
}

internal fun assistantPayload(message: String, history: List<LocalRow>, memories: List<LocalRow>, language: String) =
    JSONObject().put("message", message.take(12_000))
        .put("history", JSONArray(history.takeLast(8).map {
            JSONObject().put("role", it.data.getString("role")).put("content", it.data.getString("content").take(1200))
        }))
        .put("memories", JSONArray(memories.map { it.data.getString("content").take(600) }))
        .put("language", language)

internal data class AssistantAnswer(val reply: String, val mode: String, val limitation: String? = null, val ara: Boolean = false) {
    companion object {
        fun decode(response: JSONObject): AssistantAnswer {
            val reply = response.getString("reply")
            check(reply.isNotBlank()) { "L’assistant Supabase a renvoyé une réponse vide." }
            return AssistantAnswer(reply, response.optString("mode"),
                response.optString("limitation").takeIf { it.isNotBlank() && !response.isNull("limitation") },
                response.optString("mode") == "model" && response.optString("engine") == "omniai-qwen4-ara")
        }
    }
}

private val greeting = Regex("(?:salut|bonjour|bonsoir|coucou|hello|hola|hey|hi|yo)(?: omniai)?")
private val checkIn = Regex("(?:et toi |(?:salut|bonjour|coucou|hello|hola|hey|hi|yo) )?" +
    "(?:ca va(?: bien)?|tu vas bien|est ce que tu vas bien|comment (?:ca va|vas tu|tu vas)|" +
    "how (?:are you|is it going)|como (?:estas|estas tu|va todo)|que tal)")
private val acknowledgment = Regex("(?:oui|ok(?:ay)?|d accord|compris|ca marche|entendu|parfait|vale|de acuerdo|got it)")
private val thanks = Regex("(?:merci(?: beaucoup)?|thanks(?: a lot)?|thank you|gracias(?: por todo)?|muchas gracias)")
private val farewell = Regex("(?:au revoir|a bientot|bonne nuit|bye|see you|adios|hasta luego)")
private val androidTopic = Regex("\\b(android|wi fi|wifi|bluetooth|routines?|rutinas?|reglages)\\b")
private val helpTopic = Regex("\\b(peux tu faire|que sais tu faire|aide(?: moi)?|aider|what can you do|help|ayuda|que puedes hacer)\\b")

internal fun localAssistantReply(message: String, memories: List<String>, language: String): String? {
    val text = VoiceCommands.normalize(message)
    if (language == "pt" || language == "ar") return extraTextReply(text, memories, language)
    fun reply(fr: String, en: String, es: String) = when (language) {
        "en" -> en
        "es" -> es
        else -> fr
    }
    when {
        checkIn.matches(text) -> return reply("Ça va, merci ! Et toi ?", "Doing well, thanks! How about you?", "¡Bien, gracias! ¿Y tú?")
        greeting.matches(text) -> return reply("Salut ! Comment je peux t’aider ?", "Hi! How can I help?", "¡Hola! ¿En qué puedo ayudarte?")
        acknowledgment.matches(text) -> return reply("D’accord. Je suis là si tu as besoin d’autre chose.", "Got it. I’m here if you need anything else.", "De acuerdo. Aquí estoy si necesitas algo más.")
        thanks.matches(text) -> return reply("Avec plaisir !", "You’re welcome!", "¡De nada!")
        farewell.matches(text) -> return reply("À bientôt !", "See you!", "¡Hasta luego!")
        text in setOf("oh", "allo", "repond", "reponds", "tu es la") ->
            return reply("Je suis là. Dis-moi ce que tu veux savoir.", "I’m here. What would you like to know?", "Estoy aquí. ¿Qué te gustaría saber?")
    }
    if (memories.isNotEmpty()) {
        val title = reply("Souvenirs pertinents", "Matching saved memories", "Recuerdos relacionados")
        return (listOf(title) + memories.map { "• $it" }).joinToString("\n")
    }
    if (androidTopic.containsMatchIn(text)) {
        return reply("Ouvre l’onglet Android pour accéder aux réglages, aux routines et aux commandes vocales.",
            "Open the Android tab for shortcuts, routines, and voice commands.",
            "Abre la pestaña Android para acceder a los ajustes, rutinas y comandos de voz.")
    }
    if (helpTopic.containsMatchIn(text)) {
        return reply("Je peux retrouver tes souvenirs et t’aider à utiliser les raccourcis Android.",
            "I can look up your memories and help you use Android shortcuts.",
            "Puedo buscar tus recuerdos y ayudarte con los accesos directos de Android.")
    }
    return null
}
