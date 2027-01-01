package com.omniai.app

import org.junit.Assert.*
import org.junit.Test

class TaskPlanTest {
    @Test fun parsesOnlyExplicitBoundedPlans() {
        val plan = TaskPlan.parse("enchaîne : calcule deux fois trois puis recherche les planètes puis ouvre Chrome")!!
        assertEquals(3, plan.size)
        assertEquals("6", (plan[0] as TaskStep.Calculate).answer)
        assertEquals("les planètes", (plan[1] as TaskStep.Research).topic)
        assertEquals(VoiceCommand.Open("chrome"), (plan[2] as TaskStep.Android).command)
        assertNull(TaskPlan.parse("calcule 2+3 puis ouvre Chrome"))
        assertNull(TaskPlan.parse("enchaîne : calcule 2+3"))
        assertNull(TaskPlan.parse("enchaîne : calcule 1+1; calcule 2+2; calcule 3+3; calcule 4+4; calcule 5+5; calcule 6+6"))
    }

    @Test fun refusesErrorsUnsafeQueriesAndNonterminalHandoffs() {
        assertNull(TaskPlan.parse("enchaîne : calcule 1/0 puis ouvre Chrome"))
        assertNull(TaskPlan.parse("enchaîne : recherche contact@example.org puis ouvre Chrome"))
        assertNull(TaskPlan.parse("enchaîne : ouvre Chrome puis calcule 2+3"))
        assertNull(TaskPlan.parse("enchaîne : envoie à Paul sur WhatsApp que je viens puis ouvre Chrome"))
        assertNull(TaskPlan.parse("enchaîne : calcule 2+3 puis lance ma routine matin"))
        val plan = TaskPlan.parse("enchaîne : calcule 2+3 puis écris à Paul sur WhatsApp que je viens")!!
        assertTrue((plan.last() as TaskStep.Android).command is VoiceCommand.Draft)
    }

    @Test fun liveHistorySurvivesOnlyIdenticalFreshFrames() {
        LiveScreenState.stop()
        try {
            LiveScreenState.start()
            LiveScreenState.update("Graphique", 1000)
            val id = LiveScreenState.frameId(1100)!!
            LiveScreenState.remember(id, "Quelle forme ?", "Un cercle.", 1200)
            assertTrue(LiveScreenState.context(id, 1300).contains("Un cercle."))
            LiveScreenState.update("Graphique", 2000, identical = true)
            assertEquals(id, LiveScreenState.frameId(2100))
            assertTrue(LiveScreenState.context(id, 2100).contains("Un cercle."))
            LiveScreenState.update("Graphique", 3000)
            assertNotEquals(id, LiveScreenState.frameId(3100))
            assertEquals("", LiveScreenState.context(id, 3100))
            val newId = LiveScreenState.frameId(3100)!!
            LiveScreenState.remember(newId, "Quel texte ?", "Un titre.", 3200)
            assertEquals("", LiveScreenState.context(newId, 8001))
            LiveScreenState.update("Mot de passe", 8100, identical = true)
            assertNull(LiveScreenState.frameId(8101))
            LiveScreenState.stop()
            assertEquals("", LiveScreenState.context(newId, 8101))
        } finally { LiveScreenState.stop() }
    }

    @Test fun visualFollowupsDoNotCaptureUnrelatedAndroidCommands() {
        assertTrue(liveVisualFollowup("et sa couleur"))
        assertTrue(liveVisualFollowup("ce bouton"))
        assertFalse(liveVisualFollowup("et ouvre chrome"))
        assertFalse(liveVisualFollowup("quelle est la capitale du gabon"))
    }
}
