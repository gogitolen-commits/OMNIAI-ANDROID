package com.omniai.app

import org.junit.Assert.*
import org.junit.Test

class PublicWebSearchTest {
    @Test fun additionalProvidersHaveExplicitRoutes() {
        assertEquals(PublicSource.NEWS, routePublicQuery("actualités du jour").source)
        assertEquals(PublicSource.EUROPE_PMC, routePublicQuery("Europe PMC photosynthèse").source)
        assertEquals(PublicSource.NASA, routePublicQuery("images NASA de Saturne").source)
        assertEquals(PublicSource.FOOTBALL, routePublicQuery("classement de la Bundesliga").source)
    }

    @Test fun additionalParsersKeepTrustedLinks() {
        val pmc = """{"resultList":{"result":[{"source":"MED","id":"12345","title":"Plant biology","pubYear":"2024"}]}}"""
        assertEquals("Europe PMC", parseEuropePmc(pmc).single().provider)
        val nasa = """{"collection":{"items":[{"data":[{"nasa_id":"PIA1234","title":"Saturne","description":"Anneaux","date_created":"2024-01-01"}]}]}}"""
        assertEquals("NASA", parseNasa(nasa).single().provider)
        val feed = """<rss><channel><item><title>Éducation dans le monde</title><link>https://news.un.org/fr/story/2026/12/123</link><pubDate>Tue, 08 Dec 2026</pubDate></item></channel></rss>"""
        assertEquals("ONU Info", parseUnNews(feed).single().provider)
        assertTrue(runCatching { parseUnNews("<!DOCTYPE rss><rss/>") }.isFailure)
        assertTrue(parseLeagueTable("""[{"teamName":"Club A","points":30}]""", 2026).single().excerpt.contains("30 pts"))
    }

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
