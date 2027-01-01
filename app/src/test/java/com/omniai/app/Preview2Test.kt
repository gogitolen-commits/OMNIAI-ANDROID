package com.omniai.app

import org.junit.Assert.*
import org.junit.Test

class Preview2Test {
    @Test fun taskPlansAcceptWakeWordAndSpokenPunctuation() {
        val plan = TaskPlan.parse("OMNIAI, enchaîne : calcule vingt et un fois deux, puis recherche les planètes, ensuite ouvre Chrome")!!
        assertEquals(3, plan.size)
        assertEquals("42", (plan.first() as TaskStep.Calculate).answer)
        assertEquals(VoiceCommand.Open("chrome"), (plan.last() as TaskStep.Android).command)
    }

    @Test fun reviewShowsExactTargetAndDraft() {
        val plan = TaskPlan.parse("enchaîne : calcule 2+3 puis écris à Paul sur WhatsApp que je viens")!!
        val label = TaskPlan.label(plan.last())
        assertTrue(label.contains("Paul"))
        assertTrue(label.contains("je viens"))
        assertEquals("Régler le volume à 30 %", TaskPlan.label(TaskStep.Android(VoiceCommand.Volume(30))))
    }

    @Test fun executionOnlyContinuesAfterCompletedActions() {
        assertTrue(ActionOutcome("résultat", ActionState.COMPLETED).canContinue)
        assertFalse(ActionOutcome("application ouverte", ActionState.HANDOFF).canContinue)
        assertFalse(ActionOutcome("erreur", ActionState.FAILED).canContinue)
        assertFalse(ActionOutcome("validation requise", ActionState.ATTENTION).canContinue)
    }

    @Test fun whatsappRequiresExplicitInternationalNumber() {
        assertEquals("+33612345678", whatsappInternationalNumber("+33 6 12 34 56 78"))
        assertEquals("+33612345678", whatsappInternationalNumber("0033612345678"))
        assertNull(whatsappInternationalNumber("0612345678"))
        assertNull(whatsappInternationalNumber("+012345678"))
        assertNull(whatsappInternationalNumber("+123"))
        assertNull(whatsappInternationalNumber("+33612345678?text=other"))
    }
}
