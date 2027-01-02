package com.myapp.expensetracker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class EmailSyncTest {

    private val day = 24 * 60 * 60 * 1000L

    private fun state(startedAt: Long, checkedAt: Long) = EmailSourceState(
        label = "Expense",
        startedAt = startedAt,
        lastCheckedAt = checkedAt
    )

    @Test
    fun `each check overlaps the last one by a day`() {
        assertEquals(9 * day, EmailSource.fetchSince(state(day, 10 * day)))
    }

    @Test
    fun `nothing from before tracking started is fetched`() {
        assertEquals(10 * day, EmailSource.fetchSince(state(10 * day, 0)))
        assertEquals(10 * day, EmailSource.fetchSince(state(10 * day, 10 * day + 5)))
    }

    @Test
    fun `tracking is on only with a label`() {
        assertEquals(false, EmailSourceState().isOn)
        assertEquals(true, state(0, 0).isOn)
    }

    @Test
    fun `the model's answer gives direction and category only`() {
        assertEquals(
            LazySyncManager.Answer(isDebit = true, category = "Dining"),
            LazySyncManager.parseAnswer("TYPE: DEBIT, CATEGORY: dining")
        )
        assertEquals(
            LazySyncManager.Answer(isDebit = false, category = "Other"),
            LazySyncManager.parseAnswer("TYPE: CREDIT\nCATEGORY: Aliens")
        )
        assertEquals(null, LazySyncManager.parseAnswer("INVALID (not a DEBIT)"))
        assertEquals(null, LazySyncManager.parseAnswer("I'm not sure"))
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

    @Test
    fun `an alert needs several failures over an hour, then repeats daily`() {
        val hour = 60 * 60 * 1000L
        fun due(failures: Int, now: Long, alertedAt: Long = 0) =
            EmailTrackingAlert.isDue(failures, failingSince = hour, alertedAt = alertedAt, now = now)

        assertEquals(false, due(failures = 2, now = 5 * hour))
        assertEquals(false, due(failures = 5, now = hour + 1))
        assertEquals(true, due(failures = 3, now = 2 * hour))
        assertEquals(false, due(failures = 9, now = 10 * hour, alertedAt = 2 * hour))
        assertEquals(true, due(failures = 50, now = 26 * hour, alertedAt = 2 * hour))
    }

    @Test
    fun `every category the rules assign can be chosen by hand`() {
        val offered = com.myapp.expensetracker.ui.components.TRANSACTION_CATEGORIES
        assertEquals(emptySet<String>(), ShippedRules.load().categories.keys - offered.toSet())
    }

    @Test
    fun `the script's two version numbers agree`() {
        val script = listOf("../scripts/apps-script.gs", "scripts/apps-script.gs")
            .map(::File).first { it.exists() }.readText()
        val reported = Regex("""var SCRIPT_VERSION = (\d+);""").find(script)!!.groupValues[1].toInt()
        assertEquals(AppsScriptProvider.versionOf(script), reported)
        assertTrue(reported >= DeployedScript.SAVES_ALL_EDITS)
    }
}
