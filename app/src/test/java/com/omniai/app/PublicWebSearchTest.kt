package com.omniai.app

import org.junit.Assert.*
import org.junit.Test

class PublicWebSearchTest {
    @Test fun explicitSearchRequestsExtractOnlyTheRequestedTopic() {
        assertEquals("la capitale du Gabon", publicSearchTopic("Cherche sur Internet la capitale du Gabon"))
        assertEquals("photosynthèse", publicSearchTopic("OMNIAI, recherche photosynthèse"))
        assertNull(publicSearchTopic("Ouvre Chrome"))
        assertNull(publicSearchTopic("Explique mon écran"))
        assertFalse(publicSearchAllowed("mon mot de passe"))
        assertFalse(publicSearchAllowed("contact@example.org"))
        assertTrue(publicSearchAllowed("Histoire du Gabon"))
    }
}
