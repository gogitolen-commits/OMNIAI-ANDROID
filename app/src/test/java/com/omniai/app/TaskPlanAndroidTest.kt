package com.omniai.app

import org.junit.Assert.*
import org.junit.Test

class TaskPlanAndroidTest {
    @Test fun acceptsBoundedPauseAndLocalReminder() {
        val steps = TaskPlan.parse("enchaîne : attends 2 secondes puis rappelle-moi dans 10 minutes de réviser puis calcule 2+3")!!
        assertEquals(TaskStep.Pause(2), steps.first())
        assertTrue((steps[1] as TaskStep.Android).command is VoiceCommand.Reminder)
        assertEquals("5", (steps.last() as TaskStep.Calculate).answer)
        assertNull(TaskPlan.parse("enchaîne : attends 30 secondes puis attends 30 secondes puis attends 1 seconde"))
        assertNull(TaskPlan.parse("enchaîne : attends 31 secondes puis calcule 2+3"))
    }

    @Test fun mapHandoffMustBeTerminal() {
        val steps = TaskPlan.parse("enchaîne : calcule 2+3 puis cherche Libreville sur la carte")!!
        assertTrue((steps.last() as TaskStep.Android).command is VoiceCommand.MapSearch)
        assertNull(TaskPlan.parse("enchaîne : cherche Libreville sur la carte puis calcule 2+3"))
    }
    @Test fun timerIsBoundedAndHandsOffOnlyAtEnd() {
        assertEquals(VoiceCommand.Timer(300), VoiceCommands.parse("Lance un minuteur de 5 minutes")?.single())
        assertNull(VoiceCommands.parse("minuteur 0 seconde"))
        assertNull(VoiceCommands.parse("minuteur 25 heures"))
        assertNull(TaskPlan.parse("enchaîne : minuteur 5 minutes puis ouvre Chrome"))
        assertNotNull(TaskPlan.parse("enchaîne : calcule 2+3 puis minuteur 5 minutes"))
    }
}
