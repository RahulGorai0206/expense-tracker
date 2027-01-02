package com.myapp.expensetracker

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

/** The texts are what PP-OCRv5 really returned for sample images, slips included. */
class PaymentTextParserTest {

    private val today = LocalDate.of(2027, 1, 2)
    private fun parse(text: String) =
        PaymentTextParser.parse(text.trimIndent(), userName = "Rahul Gorai", today = today)

    @Test
    fun `google pay, money out`() {
        val draft = parse(
            """
            9:41  82%
            To SwiggyLimited
            ₹450
            Completed
            1 Jan 2027,8:42 pm
            HDFC Bank4521
            UPI transactionID
            700145228913
            To: SWIGGYLIMITED
            swiggy@axisbank
            From: RAHULG (HDFC Bank)
            """
        )
        assertEquals(450.0, draft.amount!!, 0.0)
        assertTrue(draft.isDebit)
        assertEquals("SwiggyLimited", draft.payee)
        assertEquals(LocalDate.of(2027, 1, 1), draft.date)
        assertEquals(LocalTime.of(20, 42), draft.time)
        assertEquals("700145228913", draft.reference)
        assertNull(draft.problem)
    }

    @Test
    fun `google pay, money in`() {
        val draft = parse("From Amit Sharma\n₹2,000\nCompleted\n1 Jan 2027, 9:00 am\nTo: RAHUL G\nFrom: AMIT SHARMA")
        assertEquals(false, draft.isDebit)
        assertEquals("Amit Sharma", draft.payee)
    }

    @Test
    fun `phonepe with the amount beside the name`() {
        val draft = parse(
            """
            Transaction Successful
            07:15 pmon 31 Dec2026
            Paid to
            Sri GaneshMedicals  ₹1,234.50
            Q48812345@ybl
            Debited from
            XXXXXXXX4521  ₹1,234.50
            UTR: 636512349876
            """
        )
        assertEquals(1234.5, draft.amount!!, 0.0)
        assertEquals("Sri GaneshMedicals", draft.payee)
        assertEquals(LocalDate.of(2026, 12, 31), draft.date)
        assertEquals(LocalTime.of(19, 15), draft.time)
        assertEquals("636512349876", draft.reference)
        assertTrue(draft.isDebit)
    }

    @Test
    fun `paytm money received`() {
        val draft = parse(
            """
            Money Received
            ₹2,000
            Rupees TwoThousand Only
            From
            Amit Sharma
            To
            Rahul G
            UPI RefNo: 700298761234
            02 Jan 2027,10:05 AM
            """
        )
        assertEquals(false, draft.isDebit)
        assertEquals(2000.0, draft.amount!!, 0.0)
        assertEquals("Amit Sharma", draft.payee)
        assertEquals("700298761234", draft.reference)
    }

    @Test
    fun `a bill's total beats its items, subtotal and taxes`() {
        val text = """
            SPICEGARDENRESTAURANT
            12 MG Road,Kolkata 700001
            GSTIN: 19ABCDE1234F1Z5
            Bill No: 2231  Date: 28/12/2026
            Paneer Tikka x1  280.00
            Butter Naan  ×4  200.00
            Sub Total  800.00
            CGST 2.5%  20.00
            Grand Total  ₹840.00
            """.trimIndent()
        val draft = parse(text)
        assertEquals(840.0, draft.amount!!, 0.0)
        assertEquals(LocalDate.of(2026, 12, 28), draft.date)
        assertNull(draft.payee)
        assertEquals("SPICEGARDENRESTAURANT", PaymentTextParser.headline(text))
    }

    @Test
    fun `a bill payment with a date run into its time`() {
        val draft = parse(
            """
            Bill PaymentSuccessful
            CESC Limited
            Bill Amount  Rs. 1,876.00
            ConvenienceFee  Rs. 0.00
            Total AmountPaid  Rs. 1,876.00
            Paid on  30 December 202606:12PM
            """
        )
        assertEquals(1876.0, draft.amount!!, 0.0)
        assertEquals(LocalDate.of(2026, 12, 30), draft.date)
        assertEquals(LocalTime.of(18, 12), draft.time)
    }

    @Test
    fun `a total on the line below its label`() {
        assertEquals(588.0, parse("FRESH MART\nTotal\n588.00\nThank you").amount!!, 0.0)
    }

    @Test
    fun `a misread rupee sign still marks the amount`() {
        assertEquals(588.5, parse("To Blinkit\nマ588.50").amount!!, 0.0)
        assertEquals(612.0, parse("To Blinkit\n□612").amount!!, 0.0)
    }

    @Test
    fun `google pay's rupee sign read as something else, or lost`() {
        for (sign in listOf("<", "q", "=", "≠", ":", "z", "マ", "")) {
            val paid = parse("T\nTo TARA STORES\n${sign}4,000\nPay again\nCompleted\n2 Jan 2027,4:26pm\nAxis Bank1234")
            assertEquals("sign '$sign'", 4000.0, paid.amount!!, 0.0)
            assertTrue(paid.isDebit)

            val received = parse("A\nFrom AMIT SHARMA\n${sign}2,000\nCompleted\nTo:RAHUL G\nFrom:AMIT SHARMA")
            assertEquals("sign '$sign'", 2000.0, received.amount!!, 0.0)
            assertEquals("sign '$sign'", false, received.isDebit)
        }
    }

    @Test
    fun `a label joined to the name`() {
        val draft = parse("ToTARA STORES\n<40\nCompleted")
        assertEquals("TARA STORES", draft.payee)
        assertEquals(40.0, draft.amount!!, 0.0)
        assertEquals(588.0, parse("TOTAL 588.00").amount!!, 0.0)
    }

    @Test
    fun `lone numbers that are not amounts`() {
        // A quantity, an account's last digits, and dollars.
        assertNull(parse("x4\nTo\nTara Stores\n1234\n$12").amount)
    }

    @Test
    fun `cashback and balances are not the payment`() {
        assertEquals(85.0, parse("Cashback ₹20\nTo Tea Shop\n₹85\nBalance ₹9,000").amount!!, 0.0)
    }

    @Test
    fun `numbers that aren't money are not taken as the amount`() {
        assertNull(parse("To Tea Shop\n9:41  82%\n700211110987").amount)
    }

    @Test
    fun `failed and pending payments carry a warning`() {
        assertNotNull(parse("To Blinkit\n₹612\nPayment failed").problem)
        assertNotNull(parse("To Blinkit\n₹612\nPayment is processing").problem)
    }

    @Test
    fun `dates without a year, and relative ones`() {
        assertEquals(LocalDate.of(2026, 12, 30), parse("₹5\n30 Dec, 8:42 pm").date)
        assertEquals(today, parse("₹5\nToday, 11:20 am").date)
        assertEquals(today.minusDays(1), parse("₹5\nYesterday").date)
    }

    @Test
    fun `a future date is not when it was paid`() {
        assertNull(parse("₹5\nValid until 5 Mar 2027").date)
    }

    @Test
    fun `the model's answers only count if the image says so`() {
        val text = "CESC Limited\nRs. 1,876.00\nRahul G"
        assertEquals(1876.0, PaymentTextParser.confirmedAmount("1876", text)!!, 0.0)
        assertNull(PaymentTextParser.confirmedAmount("187600", text))
        assertEquals("CESC LIMITED", PaymentTextParser.confirmedPayee("CESC LIMITED", text, "Rahul Gorai"))
        assertNull(PaymentTextParser.confirmedPayee("CESB", text, "Rahul Gorai"))
        assertNull(PaymentTextParser.confirmedPayee("RAHUL G", text, "Rahul Gorai"))
    }

    @Test
    fun `a shop that shares the user's name is still a shop`() {
        assertEquals("Rahul Stores", parse("To Rahul Stores\n₹85").payee)
    }

    @Test
    fun `reading the model's answers`() {
        assertEquals(
            PaymentAssistant.Details("CESC LIMITED", "1,876.00"),
            PaymentAssistant.parseDetails("CESC LIMITED | 1,876.00 | 30 December 2026")
        )
        assertNull(PaymentAssistant.parseDetails("I can't tell"))
        assertEquals("Health", PaymentAssistant.parseCategory("medical tests -> Health"))
        // What it says about anything it doesn't recognise.
        assertNull(PaymentAssistant.parseCategory("online store -> Shopping"))
        assertNull(PaymentAssistant.parseCategory("Health"))
        assertTrue(PaymentAssistant.shorten("x".repeat(5000)).length < 1300)
    }
}
