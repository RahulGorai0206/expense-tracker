package com.myapp.expensetracker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The rules file is fetched from a public repo at runtime, so the parser is the
 * only thing standing between an edit to that file and transaction detection
 * breaking on someone's phone. Anything malformed must be rejected outright.
 */
class ExtractionRulesParserTest {

    private fun json(
        header: String = "\"schemaVersion\": 2, \"version\": 5,",
        debit: String = "[\"debited\"]",
        credit: String = "[\"credited\"]",
        amounts: String = "[\"(?:Rs|INR)\\\\s*(\\\\d+)\"]",
        extra: String = ""
    ) = "{$header \"email\": {\"debitPhrases\": $debit, \"creditPhrases\": $credit, " +
            "\"amountPatterns\": $amounts $extra}}"

    private fun rules(json: String): ExtractionRules {
        val result = ExtractionRulesParser.parse(json)
        assertTrue("expected rules, got $result", result is ExtractionRulesParser.Result.Success)
        return (result as ExtractionRulesParser.Result.Success).rules
    }

    private fun failureReason(json: String): String {
        val result = ExtractionRulesParser.parse(json)
        assertTrue("expected rejection, got $result", result is ExtractionRulesParser.Result.Failure)
        return (result as ExtractionRulesParser.Result.Failure).reason
    }

    @Test
    fun `the shipped rules file is valid`() {
        val rules = ShippedRules.load()

        assertTrue("debited" in rules.email.debitPhrases)
        assertTrue("credited" in rules.email.creditPhrases)
        assertTrue(rules.creditCardBillPhrases.isNotEmpty())
        assertTrue(rules.categories.containsKey("Dining"))
    }

    @Test
    fun `a minimal valid file parses`() {
        val rules = rules(json())
        assertEquals(5, rules.version)
        assertEquals(30, rules.email.nonAmountLookback) // default when omitted
    }

    @Test
    fun `blank and null terms are dropped rather than poisoning matching`() {
        assertEquals(
            listOf("debited", "spent"),
            rules(json(debit = "[\"debited\", \"  \", null, \"spent\"]")).email.debitPhrases
        )
    }

    @Test
    fun `malformed json is rejected`() {
        assertTrue(failureReason("{ not json").contains("valid JSON"))
    }

    @Test
    fun `a newer schema is refused rather than half-understood`() {
        assertTrue(
            failureReason(json(header = "\"schemaVersion\": 99, \"version\": 5,"))
                .contains("Update the app")
        )
    }

    @Test
    fun `a missing version is rejected`() {
        assertTrue(failureReason(json(header = "\"schemaVersion\": 2,")).contains("version"))
    }

    @Test
    fun `a download from before email support is rejected`() {
        val sms = "{\"schemaVersion\": 1, \"version\": 3, \"spendKeywords\": [\"debited\"]}"
        assertTrue(failureReason(sms).contains("No email rules"))
    }

    @Test
    fun `empty phrase or pattern lists are rejected because detection would stop`() {
        assertTrue(failureReason(json(debit = "[]")).contains("debit and credit"))
        assertTrue(failureReason(json(credit = "[]")).contains("debit and credit"))
        assertTrue(failureReason(json(amounts = "[]")).contains("amount pattern"))
    }

    @Test
    fun `bad patterns are rejected instead of crashing later`() {
        assertTrue(failureReason(json(amounts = "[\"(unclosed[\"]")).contains("regex"))
        assertTrue(failureReason(json(amounts = "[\"Rs\\\\d+\"]")).contains("capture group"))
        assertTrue(
            failureReason(json(amounts = "[\"(${"a".repeat(400)})\"]")).contains("long")
        )
        assertTrue(
            failureReason(json(extra = ", \"merchantPatterns\": [\"(\"]")).contains("merchant pattern")
        )
    }

    @Test
    fun `an out of range lookback is rejected`() {
        assertTrue(
            failureReason(json(extra = ", \"nonAmountLookback\": 9999")).contains("nonAmountLookback")
        )
    }

    @Test
    fun `empty categories are dropped without failing the whole file`() {
        val rules = rules(
            json(
                header = "\"schemaVersion\": 2, \"version\": 5, " +
                        "\"categories\": {\"Dining\": [], \"Transport\": [\"Uber\"]},"
            )
        )
        assertFalse(rules.categories.containsKey("Dining"))
        assertEquals(listOf("Uber"), rules.categories["Transport"])
    }

    @Test
    fun `rules shipped in an update outrank an older download`() {
        val old = rules(json())
        val bundled = old.copy(version = 6)
        assertEquals(6, ExtractionRulesRepository.newerOf(old, bundled).version)
        assertEquals(7, ExtractionRulesRepository.newerOf(old.copy(version = 7), bundled).version)
    }

    @Test
    fun `a script from before versioning loses to the bundled one`() {
        assertEquals("// SCRIPT_VERSION: 2", AppsScriptProvider.newerOf("old", "// SCRIPT_VERSION: 2"))
        assertEquals("// SCRIPT_VERSION: 3", AppsScriptProvider.newerOf("// SCRIPT_VERSION: 3", "// SCRIPT_VERSION: 2"))
    }
}
