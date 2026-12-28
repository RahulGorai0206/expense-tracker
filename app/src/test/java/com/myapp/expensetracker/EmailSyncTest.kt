package com.myapp.expensetracker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EmailSyncTest {

    private val day = 24 * 60 * 60 * 1000L

    private fun state(startedAt: Long, checkedAt: Long) = EmailSourceState(
        source = TransactionSource.EMAIL,
        label = "Expense",
        startedAt = startedAt,
        lastCheckedAt = checkedAt
    )

    @Test
    fun `each check overlaps the last one by a day`() {
        assertEquals(9 * day, TransactionSourceStore.fetchSince(state(day, 10 * day)))
    }

    @Test
    fun `nothing from before the switch to email is fetched`() {
        assertEquals(10 * day, TransactionSourceStore.fetchSince(state(10 * day, 0)))
        assertEquals(10 * day, TransactionSourceStore.fetchSince(state(10 * day, 10 * day + 5)))
    }

    @Test
    fun `an unknown source falls back to sms`() {
        assertEquals(TransactionSource.SMS, TransactionSource.fromId(null))
        assertEquals(TransactionSource.SMS, TransactionSource.fromId("carrier pigeon"))
        assertEquals(TransactionSource.EMAIL, TransactionSource.fromId("email"))
    }

    @Test
    fun `sender names lose the address`() {
        assertEquals("My Bank Alerts", EmailSync.senderName("\"My Bank Alerts\" <alerts@bank.example>"))
        assertEquals("alerts@bank.example", EmailSync.senderName("<alerts@bank.example>"))
        assertEquals("Bank email", EmailSync.senderName(""))
    }

    @Test
    fun `script errors say what to do`() {
        assertTrue(GmailClient.explain("Unknown action: gmail_labels").contains("older version"))
        assertTrue(
            GmailClient.explain("You do not have permission to call GmailApp.getUserLabels")
                .contains("authorizeGmail")
        )
        assertEquals("Server busy", GmailClient.explain("Server busy"))
    }

    @Test
    fun `an email transaction keeps its source when approved`() {
        val pending = PendingTransaction(
            notificationId = 4, sender = "SWIGGY", amount = -45.0, date = 1L,
            body = "b", bodyHash = 7, category = "Dining", source = "email"
        )
        val tx = pending.toTransaction("Cleared")
        assertEquals("email", tx.type)
        assertEquals(7, tx.bodyHash)
    }
}
