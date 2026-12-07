package com.omniai.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonalAssistantTest {
    @Test fun handlesRelativeReminderAndCalendarWithoutTreatingQuestionsAsCommands() {
        assertEquals(
            VoiceCommand.Reminder(VoiceTime(0, 0, false), "boire de l’eau", 15),
            VoiceCommands.parse("Rappelle-moi dans 15 minutes de boire de l’eau")?.single()
        )
        assertEquals(
            VoiceCommand.CalendarDraft(VoiceTime(17, 0, true), "Dentiste"),
            VoiceCommands.parse("Prépare un rendez-vous demain à 17 h : Dentiste")?.single()
        )
        assertNull(VoiceCommands.parse("Pourquoi une alarme sonne à 17 h ?"))
    }

    @Test fun validatesRoutineStepsAndPreservesDictatedMessage() {
        val plan = JSONObject().put("action", "open_app")
            .put("parameters", JSONObject().put("steps", "Mets le volume à 30 % et ouvre Chrome"))
        assertEquals(listOf(VoiceCommand.Volume(30), VoiceCommand.Open("chrome")), routineSteps(plan))
        assertEquals("open_app", routineSteps(plan)?.last()?.let(::routineAction))
        val sensitive = JSONObject().put("action", "open_app")
            .put("parameters", JSONObject().put("steps", "Envoie un SMS à Alex : bonjour"))
        assertNull(routineSteps(sensitive))
        assertEquals(
            VoiceCommand.Draft("sms", "Alex", "rentre et ouvre la porte"),
            VoiceCommands.parse("Envoie un SMS à Alex : rentre et ouvre la porte")?.single()
        )
    }

    @Test fun retrievesAndDeduplicatesNormalizedMemories() {
        val memories = listOf(
            localRow(GUEST, CloudTable.MEMORIES, rowData().put("content", "Mon café préféré : le moka.")),
            localRow(GUEST, CloudTable.MEMORIES, rowData().put("content", "Mon projet est un vélo."))
        )
        assertTrue(MemoryRecall.duplicate("MON CAFE PREFERE le moka", memories))
        assertFalse(MemoryRecall.duplicate("Mon café préféré est le thé.", memories))
        assertEquals(memories.first().id, MemoryRecall.relevant("Quel est mon café favori ?", memories).first().id)
    }
}
