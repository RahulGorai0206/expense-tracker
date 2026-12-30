package com.myapp.expensetracker

import com.myapp.expensetracker.EmailTransactionParser.Result
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Runs against the shipped rules. The emails are modelled on the wording Indian
 * banks commonly use, not copied from real ones; add real (redacted) samples
 * here whenever one is misread.
 */
class EmailTransactionParserTest {

    private val rules = ShippedRules.load().email

    private fun parse(subject: String, body: String) = runBlocking {
        EmailTransactionParser.parse(subject, body, rules)
    }

    /** Parses as if ML Kit had pointed out [amounts]. */
    private fun parseWithMlKit(body: String, vararg amounts: String) = runBlocking {
        EmailTransactionParser.parse("Alert", body, rules) { text ->
            amounts.map { text.indexOf(it).let { at -> at until at + it.length } }
        }
    }

    private fun parsed(subject: String, body: String): Result.Parsed {
        val result = parse(subject, body)
        assertTrue("expected a transaction, got $result", result is Result.Parsed)
        return result as Result.Parsed
    }

    private fun assertIgnored(subject: String, body: String) {
        val result = parse(subject, body)
        assertTrue("expected ignored, got $result", result is Result.Ignored)
    }

    @Test
    fun `upi debit with the payee after the vpa, wrapped mid-sentence`() {
        val tx = parsed(
            "You have done a UPI txn. Check details!",
            """
            Dear Customer,

            Rs.45.00 has been debited from account 1234 to VPA teashop@ybl SHARMA TEA
            STALL on 12-12-26. Your UPI transaction reference number is 434512345678.

            If you did not authorize this transaction, please report it immediately.
            Never share your OTP. Rs.500 cashback credited on credit card offers!
            """.trimIndent()
        )
        assertEquals(-45.0, tx.amount, 0.0)
        assertEquals("SHARMA TEA STALL", tx.merchant)
        assertEquals("434512345678", tx.reference)
        assertTrue("footer should be gone", !tx.text.contains("cashback"))
    }

    @Test
    fun `table layout with a slash-separated payee`() {
        val tx = parsed(
            "INR 450.00 was debited from your A/c no. XX1234",
            """
            Amount Debited:
            INR 450.00
            Account Number:
            XX1234
            Transaction Info:
            UPI/P2M/434512345678/SWIGGY LIMITED
            """.trimIndent()
        )
        assertEquals(-450.0, tx.amount, 0.0)
        assertEquals("SWIGGY LIMITED", tx.merchant)
    }

    @Test
    fun `card spends`() {
        val used = parsed(
            "Transaction alert for your Credit Card",
            "Your Credit Card XX9000 has been used for a transaction of INR 1,23,450.50 on " +
                "Dec 12, 2026 at 10:10:22. Info: AMAZON PAY INDIA. The Available Credit Limit " +
                "on your card is INR 2,00,000.00."
        )
        assertEquals(-123450.5, used.amount, 0.0)
        assertEquals("AMAZON PAY INDIA", used.merchant)

        val spent = parsed("Transaction Alert", "Rs.99.00 spent on your Credit Card ending 1234 at ZOMATO on 12/12/26.")
        assertEquals(-99.0, spent.amount, 0.0)
        assertEquals("ZOMATO", spent.merchant)

        val thanks = parsed("Alert", "Thank you for using your Credit Card ending 1234 for Rs 250.00 at BLINKIT on 12-12-2026.")
        assertEquals(-250.0, thanks.amount, 0.0)
        assertEquals("BLINKIT", thanks.merchant)
    }

    @Test
    fun `credits`() {
        val tx = parsed(
            "Account update",
            "Your account XX1234 has been credited with Rs. 25,000.00 on 01-12-26. " +
                "Available balance is Rs. 90,000.00."
        )
        assertEquals(25000.0, tx.amount, 0.0)
        assertNull(tx.merchant)

        val received = parsed("Money received", "You have received Rs.120.00 from RAHUL K on 12-12-26.")
        assertEquals(120.0, received.amount, 0.0)
        assertEquals("RAHUL K", received.merchant)
    }

    @Test
    fun `sent money names the recipient, not the account it left`() {
        val tx = parsed(
            "Payment",
            "Rs.20.00 is sent from your Bank AC X1234 to metro.recharge@okaxis on 12-12-26."
        )
        assertEquals(-20.0, tx.amount, 0.0)
        assertEquals("metro.recharge@okaxis", tx.merchant)
    }

    @Test
    fun `money credited to a beneficiary left your account`() {
        val tx = parsed("NEFT", "Your NEFT of Rs 5,000.00 has been credited to the beneficiary account.")
        assertEquals(-5000.0, tx.amount, 0.0)
    }

    @Test
    fun `debited here and credited there is a debit`() {
        val tx = parsed("Alert", "A/c XX1 debited by Rs 300 on 12-12-26 and A/c XX9 credited.")
        assertEquals(-300.0, tx.amount, 0.0)
    }

    @Test
    fun `a balance quoted first is not the amount`() {
        val tx = parsed("Alert", "Available balance: Rs. 9,000.00. Rs. 75.00 was debited from your account.")
        assertEquals(-75.0, tx.amount, 0.0)
    }

    @Test
    fun `mail that is not a completed transaction is ignored`() {
        assertIgnored("Your OTP", "482913 is your OTP for a transaction of Rs 500.")
        assertIgnored("Credit Card Statement for December", "Total Amount Due Rs 5,000")
        assertIgnored("Upcoming mandate", "Rs 199.00 will be debited from your account on 15-12-26 for NETFLIX.")
        assertIgnored("Alert", "Your transaction of Rs 400 at SHOP on 12-12-26 has been declined.")
        assertIgnored("Welcome", "Thank you for registering your email address.")
        assertIgnored("Payment", "Payment of Rs 5000 has been received towards your credit card ending 1234.")
    }

    @Test
    fun `what can't be read is reported, never guessed`() {
        assertTrue(parse("Alert", "USD 12.00 was spent on your card at GITHUB on 12-12-26.") is Result.Unreadable)

        // Lazy Sync asks the model about these, so it needs the amount.
        val unclear = parse("Alert", "Regarding Rs 500 on your account.") as Result.Unreadable
        assertEquals(500.0, unclear.amount!!, 0.0)
        val foreign = parse("Alert", "USD 12.00 was spent on your card.") as Result.Unreadable
        assertNull(foreign.amount)
    }

    @Test
    fun `card bills are skipped only when the setting is on`() {
        val phrases = listOf("card bill")
        val body = "Rs 5,000.00 was debited from your account for your card bill."
        runBlocking {
            assertTrue(EmailTransactionParser.parse("Alert", body, rules, false, phrases) is Result.Parsed)
            assertTrue(EmailTransactionParser.parse("Alert", body, rules, true, phrases) is Result.Ignored)
        }
    }

    // ── ML Kit ───────────────────────────────────────────────────────────────

    @Test
    fun `ml kit finds amounts the patterns don't cover`() {
        val body = "Your account was debited 1,450.5 rupees at CAFE on 12-12-26."
        assertTrue(parse("Alert", body) is Result.Unreadable)

        val tx = parseWithMlKit(body, "1,450.5 rupees") as Result.Parsed
        assertEquals(-1450.5, tx.amount, 0.0)
        assertEquals("CAFE", tx.merchant)
    }

    @Test
    fun `the rules still choose which of ml kit's amounts is the payment`() {
        val tx = parseWithMlKit(
            "Available balance 9,000 INR. Your account was debited 75 INR.",
            "9,000 INR", "75 INR"
        ) as Result.Parsed
        assertEquals(-75.0, tx.amount, 0.0)
    }

    @Test
    fun `foreign amounts ml kit finds are not taken for rupees`() {
        assertTrue(parseWithMlKit("$12.00 was spent on your card.", "$12.00") is Result.Unreadable)
    }

    @Test
    fun `an amount both of them see is counted once, with the right value`() {
        val tx = parseWithMlKit("Rs 1,23,450.50 was debited.", "Rs 1,23") as Result.Parsed
        assertEquals(-123450.5, tx.amount, 0.0)
    }
}
