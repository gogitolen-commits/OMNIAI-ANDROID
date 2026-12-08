package com.omniai.app

import org.junit.Assert.*
import org.junit.Test

class PublicWebSearchTest {
    @Test fun publicSourcesRouteToRelevantProviders() {
        assertEquals(PublicSource.WEATHER, routePublicQuery("météo à Libreville").source)
        assertEquals("Libreville", routePublicQuery("météo à Libreville").term)
        assertEquals(PublicSource.SCIENCE, routePublicQuery("articles scientifiques sur les étoiles").source)
        assertEquals(PublicSource.BOOKS, routePublicQuery("livres sur la géographie").source)
        assertEquals(PublicSource.WIKIDATA, routePublicQuery("Wikidata Gabon").source)
        assertEquals("SP.POP.TOTL", routePublicQuery("population du Gabon").indicator)
        assertEquals("NY.GDP.MKTP.CD", routePublicQuery("PIB du Gabon").indicator)
        assertEquals(PublicSource.WIKIPEDIA, routePublicQuery("photosynthèse").source)
    }

    @Test fun providerParsersRetainAttributionAndRejectInvalidIdentifiers() {
        val data = """{"search":[{"id":"Q1000","label":"Gabon","description":"pays d’Afrique"},{"id":"https://example.org","label":"Invalide","description":"texte"}]}"""
        assertEquals(listOf(WebReference("Gabon", "pays d’Afrique", "https://www.wikidata.org/wiki/Q1000", "Wikidata")), parseWikidata(data))
        val books = """{"docs":[{"key":"/works/OL12W","title":"Les étoiles","author_name":["Auteur"],"first_publish_year":2000}]}"""
        assertEquals("Open Library", parseBooks(books).single().provider)
        val articles = """{"message":{"items":[{"DOI":"10.1234/example","title":["Astronomie"],"published":{"date-parts":[[2020]]}}]}}"""
        assertEquals("Crossref", parseScience(articles).single().provider)
    }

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
