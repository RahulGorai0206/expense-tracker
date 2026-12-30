package com.myapp.expensetracker

import kotlin.math.roundToLong

/**
 * Reads a bank's transaction email. Pure text in, result out, so every rule can
 * be unit tested against sample emails. ML Kit is passed in for the same reason.
 *
 * What makes them awkward: footers full of words like "OTP" and "credit card",
 * lines wrapped mid-sentence, and details laid out as tables.
 */
object EmailTransactionParser {

    sealed interface Result {
        data class Parsed(
            /** Negative for money out, as everywhere in the app. */
            val amount: Double,
            val merchant: String?,
            val reference: String?,
            /** Cleaned text, short enough to show as the original message. */
            val text: String
        ) : Result

        /** Not a transaction: OTP, statement, offer, declined payment. */
        data class Ignored(val reason: String) : Result

        /** Looks like a transaction but something needed is missing. */
        data class Unreadable(
            val reason: String,
            /** The amount alone, unsigned, when only its direction is unclear. */
            val amount: Double? = null,
            val merchant: String? = null,
            val text: String = ""
        ) : Result
    }

    private enum class Direction { DEBIT, CREDIT }

    private const val MAX_TEXT = 500

    /** How far from an amount a debit/credit phrase may be and still describe it. */
    private const val DIRECTION_REACH = 120

    private val url = Regex("""<?https?://\S+>?""", RegexOption.IGNORE_CASE)
    private val imageTag = Regex("""\[(?:image|cid):?[^\]]*]""", RegexOption.IGNORE_CASE)
    private val invisible = Regex("[\\u200B-\\u200F\\u2060\\uFEFF\\u00AD\\u034F]")
    private val spaces = Regex("""[ \t\u00A0]+""")
    private val whitespace = Regex("""\s+""")

    /**
     * @param findMoney where amounts of money are in a text. The app passes
     * [MlKitMoneyFinder]; the rules' own amount patterns add any it misses.
     */
    suspend fun parse(
        subject: String,
        body: String,
        rules: EmailRules,
        ignoreCardBills: Boolean = false,
        cardBillPhrases: List<String> = emptyList(),
        findMoney: suspend (String) -> List<IntRange> = { emptyList() }
    ): Result {
        val cleanSubject = clean(subject).replace(whitespace, " ").trim()
        rules.ignoredSubjectPhrases.firstOrNull { it.isIn(cleanSubject) }?.let {
            return Result.Ignored("Subject mentions \"$it\"")
        }

        val lines = cutFooter(clean(body), rules)
        // Mail clients wrap prose at ~76 characters, splitting phrases in two.
        val flat = "$cleanSubject. ${lines.replace(whitespace, " ").trim()}"

        rules.ignoredPhrases.firstOrNull { it.isIn(flat) }?.let {
            return Result.Ignored("Mentions \"$it\"")
        }
        if (ignoreCardBills) {
            cardBillPhrases.firstOrNull { it.isIn(flat) }?.let {
                return Result.Ignored("Credit card bill")
            }
        }

        val amounts = findAmounts(flat, findMoney(flat), rules)
        if (amounts.isEmpty()) {
            val mentionsMovement = (rules.debitPhrases + rules.creditPhrases).any { it.isIn(flat) }
            return if (mentionsMovement) {
                Result.Unreadable("No rupee amount found")
            } else {
                Result.Ignored("Not a transaction")
            }
        }

        // The first amount something is said to have happened to: later ones are
        // usually balances, fees or offers.
        val match = amounts.firstNotNullOfOrNull { found ->
            directionFor(flat, found.range, rules)?.let { found to it }
        } ?: return Result.Unreadable(
            reason = "Couldn't tell if money went in or out",
            amount = amounts.first().value,
            merchant = findMerchant(lines, flat, rules),
            text = flat.take(MAX_TEXT)
        )

        val (found, direction) = match
        return Result.Parsed(
            amount = if (direction == Direction.DEBIT) -found.value else found.value,
            merchant = findMerchant(lines, flat, rules),
            reference = rules.referencePatterns.firstNotNullOfOrNull {
                it.find(flat)?.groupValues?.get(1)
            },
            text = flat.take(MAX_TEXT)
        )
    }

    private fun clean(text: String): String = text
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .replace(invisible, "")
        .replace(imageTag, " ")
        .replace(url, " ")
        // Plain-text versions of HTML mail mark bold as *text*.
        .replace("*", "")
        .replace(spaces, " ")

    /** Cuts at the first footer marker, unless no amount has appeared by then. */
    private fun cutFooter(text: String, rules: EmailRules): String {
        val searchable = text.replace('\n', ' ')
        val cut = rules.footerMarkers
            .mapNotNull { marker ->
                TransactionText.keywordRegex(marker).findAll(searchable)
                    .map { it.range.first }
                    .firstOrNull { at ->
                        rules.amountPatterns.any { it.containsMatchIn(searchable.substring(0, at)) }
                    }
            }
            .minOrNull() ?: return text
        return text.substring(0, cut)
    }

    private class Amount(val value: Double, val range: IntRange)

    private val rupeeMarker = Regex("""(?<![a-z])(?:rs|inr|rupees?)(?![a-z])|₹""", RegexOption.IGNORE_CASE)
    private val number = Regex("""\d+(?:,\d+)*(?:\.\d{1,2})?""")

    /**
     * [money] marks where ML Kit saw an amount. The digits are read from the
     * text itself: its own parts turn "450.5" into 450 and 5 hundredths.
     */
    private fun findAmounts(
        text: String,
        money: List<IntRange>,
        rules: EmailRules
    ): List<Amount> {
        val fromPatterns = rules.amountPatterns
            .flatMap { it.findAll(text) }
            .map { it.range to it.groupValues[1] }
        val fromMlKit = money.mapNotNull { range ->
            if (range.isEmpty() || range.first < 0 || range.last >= text.length) return@mapNotNull null
            val found = text.substring(range)
            // It reports every currency; $12 must not become ₹12.
            if (!rupeeMarker.containsMatchIn(found)) return@mapNotNull null
            number.find(found)?.let { range to it.value }
        }.filter { (range, _) ->
            fromPatterns.none { (known, _) -> known.first <= range.last && range.first <= known.last }
        }

        return (fromPatterns + fromMlKit)
            .sortedBy { (range, _) -> range.first }
            .mapNotNull { (range, digits) ->
                val value = digits.replace(",", "").toDoubleOrNull()
                    ?.let { (it * 100).roundToLong() / 100.0 }
                    ?.takeIf { it > 0.0 } ?: return@mapNotNull null
                val start = range.first
                val before = text.substring((start - rules.nonAmountLookback).coerceAtLeast(0), start)
                    // Only this sentence: a balance mentioned in the last one
                    // says nothing about this amount.
                    .substringAfterLast(". ")
                if (rules.nonAmountWords.any { it.isIn(before) }) null else Amount(value, range)
            }
    }

    private fun directionFor(text: String, amount: IntRange, rules: EmailRules): Direction? {
        fun nearest(phrases: List<Pair<String, Direction>>): Direction? = phrases
            .flatMap { (phrase, direction) ->
                TransactionText.keywordRegex(phrase).findAll(text).map { hit ->
                    val gap = if (hit.range.first > amount.last) {
                        hit.range.first - amount.last
                    } else {
                        amount.first - hit.range.last
                    }
                    Triple(gap, -phrase.length, direction)
                }
            }
            .filter { it.first <= DIRECTION_REACH }
            // Equal distance goes to the longer phrase, so "credited to
            // beneficiary" (money out) beats the "credited" inside it.
            .minWithOrNull(compareBy({ it.first }, { it.second }))
            ?.third

        return nearest(
            rules.debitPhrases.map { it to Direction.DEBIT } +
                rules.creditPhrases.map { it to Direction.CREDIT }
        ) ?: nearest(rules.weakDebitPhrases.map { it to Direction.DEBIT })
    }

    private fun findMerchant(lines: String, flat: String, rules: EmailRules): String? {
        // "Merchant Name: SWIGGY", with the value on the same line or the next.
        val labelled = rules.merchantLabels.asSequence().mapNotNull { label ->
            Regex(
                """^\W*${Regex.escape(label)}[ ]*(?::|-|\n)\s*(\S[^\n]*)""",
                setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE)
            ).find(lines)?.groupValues?.get(1)
        }
        val inProse = rules.merchantPatterns.asSequence()
            .flatMap { it.findAll(flat) }
            .map { it.groupValues[1] }
        return (labelled + inProse).firstNotNullOfOrNull { tidyMerchant(it, rules) }
    }

    private fun tidyMerchant(raw: String, rules: EmailRules): String? {
        var name = raw.trim()
        // "UPI/P2M/434512345678/SWIGGY LIMITED": the payee follows the number.
        if (name.count { it == '/' } >= 2) {
            val parts = name.split('/').map { it.trim() }
            val number = parts.indexOfFirst { part -> part.length >= 6 && part.all(Char::isDigit) }
            name = parts.drop(number + 1).firstOrNull { part -> part.count(Char::isLetter) >= 3 }
                ?: return null
        }
        name = name.replace(whitespace, " ").trim(' ', '.', ',', '-', ':', '(', ')').take(60).trim()
        if (name.count(Char::isLetter) < 2) return null
        if (rules.rejectedMerchantWords.any { it.isIn(name) }) return null
        return name
    }

    private fun String.isIn(text: String): Boolean =
        TransactionText.keywordRegex(this).containsMatchIn(text)
}
