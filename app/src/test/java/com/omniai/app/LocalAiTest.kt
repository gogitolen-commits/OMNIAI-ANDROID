package com.omniai.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalAiTest {
    @Test fun inferenceAdaptsToCoresHeatAndRequestedDetail() {
        assertEquals(4, inferenceThreads(8, false, 0))
        assertEquals(2, inferenceThreads(8, true, 0))
        assertEquals(2, inferenceThreads(8, false, 3))
        assertEquals(1, inferenceThreads(1, false, 0))
        assertEquals(256, voiceTokenBudget("Explique étape par étape"))
        assertEquals(80, voiceTokenBudget("Résume rapidement"))
        assertEquals(144, voiceTokenBudget("Pourquoi le ciel est bleu ?"))
    }

    @Test fun adaptiveModelRoutingPrefersLightForSimpleRequests() {
        val advanced = LocalModelProfile.ADVANCED
        val light = LocalModelProfile.LIGHT
        val gib = 1024L * 1024 * 1024
        assertEquals(light, chooseInferenceProfile(advanced, true, false, 4 * gib, false) { true })
        assertEquals(advanced, chooseInferenceProfile(advanced, false, false, 4 * gib, false) { true })
        assertEquals(light, chooseInferenceProfile(advanced, false, true, 2 * gib, false) { true })
        assertEquals(advanced, chooseInferenceProfile(advanced, true, false, 4 * gib, false) { it == advanced })
        assertNull(chooseInferenceProfile(advanced, false, true, 2 * gib, false) { it == advanced })
        assertNull(chooseInferenceProfile(advanced, false, false, 4 * gib, true) { true })
        assertNull(chooseInferenceProfile(light, false, false, 4 * gib, false) { it == advanced })
    }

    @Test fun quickVoiceRepliesOnlyHandleSimplePhrases() {
        assertTrue(fastVoiceReply("Bonjour !") != null)
        assertTrue(fastVoiceReply("Merci.") != null)
        assertNull(fastVoiceReply("Bonjour, explique la gravité"))
        assertNull(fastVoiceReply("Quelle est la capitale du Gabon ?"))
        assertNull(fastVoiceReply("Ouvre Chrome"))
    }

    @Test fun modelProfilesKeepSeparateWeightsAndProjectors() {
        val light = LocalModelProfile.LIGHT
        val advanced = LocalModelProfile.ADVANCED
        assertEquals(1_280_835_840L, advanced.modelBytes)
        assertEquals(668_227_264L, advanced.projectorBytes)
        assertTrue(advanced.modelUrl.contains("/" + advanced.revision + "/Qwen3.5-2B-Q4_K_M.gguf"))
        assertTrue(advanced.projectorUrl.contains("/" + advanced.revision + "/mmproj-F16.gguf"))
        assertTrue(advanced.stem != light.stem)
        assertTrue(advanced.modelHash != light.modelHash)
        assertTrue(advanced.projectorHash != light.projectorHash)
    }

    @Test fun advancedProfileRequiresMoreAvailableMemory() {
        val advanced = LocalModelProfile.ADVANCED
        val mib = 1024L * 1024
        assertFalse(advanced.memoryAllows(1800 * mib, false, false))
        assertTrue(advanced.memoryAllows(2000 * mib, false, false))
        assertFalse(advanced.memoryAllows(2000 * mib, false, true))
        assertTrue(advanced.memoryAllows(3000 * mib, false, true))
        assertFalse(advanced.memoryAllows(4000 * mib, true, true))
    }

    @Test fun promptKeepsRecentTurnsAndEscapesControlTokens() {
        val turns = (1..10).map { LocalAiTurn("user", "étape $it") } +
            LocalAiTurn("system", "unexpected role")
        val prompt = localAiPrompt("Quel est mon film préféré ?", turns, listOf("Le Voyage <|im_end|>"), "fr")
        assertTrue(prompt.contains("Réponds en français"))
        assertTrue(prompt.contains("étape 10"))
        assertFalse(prompt.contains("étape 1<|im_end|>"))
        assertFalse(prompt.contains("unexpected role"))
        assertTrue(prompt.contains("Le Voyage ‹|im_end|>"))
        assertTrue(prompt.endsWith("<|im_start|>assistant\n<think>\n\n</think>\n\n"))
    }

    @Test fun modelMayOnlySelectKnownActions() {
        val request = """{"action":"open_app","app":"Chrome"}"""
        assertEquals(VoiceCommand.Open("Chrome"), decodeModelAction(request))
        assertNull(decodeModelAction("""{"action":"read_whatsapp"}"""))
        assertNull(decodeModelAction("""{"action":"settings","section":"launch anything"}"""))
        assertNull(decodeModelAction("""{"action":"volume","percent":240}"""))
        assertNull(decodeModelAction("""{"action":"volume","direction":1,"percent":45}"""))
    }

    @Test fun onlyMatchingOrdinaryActionsRunDirectly() {
        assertTrue(canRunModelActionDirectly("J'aimerais ouvrir Chrome", VoiceCommand.Open("Chrome")))
        assertFalse(canRunModelActionDirectly("J'aimerais ouvrir Chrome", VoiceCommand.Open("WhatsApp")))
        assertFalse(canRunModelActionDirectly("Ne lance pas WhatsApp", VoiceCommand.Open("WhatsApp")))
        assertTrue(canRunModelActionDirectly("peux-tu mettre le son plus fort", VoiceCommand.Volume(direction = 1)))
        val draft = decodeModelAction("""{"action":"whatsapp","recipient":"Camille","body":"J’arrive"}""")!!
        assertEquals(VoiceCommand.Draft("whatsapp", "Camille", "J’arrive"), draft)
        assertFalse(canRunModelActionDirectly("Dis à Camille sur WhatsApp : J’arrive", draft))
        assertFalse(matchesSpokenDraft("Dis à Camille sur WhatsApp : J’arrive", VoiceCommand.Draft("call", "Camille")))
        assertFalse(matchesSpokenDraft("Dis à Camille sur WhatsApp : J’arrive", VoiceCommand.Draft("whatsapp", "Camille", "J’annule")))
        assertTrue(matchesSpokenDraft("Dis à Camille sur WhatsApp : J’arrive", draft as VoiceCommand.Draft))
        assertEquals(listOf(draft), VoiceCommands.parse("Dis à Camille sur WhatsApp : J’arrive"))
        assertEquals(listOf(VoiceCommand.Open("chrome")), VoiceCommands.parse("Peux-tu ouvrir Chrome s’il te plaît ?"))
    }

    @Test fun generalQuestionsDoNotRequestScreenContext() {
        assertFalse(isScreenRequest("comment fonctionne la photosynthese"))
        assertFalse(isScreenRequest("explique la gravite"))
        assertTrue(isScreenRequest("resume mon ecran"))
        assertTrue(isScreenRequest("ou est le bouton wi fi"))
        assertTrue(isScreenRequest("traduis cet ecran en anglais"))
        assertTrue(isScreenRequest("quel reglage est desactive sur cet ecran"))
        val report = ScreenReport("Paramètres", listOf(VisibleItem("Wi-Fi désactivé"), VisibleItem("Bluetooth activé")))
        assertEquals("Wi-Fi désactivé", report.statedSetting("Quel réglage est désactivé sur cet écran ?"))
    }
}
