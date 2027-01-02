package com.myapp.expensetracker

import java.time.LocalDate
import java.time.LocalTime

/** What an image says about a payment. The user checks it before it's saved. */
data class PaymentDraft(
    val amount: Double? = null,
    val payee: String? = null,
    val date: LocalDate? = null,
    val time: LocalTime? = null,
    val isDebit: Boolean = true,
    val reference: String? = null,
    val category: String = "Other",
    /** Set when the image shows a payment that didn't go through. */
    val problem: String? = null
)

/**
 * Finds a payment in text read from a screenshot or a bill.
 *
 * The amount and the direction are only ever decided here. The language model
 * can suggest others, but they are checked against the text first.
 */
object PaymentTextParser {

    private const val NUMBER = """\d{1,3}(?:,\d{2,3})+(?:\.\d{1,2})?|\d{1,7}(?:\.\d{1,2})?"""

    /**
     * ₹ is rare enough in the text reader's training that it sometimes comes out
     * as a Japanese letter or an empty box. Never as a digit, in testing.
     */
    private const val RUPEE = """(?:\brs\.?|\binr|[₹¥￥□\u3040-\u30FF\u4E00-\u9FFF])"""

    private val marked = Regex("""$RUPEE\s*($NUMBER)(?![\d])""", RegexOption.IGNORE_CASE)
    private val number = Regex("""(?<![\w.,/:\-])($NUMBER)(?![\w/:%\-]|[.,]\d)""")

    /**
     * An amount alone on its line. Google Pay's small raised ₹ is read as almost
     * anything ("<4,000", "q4,000") or not at all, so group 1 is any one
     * character that isn't a quantity, a sign or another currency.
     */
    private val alone = Regex("""^([^\d\sx×*#+\-$€£])?\s?($NUMBER)$""", RegexOption.IGNORE_CASE)

    /** Most specific first: a bill has a subtotal and taxes as well as its total. */
    private val totalLabels = listOf(
        "grand total", "total amount paid", "total paid", "amount paid", "net payable",
        "total payable", "amount payable", "net amount", "total amount", "bill total",
        "bill amount", "total"
    ).map(::phrase)

    private val notTotal = Regex(
        """sub\s*-?\s*total|total\s*(?:items?|qty|quantity|savings?|discount|tax|gst)""",
        RegexOption.IGNORE_CASE
    )
    private val notPaid = Regex(
        """balance|\bbal\b|limit|cashback|reward|discount|saved|savings|\bfee\b|\bcharges?\b|\boff\b""",
        RegexOption.IGNORE_CASE
    )

    private val moneyIn = listOf(
        "money received", "received from", "you received", "you have received",
        "credited to your", "refund", "refunded", "paid you"
    ).map(::phrase)

    private val paidTo = Regex(
        """^(?:paid\s*to|payment\s*to|sent\s*to|transferred\s*to|transfer\s*to|paying|to)\b\s*:?\s*(.*)$""",
        RegexOption.IGNORE_CASE
    )
    private val receivedFrom = Regex(
        """^(?:money\s*received\s*from|received\s*from|paid\s*by|sent\s*by|from)\b\s*:?\s*(.*)$""",
        RegexOption.IGNORE_CASE
    )

    /** The space after it is sometimes lost: "ToSURAJ STORES". Not "TOTAL". */
    private val joinedLabel = Regex("""^(To|From)(?=\p{Lu})""")

    private val failed = Regex(
        """\b(?:failed|declined|unsuccessful|cancelled)\b""", RegexOption.IGNORE_CASE
    )
    private val pending = Regex("""\b(?:pending|processing)\b""", RegexOption.IGNORE_CASE)

    private val reference = Regex(
        """(?:\bupi|\butr|\bref|\brrn|transaction)[^\n]*(?:\n[^\n]*?)?(?<!\d)(\d{12})(?!\d)""",
        RegexOption.IGNORE_CASE
    )

    /** Screen furniture and headings, never a shop's name. */
    private val heading = Regex(
        """success|complete|payment|transaction|invoice|receipt|\bbill\b|\btax\b|gstin|\border\b|welcome|\d{1,2}:\d{2}""",
        RegexOption.IGNORE_CASE
    )

    fun parse(text: String, userName: String = "", today: LocalDate = LocalDate.now()): PaymentDraft {
        val lines = text.lines()
            .map { it.trim().replace(joinedLabel, "$1 ") }
            .filter { it.isNotEmpty() }
        val isDebit = !isMoneyIn(lines)
        val (date, time) = findDate(lines, today)
        return PaymentDraft(
            amount = findAmount(lines),
            payee = findPayee(lines, isDebit, userName),
            date = date,
            time = time,
            isDebit = isDebit,
            reference = reference.find(text)?.groupValues?.get(1),
            problem = when {
                failed.containsMatchIn(text) -> "This payment looks like it failed."
                pending.containsMatchIn(text) -> "This payment may still be pending."
                else -> null
            }
        )
    }

    /** The shop's name at the top of a bill, when nothing better was found. */
    fun headline(text: String): String? = text.lines()
        .map { it.substringBefore(TextRecognizer.COLUMN_GAP).trim() }
        .firstOrNull { line -> line.count(Char::isLetter) >= 3 && !heading.containsMatchIn(line) }
        ?.take(60)

    /** [name] only if the image really says it. */
    fun confirmedPayee(name: String, text: String, userName: String): String? =
        name.trim().trim('.', ',', ':', '-').takeIf {
            it.count(Char::isLetter) >= 2 && it.length <= 60 &&
                compact(it) in compact(text) && !isUser(it, userName)
        }

    /** [value] only if that exact number is in the image. */
    fun confirmedAmount(value: String, text: String): Double? {
        val wanted = Regex(NUMBER).find(value)?.value?.let(::toAmount) ?: return null
        val present = (marked.findAll(text) + number.findAll(text)).map { toAmount(it.groupValues[1]) }
        return wanted.takeIf { it in present }
    }

    private fun findAmount(lines: List<String>): Double? {
        for (label in totalLabels) {
            // Last, because a bill's real total is at the bottom.
            val at = lines.indexOfLast { label.containsMatchIn(it) && !notTotal.containsMatchIn(it) }
            if (at < 0) continue
            amountsIn(lines[at]).lastOrNull()?.let { return it }
            // The label on one line and its value alone on the next.
            lines.getOrNull(at + 1)?.takeIf { it.none(Char::isLetter) || marked.containsMatchIn(it) }
                ?.let { amountsIn(it).firstOrNull() }?.let { return it }
        }
        return lines.getOrNull(paymentLine(lines))?.let { line ->
            val digits = marked.find(line)?.groupValues?.get(1)
                ?: alone.find(line)?.groupValues?.get(2)
            digits?.let(::toAmount)
        }
    }

    /** Where the payment's amount is when nothing is labelled as a total, or -1. */
    private fun paymentLine(lines: List<String>): Int {
        fun usable(i: Int) = !notPaid.containsMatchIn(lines[i])

        // Right under the name is where payment apps put it, so there it
        // doesn't need a ₹ at all.
        val name = lines.indexOfFirst { isNamed(paidTo, it) || isNamed(receivedFrom, it) }
        if (name >= 0 && name + 1 < lines.size && usable(name + 1) && alone.matches(lines[name + 1])) {
            return name + 1
        }
        val withSign = lines.indices.firstOrNull { usable(it) && marked.containsMatchIn(lines[it]) }
        return withSign ?: lines.indices.firstOrNull {
            usable(it) && alone.find(lines[it])?.groups?.get(1) != null
        } ?: -1
    }

    private fun isNamed(label: Regex, line: String) =
        label.find(line)?.groupValues?.get(1)?.any(Char::isLetter) == true

    private fun amountsIn(line: String): List<Double> {
        val withSign = marked.findAll(line).mapNotNull { toAmount(it.groupValues[1]) }.toList()
        return withSign.ifEmpty {
            number.findAll(line).mapNotNull { toAmount(it.groupValues[1]) }.toList()
        }
    }

    private fun toAmount(digits: String): Double? =
        digits.replace(",", "").toDoubleOrNull()?.takeIf { it > 0.0 }

    private fun isMoneyIn(lines: List<String>): Boolean {
        if (lines.any { line -> moneyIn.any { it.containsMatchIn(line) } }) return true
        // Google Pay puts "From Amit" above the amount for money in, "To Amit"
        // for money out. Below the amount, both appear either way.
        val first = lines.take(paymentLine(lines).coerceAtLeast(0))
            .firstOrNull { paidTo.matches(it) || receivedFrom.matches(it) } ?: return false
        return receivedFrom.matches(first)
    }

    private fun findPayee(lines: List<String>, isDebit: Boolean, userName: String): String? {
        val label = if (isDebit) paidTo else receivedFrom
        // Each row can have the amount in a second column.
        val names = lines.map { it.substringBefore(TextRecognizer.COLUMN_GAP).trim() }
        names.forEachIndexed { i, line ->
            val rest = label.find(line)?.groupValues?.get(1) ?: return@forEachIndexed
            val name = rest.ifBlank { names.getOrNull(i + 1).orEmpty() }.trim()
            val usable = name.count(Char::isLetter) >= 2 && '@' !in name &&
                !name.startsWith("your", ignoreCase = true) && !isUser(name, userName)
            if (usable) return name.take(60)
        }
        return null
    }

    /** "RAHUL G" is Rahul Gorai; "Rahul Stores" isn't. */
    private fun isUser(name: String, userName: String): Boolean {
        fun words(text: String) =
            text.lowercase().split(Regex("""[^\p{L}]+""")).filter { it.isNotEmpty() }

        val user = words(userName.trim())
        val parts = words(name.substringBefore('('))
        if (user.isEmpty() || parts.isEmpty()) return false
        if (compact(name) == compact(userName)) return true
        return parts.any { it in user } && parts.all { it.length == 1 || it in user }
    }

    private const val MONTHS = "jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec"
    private val dayFirst = Regex(
        """(?<!\d)(\d{1,2})(?:st|nd|rd|th)?[\s\-]*($MONTHS)[a-z]*\.?[\s,\-']*(20\d{2})?""",
        RegexOption.IGNORE_CASE
    )
    private val monthFirst = Regex(
        """\b($MONTHS)[a-z]*\.?\s*(\d{1,2})(?:st|nd|rd|th)?,?\s*(20\d{2})""", RegexOption.IGNORE_CASE
    )
    private val numeric = Regex("""(?<![\d/.\-])(\d{1,2})[/.\-](\d{1,2})[/.\-](20\d{2}|\d{2}(?!\d))""")
    private val clock = Regex("""(?<!\d)(\d{1,2}):(\d{2})(?::\d{2})?\s*([ap])?\.?m?""", RegexOption.IGNORE_CASE)

    private fun findDate(lines: List<String>, today: LocalDate): Pair<LocalDate?, LocalTime?> {
        for (line in lines) {
            val (date, rest) = dateIn(line, today) ?: continue
            if (date.isAfter(today)) continue
            // Same line only: the phone's own clock is at the top of a screenshot.
            return date to timeIn(rest)
        }
        return null to null
    }

    /** The date in [line], and what's left of the line without it. */
    private fun dateIn(line: String, today: LocalDate): Pair<LocalDate, String>? {
        fun month(name: String) = MONTHS.split('|').indexOf(name.lowercase()) + 1
        fun date(year: Int, month: Int, day: Int) = runCatching { LocalDate.of(year, month, day) }.getOrNull()

        monthFirst.find(line)?.let { m ->
            val (name, day, year) = m.destructured
            date(year.toInt(), month(name), day.toInt())?.let { return it to line.removeRange(m.range) }
        }
        dayFirst.find(line)?.let { m ->
            val (day, name, year) = m.destructured
            val rest = line.removeRange(m.range)
            if (year.isNotEmpty()) {
                date(year.toInt(), month(name), day.toInt())?.let { return it to rest }
            } else if (clock.containsMatchIn(rest)) {
                date(today.year, month(name), day.toInt())
                    ?.let { if (it.isAfter(today)) it.minusYears(1) else it }
                    ?.let { return it to rest }
            }
        }
        numeric.find(line)?.let { m ->
            val (day, month, year) = m.destructured
            val fullYear = year.toInt().let { if (it < 100) 2000 + it else it }
            date(fullYear, month.toInt(), day.toInt())?.let { return it to line.removeRange(m.range) }
        }
        Regex("""\b(today|yesterday)\b""", RegexOption.IGNORE_CASE).find(line)?.let { m ->
            val days = if (m.value.equals("today", ignoreCase = true)) 0L else 1L
            return today.minusDays(days) to line.removeRange(m.range)
        }
        return null
    }

    private fun timeIn(text: String): LocalTime? {
        val (hours, minutes, half) = clock.find(text)?.destructured ?: return null
        val hour = hours.toInt().let {
            when {
                half.isEmpty() -> it
                half.equals("p", ignoreCase = true) -> if (it < 12) it + 12 else it
                else -> if (it == 12) 0 else it
            }
        }
        return runCatching { LocalTime.of(hour, minutes.toInt()) }.getOrNull()
    }

    private fun phrase(words: String) =
        Regex("""\b${words.replace(" ", """\s*""")}\b""", RegexOption.IGNORE_CASE)

    private fun compact(text: String) = text.lowercase().filter { it.isLetterOrDigit() }
}
