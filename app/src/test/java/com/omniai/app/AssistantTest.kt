package com.omniai.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URL

class AssistantTest {
    private val endpoint = ScriptClient.deployment("https://script.google.com/macros/s/deployment/exec")

    @Test fun contentServiceRedirectReadsWithGet() {
        val methods = mutableListOf<String>()
        val response = ScriptClient.exchange(endpoint, JSONObject().put("message", "bonjour")) { url, method, body ->
            methods.add(method)
            if (url == endpoint) {
                assertEquals("bonjour", body?.getString("message"))
                HttpResponse(302, "", "https://script.googleusercontent.com/macros/echo?user_content_key=test")
            } else {
                assertNull(body)
                HttpResponse(200, """{"service":"OMNIAI","status":"ok","mode":"diagnostic"}""", null)
            }
        }
        assertEquals(listOf("POST", "GET"), methods)
        assertTrue(ScriptClient.readAnswer(response.text).contains("diagnostic"))
    }

    @Test fun authErrorsKeepGoogleHttpStatus() {
        val redirect = assertThrows(ScriptFailure::class.java) {
            ScriptClient.exchange(endpoint, null) { _, _, _ ->
                HttpResponse(302, "", "https://accounts.google.com/ServiceLogin")
            }
        }
        assertTrue(scriptError(redirect).contains("HTTP 302"))
        val unauthorized = assertThrows(ScriptFailure::class.java) {
            ScriptClient.exchange(endpoint, JSONObject()) { _, _, _ -> HttpResponse(401, "<html>", null) }
        }
        assertTrue(scriptError(unauthorized).contains("HTTP 401"))
    }

    @Test fun refusesInsecureForeignAndLoginPageResponses() {
        assertThrows(IllegalArgumentException::class.java) {
            ScriptClient.deployment("https://script.google.com.example.org/macros/s/deployment/exec")
        }
        assertThrows(IllegalStateException::class.java) {
            ScriptClient.redirectMethod("GET", 302, URL("http://script.googleusercontent.com/macros/echo"))
        }
        assertThrows(IllegalStateException::class.java) {
            ScriptClient.redirectMethod("POST", 307, URL("https://script.googleusercontent.com/macros/echo"))
        }
        assertThrows(IllegalStateException::class.java) { ScriptClient.readAnswer("<html>Sign in</html>") }
        assertEquals("Bonjour", ScriptClient.readAnswer("""{"reply":"Bonjour"}"""))
    }

    @Test fun memoriesRequireExplicitRequestAndRecallIsRanked() {
        assertEquals("je préfère le café", MemoryRecall.explicitMemory("Souviens-toi que je préfère le café"))
        assertNull(MemoryRecall.explicitMemory("Je préfère le café"))
        assertEquals("preference", MemoryRecall.category("Je préfère le café"))
        val strongest = localRow(GUEST, CloudTable.MEMORIES, rowData().put("content", "Mon café préféré est le moka."))
        val weaker = localRow(GUEST, CloudTable.MEMORIES, rowData().put("content", "Je bois du café."))
        val unrelated = localRow(GUEST, CloudTable.MEMORIES, rowData().put("content", "Mon projet Android"))
        val result = MemoryRecall.relevant("Quel cafe moka ?", listOf(weaker, unrelated, strongest))
        assertEquals(listOf(strongest, weaker), result)
        assertFalse(SettingsData().chat)
    }

    @Test fun authSessionRequiresConfirmedEmailAndKeepsExpiry() {
        val profile = JSONObject().put("id", newId()).put("email", "test@example.invalid")
        val auth = JSONObject().put("user", profile).put("access_token", "access")
            .put("refresh_token", "refresh").put("expires_at", 12345)
        assertThrows(IllegalStateException::class.java) { Session.fromAuth(auth) }
        profile.put("email_confirmed_at", "2026-12-05T00:00:00Z")
        assertEquals(12345L, Session.fromAuth(auth).expires)
        assertEquals(Session.fromAuth(auth), Session.decode(Session.fromAuth(auth).encode()))
    }

    @Test fun localChatAnswersTheThreeReportedMessagesDifferently() {
        assertEquals("Salut ! Comment je peux t’aider ?", localAssistantReply("yo", emptyList(), "fr"))
        assertEquals("Ça va, merci ! Et toi ?", localAssistantReply("tu vas bien ?", emptyList(), "fr"))
        assertEquals("D’accord. Je suis là si tu as besoin d’autre chose.", localAssistantReply("ok", emptyList(), "fr"))
        assertEquals("Avec plaisir !", localAssistantReply("Merci beaucoup !", emptyList(), "fr"))
    }

    @Test fun localChatReturnsNoReplyForUnsupportedQuestions() {
        assertNull(localAssistantReply("Combien mesure le mont Everest ?", emptyList(), "fr"))
        assertEquals("Souvenirs pertinents\n• Le moka", localAssistantReply("Quel café ?", listOf("Le moka"), "fr"))
        assertTrue(localAssistantReply("Comment activer le Wi-Fi ?", emptyList(), "fr")!!.contains("onglet Android"))
    }

    @Test fun serverLimitationsAreDecodedApartFromReplyText() {
        val limited = AssistantAnswer.decode(JSONObject("""{"reply":"Model needed","mode":"fallback","limitation":"model_not_configured"}"""))
        val answered = AssistantAnswer.decode(JSONObject("""{"reply":"Salut !","mode":"fallback"}"""))
        assertEquals("model_not_configured", limited.limitation)
        assertNull(answered.limitation)
        assertEquals("Salut !", answered.reply)
    }
}
