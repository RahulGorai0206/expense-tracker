package com.myapp.expensetracker

/**
 * Emergency floor used only if the bundled asset can't be read at all — an
 * unreachable state in a correctly built APK, but detection must never die
 * outright.
 *
 * Deliberately minimal rather than a copy of `rules/extraction-rules.json`:
 * duplicating the real rule set here would guarantee the two drift apart, which
 * is exactly what moving them into a file was meant to avoid.
 */
object DefaultExtractionRules {
    val rules = ExtractionRules(
        version = 0,
        releasedAt = "built-in",
        creditCardBillPhrases = listOf("total amount due", "minimum amount due"),
        categories = emptyMap(),
        email = EmailRules(
            ignoredSubjectPhrases = listOf("otp", "statement"),
            debitPhrases = listOf("debited", "spent", "withdrawn", "deducted"),
            creditPhrases = listOf("credited", "received", "refunded"),
            amountPatterns = listOf(
                Regex("""(?:Rs\.?|INR|₹)\s*(\d+(?:,\d+)*(?:\.\d{1,2})?)""", RegexOption.IGNORE_CASE),
                Regex("""(?<![\w.,/-])(\d+(?:,\d+)*(?:\.\d{1,2})?)\s*(?:(?:rupees?|rs|inr)\b(?!\s*[.:]?\s*\d)|/-)""", RegexOption.IGNORE_CASE)
            ),
            nonAmountWords = listOf("bal", "balance", "limit")
        )
    )
}
