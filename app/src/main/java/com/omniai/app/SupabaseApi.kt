package com.omniai.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class HttpFailure(val status: Int, val code: String = "") : IOException("HTTP $status") {
    val retryable get() = status == 408 || status == 429 || status >= 500
}

internal data class HttpResponse(val status: Int, val text: String, val location: String?)

internal fun request(
    url: URL,
    method: String = "GET",
    body: JSONObject? = null,
    headers: Map<String, String> = emptyMap(),
    operation: AssistantOperation? = null,
    readTimeoutMs: Int = 20_000
): HttpResponse {
    require(url.protocol == "https")
    val connection = url.openConnection() as HttpURLConnection
    try {
        operation?.attachConnection(connection)
        check(operation?.canceled != true)
        connection.instanceFollowRedirects = false
        connection.requestMethod = method
        connection.connectTimeout = 12_000
        connection.readTimeout = readTimeoutMs
        connection.setRequestProperty("Accept", "application/json")
        for ((name, value) in headers) connection.setRequestProperty(name, value)
        if (body != null) {
            val bytes = body.toString().toByteArray(Charsets.UTF_8)
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }
        }
        val status = connection.responseCode
        val stream = when {
            status in 300..399 -> null
            status >= 400 -> connection.errorStream
            else -> connection.inputStream
        }
        val text = stream?.bufferedReader(Charsets.UTF_8)?.use { reader ->
            val result = StringBuilder()
            val buffer = CharArray(8192)
            var count = reader.read(buffer)
            while (count >= 0) {
                check(operation?.canceled != true)
                check(result.length + count <= 8_000_000) { "Réponse trop volumineuse." }
                result.append(buffer, 0, count)
                count = reader.read(buffer)
            }
            result.toString()
        }.orEmpty()
        return HttpResponse(status, text, connection.getHeaderField("Location"))
    } finally {
        operation?.detachConnection()
        connection.disconnect()
    }
}

internal class SupabaseApi {
    fun auth(path: String, method: String = "GET", body: JSONObject? = null, token: String? = null): JSONObject {
        val response = call("/auth/v1/$path", method, body, token)
        return if (response.isBlank()) JSONObject() else JSONObject(response)
    }

    fun assistant(token: String, prompt: JSONObject, operation: AssistantOperation): AssistantAnswer =
        AssistantAnswer.decode(JSONObject(call("/functions/v1/omniai-assistant", "POST", prompt, token, operation = operation)))

    fun media(token: String, body: JSONObject, task: AssistantOperation) =
        JSONObject(call("/functions/v1/media-studio", "POST", body, token, operation = task))

    fun photo(token: String, body: JSONObject, operation: AssistantOperation): PhotoGenerationResponse {
        val headers = mapOf("apikey" to PUBLISHABLE_KEY, "Authorization" to "Bearer $token")
        val response = request(URL(BASE + "/functions/v1/generate-photo"), "POST", body, headers,
            operation, readTimeoutMs = 75_000)
        val json = runCatching { JSONObject(response.text) }.getOrNull()
            ?: throw HttpFailure(response.status)
        if (!json.has("success") || (response.status !in 200..299 && json.optBoolean("success"))) throw HttpFailure(response.status)
        return PhotoGenerationClient.decode(json, body.optString("action") == "generate")
    }

    fun rows(table: CloudTable, token: String, owner: String, after: String?): JSONArray {
        val order = if (table == CloudTable.PREFERENCES) "" else "&order=id.asc"
        val cursor = if (after == null) "" else "&id=gt.$after"
        val cap = if (table == CloudTable.MESSAGES) 80 else 200
        return JSONArray(call("/rest/v1/${table.path}?user_id=eq.$owner&select=*&limit=$cap$order$cursor",
            token = token))
    }

    fun probe(table: CloudTable, token: String, owner: String) {
        call("/rest/v1/${table.path}?user_id=eq.$owner&select=user_id&limit=1", token = token)
    }

    fun push(row: LocalRow, token: String) {
        val table = row.table
        val owner = row.owner
        if (row.deleted) {
            call("/rest/v1/${table.path}?user_id=eq.$owner&id=eq.${row.id}", "DELETE", token = token)
        } else {
            val conflictKey = if (table == CloudTable.PREFERENCES) "user_id" else "id"
            val data = JSONObject(row.data.toString()).put("user_id", owner)
            if (table == CloudTable.PREFERENCES) {
                val changed = data.remove("local_changes") as? JSONArray
                if (changed != null) {
                    val fields = (0 until changed.length()).map { changed.getString(it) }.toSet() + "user_id"
                    data.keys().asSequence().toList().filterNot(fields::contains).forEach(data::remove)
                }
            }
            if (row.knownRemote && table != CloudTable.PREFERENCES) {
                data.remove("id")
                data.remove("user_id")
                data.remove("created_at")
                call("/rest/v1/${table.path}?user_id=eq.$owner&id=eq.${row.id}", "PATCH", data, token, "return=minimal")
            } else call("/rest/v1/${table.path}?on_conflict=$conflictKey", "POST", data, token,
                "resolution=merge-duplicates,return=minimal")
        }
    }

    private fun call(
        path: String,
        method: String = "GET",
        body: JSONObject? = null,
        token: String? = null,
        prefer: String? = null,
        operation: AssistantOperation? = null
    ): String {
        val headers = mutableMapOf("apikey" to PUBLISHABLE_KEY)
        if (token != null) headers["Authorization"] = "Bearer $token"
        if (prefer != null) headers["Prefer"] = prefer
        val result = request(URL(BASE + path), method, body, headers, operation)
        if (result.status !in 200..299) {
            val error = runCatching { JSONObject(result.text) }.getOrNull()
            throw HttpFailure(result.status, error?.optString("error_code")?.ifEmpty {
                error.optString("code")
            }.orEmpty())
        }
        return result.text
    }

    companion object {
        private const val BASE = "https://bjnhsfssdkggwpzpjewy.supabase.co"
        private const val PUBLISHABLE_KEY = "sb_publishable_GFcFvA-B9fZIgPBKAtnlqg_v-Wg5dRo"
    }
}

internal data class Session(val userId: String, val email: String, val access: String, val refresh: String, val expires: Long) {
    fun encode() = JSONObject().put("id", userId).put("email", email)
        .put("access", access).put("refresh", refresh).put("expires", expires)

    companion object {
        fun fromAuth(json: JSONObject): Session {
            val user = json.getJSONObject("user")
            check(user.optString("email_confirmed_at").let { it.isNotBlank() && it != "null" }) {
                "Confirme ton adresse email avant de te connecter."
            }
            return Session(
                checkedId(user.getString("id")), user.getString("email"), json.getString("access_token"),
                json.getString("refresh_token"), json.optLong("expires_at").takeIf { it > 0 }
                    ?: (System.currentTimeMillis() / 1000 + json.getLong("expires_in"))
            )
        }

        fun decode(json: JSONObject) = Session(checkedId(json.getString("id")), json.getString("email"),
            json.getString("access"), json.getString("refresh"), json.getLong("expires"))
    }
}

internal class SessionVault(context: Context) {
    private val preferences = context.getSharedPreferences("sessions", Context.MODE_PRIVATE)
    private val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun key(): SecretKey {
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build())
            generateKey()
        }
    }

    fun load(): JSONObject {
        val encoded = preferences.getString("encrypted", null) ?: return JSONObject()
        val bytes = Base64.decode(encoded, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        return JSONObject(String(cipher.doFinal(bytes.copyOfRange(12, bytes.size)), Charsets.UTF_8))
    }

    fun save(current: Session?, revocations: Collection<Session>) {
        val contents = JSONObject()
        if (current != null) contents.put("active", current.encode())
        contents.put("revocations", JSONArray(revocations.map { it.encode() }))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.iv + cipher.doFinal(contents.toString().toByteArray(Charsets.UTF_8))
        check(preferences.edit().putString("encrypted", Base64.encodeToString(encrypted, Base64.NO_WRAP)).commit()) {
            "Le stockage sécurisé de la session a échoué."
        }
    }

    companion object {
        private const val KEY_ALIAS = "omniai-session-v1"
    }
}
