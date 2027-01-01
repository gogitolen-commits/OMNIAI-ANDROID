package com.omniai.app

import org.junit.Assert.*
import org.junit.Test

class Resume30Test {
    @Test fun calculatesFrenchDictation() {
        assertEquals("42", Calculator.answer("vingt et un fois deux"))
        assertEquals("173", Calculator.answer("quatre-vingt-dix-neuf plus soixante-quatorze"))
        assertEquals("1236", Calculator.answer("calcule mille deux cent trente-quatre plus 2"))
        assertEquals("3,5", Calculator.answer("deux virgule cinq plus un"))
        assertEquals("1,05", Calculator.answer("un virgule zéro cinq plus zéro"))
        assertEquals("15", Calculator.answer("quinze pour cent de cent"))
        assertEquals("-6", Calculator.answer("moins deux fois trois"))
    }
    @Test fun doesNotTreatProseOrInvalidNumbersAsArithmetic() {
        assertNull(Calculator.answer("ouvre deux applications"))
        assertNull(Calculator.answer("deux trois plus un"))
        assertNull(Calculator.answer("cent cent plus un"))
        assertNull(Calculator.answer("deux"))
        assertEquals("6", Calculator.answer("2*3"))
    }
    @Test fun deletedMemoryIsNotAnActiveDuplicate() {
        val row = localRow(GUEST, CloudTable.MEMORIES, rowData().put("content", "Mon vélo est bleu"))
        assertTrue(MemoryRecall.duplicate("Mon vélo est bleu", listOf(row)))
        assertFalse(MemoryRecall.duplicate("Mon vélo est bleu", listOf(row.copy(deleted = true))))
        assertFalse(MemoryRecall.duplicate("Mon vélo est bleu", listOf(row), row.id))
    }
}
