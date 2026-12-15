package com.sureja.accountant.widget

import org.junit.Assert.assertEquals
import org.junit.Test

class QuickAddKeypadTest {
    private fun type(keys: String) = keys.fold("") { value, key -> applyKey(value, key.toString()) }

    @Test fun buildsWholeAndDecimalAmounts() {
        assertEquals("450", type("450"))
        assertEquals("12.5", type("12.5"))
        assertEquals("0.75", type(".75"))
    }

    @Test fun rejectsInvalidInput() {
        assertEquals("12.34", type("12.345"))
        assertEquals("1.2", type("1..2"))
        assertEquals("7", type("007"))
        assertEquals("1234567", type("12345678"))
    }

    @Test fun backspaceRemovesLastCharacter() {
        assertEquals("4", applyKey("45", "⌫"))
        assertEquals("", applyKey("", "⌫"))
    }
}
