package com.myapp.expensetracker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TransactionTextTest {

    private val categories = ShippedRules.load().categories

    @Test
    fun `merchants map to their category, whatever the case`() {
        assertEquals("Dining", TransactionText.categorize("SWIGGY LIMITED", categories))
        assertEquals("Transport", TransactionText.categorize("uber india", categories))
    }

    @Test
    fun `unknown merchants fall back to Other`() {
        assertEquals("Other", TransactionText.categorize("QWXYZ", categories))
    }

    @Test
    fun `keywords match whole words only`() {
        assertFalse(TransactionText.keywordRegex("sent").containsMatchIn("we require consent"))
        assertTrue(TransactionText.keywordRegex("sent").containsMatchIn("Rs 5 sent to Ravi"))
        assertTrue(TransactionText.keywordRegex("not you?").containsMatchIn("Not you? Call us"))
    }
}
