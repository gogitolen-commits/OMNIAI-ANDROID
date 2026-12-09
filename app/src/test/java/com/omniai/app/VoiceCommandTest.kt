package com.omniai.app

import android.text.InputType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCommandTest {
    @Test fun ordinaryCommandsKeepTheirOrder() {
        assertEquals(listOf(VoiceCommand.Volume(40), VoiceCommand.Settings("wifi"), VoiceCommand.Open("chrome")),
            VoiceCommands.parse("Mets le volume à 40 %, puis ouvre le Wi-Fi et ensuite lance Chrome"))
        assertNull(VoiceCommands.parse("ouvre Chrome puis fais n’importe quoi"))
        assertNull(VoiceCommands.parse("mets le volume à 400 %"))
    }

    @Test fun dictatedMessagesCannotBecomeNewCommands() {
        assertEquals(listOf(VoiceCommand.Draft("whatsapp", "Camille", "Salut, puis ouvre Chrome !")),
            VoiceCommands.parse("Prépare un message WhatsApp à Camille : Salut, puis ouvre Chrome !"))
        assertEquals(listOf(VoiceCommand.Draft("sms", "Sam", "On se voit demain !")),
            VoiceCommands.parse("Envoie un SMS à Sam disant On se voit demain !"))
        assertEquals(listOf(VoiceCommand.Draft("call", "Maman")), VoiceCommands.parse("Appelle Maman"))
    }

    @Test fun naturalMessageRequestsPrepareDrafts() {
        assertEquals(listOf(VoiceCommand.Draft("whatsapp", "Paul", "Je serai en retard.")),
            VoiceCommands.parse("OMNIAI, écris sur WhatsApp à Paul que Je serai en retard."))
        assertEquals(listOf(VoiceCommand.Draft("whatsapp", "Paul", "")),
            VoiceCommands.parse("Écris un message à Paul sur WhatsApp"))
        assertEquals(listOf(VoiceCommand.Draft("whatsapp", "Paul", "Salut, puis ouvre Chrome !")),
            VoiceCommands.parse("Sur WhatsApp écris à Paul : Salut, puis ouvre Chrome !"))
        assertEquals(listOf(VoiceCommand.Draft("sms", "Sam", "Je suis arrivé")),
            VoiceCommands.parse("Écris via SMS à Sam que Je suis arrivé"))
    }

    @Test fun imageTextRequestsAreExplicit() {
        assertTrue(isImageTextRequest(VoiceCommands.normalize("Lis le texte visible sur cette image.")))
        assertTrue(isImageTextRequest(VoiceCommands.normalize("Extrais le texte de la photo")))
        assertTrue(isImageTextRequest(VoiceCommands.normalize("Lis ce qui est écrit")))
        assertFalse(isImageTextRequest(VoiceCommands.normalize("Décris cette image")))
        assertFalse(isImageTextRequest(VoiceCommands.normalize("Traduis le texte de la photo")))
        assertFalse(isImageTextRequest(VoiceCommands.normalize("Lis les notifications")))
    }

    @Test fun naturalScreenRequestsUseVisionOnlyWhenAvailable() {
        assertTrue(isVisualScreenRequest(VoiceCommands.normalize("Analyse mon écran"), true))
        assertTrue(isVisualScreenRequest(VoiceCommands.normalize("Décris cet écran"), true))
        assertTrue(isVisualScreenRequest(VoiceCommands.normalize("Que vois-tu sur mon écran ?"), true))
        assertFalse(isVisualScreenRequest(VoiceCommands.normalize("Analyse mon écran"), false))
        assertTrue(isScreenRequest(VoiceCommands.normalize("Analyse mon écran")))
        assertTrue(isVisualScreenRequest(VoiceCommands.normalize("Regarde cet écran"), false))
        assertFalse(isVisualScreenRequest(VoiceCommands.normalize("Traduis mon écran"), true))
        assertFalse(isVisualScreenRequest(VoiceCommands.normalize("Ouvre WhatsApp"), true))
    }

    @Test fun alarmsRemindersAndStopAreRecognized() {
        assertEquals(listOf(VoiceCommand.Alarm(VoiceTime(7, 30, true))),
            VoiceCommands.parse("Mets une alarme demain à sept heures trente"))
        assertEquals(listOf(VoiceCommand.Reminder(VoiceTime(18, 25, false), "réviser")),
            VoiceCommands.parse("Rappelle-moi à 18 h 25 de réviser"))
        assertEquals(listOf(VoiceCommand.Stop), VoiceCommands.parse("Arrête tout !"))
    }

    @Test fun phoneNumbersRejectExtraUriInstructions() {
        assertEquals("+33612345678", verifiedPhone("+33 6 12 34 56 78"))
        assertNull(verifiedPhone("06;type=international"))
        assertNull(verifiedPhone("tel:0612345678"))
        assertNull(verifiedPhone("06?body=bonjour"))
    }

    @Test fun sensitiveScreenDataIsRejectedAndGuidanceUsesVisibleLabels() {
        assertTrue(ScreenPrivacy.blocksSource("app.example.bank"))
        assertTrue(ScreenPrivacy.blocksAutofill("creditCardNumber"))
        assertTrue(ScreenPrivacy.isPasswordType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD))
        assertTrue(ScreenPrivacy.blocksText("Votre mot de passe"))
        assertTrue(ScreenPrivacy.blocksText("Numéro 4242 4242 4242 4242"))
        assertFalse(ScreenPrivacy.blocksText("Réseau et Internet"))
        val report = ScreenReport("Paramètres", listOf(VisibleItem("Réseau et Internet", "en haut de l’écran", true)))
        assertTrue(report.answer("Où est le bouton réseau ?").contains("en haut de l’écran"))
    }
}
