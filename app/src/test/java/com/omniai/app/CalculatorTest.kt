package com.omniai.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CalculatorTest {
    @Test fun calculatesExactlyWithFrenchDecimalsAndPrecedence() {
        assertEquals("9,5", Calculator.answer("Calcule 2,5 + 2 × (3 + 0,5)"))
        assertEquals("3", Calculator.answer("Combien font 15 pour cent de 20 ?"))
        assertEquals("-4", Calculator.answer("-2^2"))
        assertEquals("512", Calculator.answer("2^3^2"))
    }

    @Test fun marksRoundedResultsAndRejectsInvalidInput() {
        assertTrue(Calculator.answer("1/3")!!.startsWith("≈"))
        assertTrue(Calculator.answer("4/0")!!.contains("indéfini"))
        assertTrue(Calculator.answer("(2 + 1")!!.contains("parenthèses"))
        assertNull(Calculator.answer("résume ce texte"))
    }

    @Test fun webSearchRequiresAnExplicitRequest() {
        assertEquals("la Seine", KnowledgeSearch.query("Recherche sur Internet : la Seine"))
        assertNull(KnowledgeSearch.query("Que sais-tu sur la Seine ?"))
        assertNull(KnowledgeSearch.query("Recherche mon souvenir"))
    }
}
