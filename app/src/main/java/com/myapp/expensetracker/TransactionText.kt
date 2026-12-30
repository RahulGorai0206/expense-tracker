package com.myapp.expensetracker

import java.util.concurrent.ConcurrentHashMap

/** Keyword matching shared by the email rules and categories. */
object TransactionText {

    private val keywordRegexCache = ConcurrentHashMap<String, Regex>()

    /**
     * Whole-word match, so "sent" doesn't match inside "consent". `\b` is only
     * applied where the keyword starts or ends with a word character, so
     * markers ending in punctuation ("not you?") still match.
     */
    fun keywordRegex(keyword: String): Regex =
        keywordRegexCache.getOrPut(keyword) {
            val lead = if (keyword.firstOrNull()?.isLetterOrDigit() == true) "\\b" else ""
            val trail = if (keyword.lastOrNull()?.isLetterOrDigit() == true) "\\b" else ""
            Regex(lead + Regex.escape(keyword) + trail, RegexOption.IGNORE_CASE)
        }

    /** First matching category wins; "Other" when nothing matches. */
    fun categorize(
        text: String,
        categories: Map<String, List<String>> = ExtractionRulesRepository.current().categories
    ): String = categories.entries
        .firstOrNull { (_, keywords) -> keywords.any { text.contains(it, ignoreCase = true) } }
        ?.key ?: "Other"
}
