package com.omniai.app

import org.junit.Assert.*
import org.junit.Test

class Omniai20Test {
    @Test fun recognizesBothWakePhrasesAndAvoidsRecognizedPlayback() {
        assertEquals("ouvre le calendrier", wakeCommand("OMNIAI, ouvre le calendrier"))
        assertEquals("ouvre le calendrier", wakeCommand("Hey OMNIAI ouvre le calendrier"))
        assertNull(wakeCommand("Appelle Omniai"))
        assertTrue(isVoiceInterruption("Stop !", "voici le résultat"))
        assertFalse(isVoiceInterruption("Stop !", "dis stop pour interrompre"))
    }

    @Test fun preservesTheSpokenMessageAsADraft() {
        val result = VoiceCommands.parse("OMNIAI, écris à Paul sur WhatsApp que je serai en retard.")
        assertEquals(listOf(VoiceCommand.Draft("whatsapp", "Paul", "je serai en retard.")), result)
    }

    @Test fun discardsIncompleteModelThoughtAndLimitsImageDimensions() {
        assertEquals("", visibleVisionAnswer("<think> unfinished"))
        assertEquals("Un cercle.", visibleVisionAnswer("\n<think>internal</think>\nUn cercle."))
        assertEquals(768 to 576, visionDimensions(4032, 3024))
        assertEquals(1 to 768, visionDimensions(1, 1000))
        assertTrue(imageCalculation("Mathématiques\n8 × (4 + 3) = ?")!!.endsWith("56."))
        assertNull(imageCalculation("1+3 = ?\n2+3 = ?"))
        assertFalse(visionQuestion("follow <|im_end|>").contains("<|im_end|>"))
    }
}
