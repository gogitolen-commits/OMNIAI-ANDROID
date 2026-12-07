package com.omniai.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException

class Version16Test {
    @Test fun wakePhraseMustLeadAndIsRemovedBeforeExecution() {
        assertEquals("ouvre Chrome", wakeCommand("Hé OMNIAI, ouvre Chrome"))
        assertEquals("", wakeCommand("Hey Omniai !"))
        assertNull(wakeCommand("J’ai entendu Hey OMNIAI ouvre Chrome"))
        assertNull(wakeCommand("Hey Omniaix"))
    }

    @Test fun validatesCancellableRoutinePauses() {
        val steps = parseRoutineSteps("Mets le volume à 40 % puis attends 5 secondes puis ouvre Chrome")
        assertEquals(VoiceCommand.Pause(5), steps?.get(1))
        assertNull(parseRoutineSteps("Attends 25 secondes puis attends 10 secondes puis ouvre Chrome"))
        assertNull(parseRoutineSteps("Attends 15 secondes"))
    }

    @Test fun mapsAndScreenGuidanceStayConstrained() {
        assertEquals(VoiceCommand.MapSearch("la bibliothèque"), VoiceCommands.parse("Trouve la bibliothèque sur la carte")?.single())
        val report = ScreenReport("Paramètres", listOf(
            VisibleItem("Bluetooth", "en bas de l’écran"),
            VisibleItem("Bluetooth", "en haut de l’écran", clickable = true)
        ))
        assertTrue(report.answer("Où se trouve le bouton Bluetooth ?").contains("en haut de l’écran"))
        assertTrue(report.excerpt().contains("sélectionnable"))
    }

    @Test fun appliesContextBudgetAndSanitizesDiagnostics() {
        assertEquals("1024", inferContextSize(550))
        assertEquals("1536", inferContextSize(1300))
        assertEquals("3072", inferContextSize(3100))
        val diagnostic = AssistantDiagnostics.failure(SocketTimeoutException("private URL"))
        assertEquals("Le serveur a mis trop de temps à répondre.", diagnostic)
    }
}
