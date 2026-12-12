package com.omniai.app

import org.junit.Assert.*
import org.junit.Test

class ImageCreationRequestTest {
    @Test fun directRequestsAreRoutedByActualCapability() {
        assertEquals(ImageCreationRequest.PHOTOREALISTIC, imageCreationRequest("génère une photo d'un chat"))
        assertEquals(ImageCreationRequest.PHOTOREALISTIC, imageCreationRequest("Crée une image réaliste de montagne"))
        assertEquals(ImageCreationRequest.ILLUSTRATION, imageCreationRequest("Crée une illustration géométrique"))
        assertEquals(ImageCreationRequest.STUDIO, imageCreationRequest("Ouvre le studio images"))
        assertEquals(ImageCreationRequest.UNSPECIFIED, imageCreationRequest("Génère une image de chat"))
        assertTrue(imageCreationReply(ImageCreationRequest.PHOTOREALISTIC).contains("sans fournisseur configuré"))
        assertEquals("chat", photoPromptFromRequest("génère une photo d’un chat"))
        assertEquals("montagne", photoPromptFromRequest("crée une image réaliste de montagne"))
        assertEquals("chien", photoPromptFromRequest("fais une photo IA d’un chien"))
    }
    @Test fun questionsSearchAndAnalysisAreNotCreationRequests() {
        for (message in listOf("Comment générer une photo ?", "Recherche une photo de chat",
            "Décris cette image", "Ne génère pas une photo", "Fais une analyse de cette image", "Explique les images réalistes")) {
            assertNull(message, imageCreationRequest(message))
        }
    }
}
