package com.sureja.accountant.widget

import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetFormatTest {
    @Test fun headlineAmountsAreRoundedToWholeRupees() {
        assertEquals("₹36,965", rupees(3_696_466))
        assertEquals("₹0", rupees(0))
        assertEquals("₹450", rupees(44_950))
    }
}
