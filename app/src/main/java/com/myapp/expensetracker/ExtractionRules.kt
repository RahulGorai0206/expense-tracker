package com.myapp.expensetracker

import android.content.Context
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The SMS parsing rules, loaded from a versioned file rather than compiled in,
 * so filters can be corrected without shipping an APK.
 *
 * Every field is nullable at the parse boundary: this file can be edited in a
 * public repo, and a malformed or hostile edit must be rejected rather than
 * disabling transaction detection on someone's phone.
 */
data class ExtractionRulesFile(
    val schemaVersion: Int? = null,
    val version: Int? = null,
    val releasedAt: String? = null,
    val notes: String? = null,
    val spendKeywords: List<String?>? = null,
    val receiveKeywords: List<String?>? = null,
    val weakDirectionKeywords: List<String?>? = null,
    val otpPhrases: List<String?>? = null,
    val nonTransactionalPhrases: List<String?>? = null,
    val txnDisqualifiers: List<String?>? = null,
    val creditCardBillPhrases: List<String?>? = null,
    val amountPatterns: List<String?>? = null,
    val balanceLookback: Int? = null,
    // Element types are nullable throughout: Gson bypasses Kotlin's null checks,
    // so a hand-edited `[null]` in the published file would otherwise NPE here.
    val categories: Map<String, List<String?>?>? = null,
    val email: EmailRulesFile? = null
)

/** The "email" section: rules for bank emails, kept apart from the SMS ones. */
data class EmailRulesFile(
    val footerMarkers: List<String?>? = null,
    val ignoredSubjectPhrases: List<String?>? = null,
    val ignoredPhrases: List<String?>? = null,
    val debitPhrases: List<String?>? = null,
    val creditPhrases: List<String?>? = null,
    val weakDebitPhrases: List<String?>? = null,
    val amountPatterns: List<String?>? = null,
    val nonAmountWords: List<String?>? = null,
    val nonAmountLookback: Int? = null,
    val merchantLabels: List<String?>? = null,
    val merchantPatterns: List<String?>? = null,
    val rejectedMerchantWords: List<String?>? = null,
    val referencePatterns: List<String?>? = null
)

data class EmailRules(
    val footerMarkers: List<String> = emptyList(),
    val ignoredSubjectPhrases: List<String> = emptyList(),
    val ignoredPhrases: List<String> = emptyList(),
    val debitPhrases: List<String>,
    val creditPhrases: List<String>,
    /** Suggest a debit, but lose to any phrase from the two lists above. */
    val weakDebitPhrases: List<String> = emptyList(),
    val amountPatterns: List<Regex>,
    /** Words just before an amount that mean it's a balance or limit. */
    val nonAmountWords: List<String> = emptyList(),
    val nonAmountLookback: Int = 30,
    val merchantLabels: List<String> = emptyList(),
    val merchantPatterns: List<Regex> = emptyList(),
    val rejectedMerchantWords: List<String> = emptyList(),
    val referencePatterns: List<Regex> = emptyList()
)

/** A validated, ready-to-use rule set. */
data class ExtractionRules(
    val version: Int,
    val releasedAt: String,
    val spendKeywords: List<String>,
    val receiveKeywords: List<String>,
    /**
     * Keywords that prove a transaction happened but not which way the money
     * went ("txn", "payment", "transferred"). They stay in the spend/receive
     * lists so a message carrying nothing else still gets a direction, but they
     * lose to an unambiguous marker when both directions match.
     */
    val weakDirectionKeywords: List<String>,
    val otpPhrases: List<String>,
    val nonTransactionalPhrases: List<String>,
    val txnDisqualifiers: List<String>,
    val creditCardBillPhrases: List<String>,
    val amountPatterns: List<Regex>,
    val balanceLookback: Int,
    val categories: Map<String, List<String>>,
    /** Null when the file predates email support; email mode then can't parse. */
    val email: EmailRules? = null
)

object ExtractionRulesParser {

    const val SUPPORTED_SCHEMA_VERSION = 1

    private const val MAX_PATTERNS = 32
    private const val MAX_PATTERN_LENGTH = 300
    private const val MAX_TERMS_PER_LIST = 500

    sealed interface Result {
        data class Success(val rules: ExtractionRules) : Result
        data class Failure(val reason: String) : Result
    }

    fun parse(json: String): Result {
        val file = try {
            Gson().fromJson(json, ExtractionRulesFile::class.java)
        } catch (e: Exception) {
            return Result.Failure("File isn't valid JSON.")
        } ?: return Result.Failure("File is empty.")

        val schema = file.schemaVersion ?: 0
        if (schema > SUPPORTED_SCHEMA_VERSION) {
            return Result.Failure(
                "Rules use format v$schema; this app understands up to v$SUPPORTED_SCHEMA_VERSION. Update the app first."
            )
        }

        val version = file.version
            ?: return Result.Failure("Rules are missing a version number.")

        // Detection breaks entirely without these two, so they are mandatory.
        val spend = file.spendKeywords.clean()
        if (spend.isEmpty()) return Result.Failure("No spend keywords defined.")
        val receive = file.receiveKeywords.clean()
        if (receive.isEmpty()) return Result.Failure("No receive keywords defined.")

        val rawPatterns = file.amountPatterns.clean()
        if (rawPatterns.isEmpty()) return Result.Failure("No amount patterns defined.")
        val patterns = try {
            compile(rawPatterns, "An amount pattern")
        } catch (e: InvalidPattern) {
            return Result.Failure(e.reason)
        }

        val lookback = file.balanceLookback ?: 15
        if (lookback !in 0..200) return Result.Failure("balanceLookback is out of range.")

        val categories = file.categories.orEmpty()
            .mapValues { (_, keywords) -> keywords.clean() }
            .filterValues { it.isNotEmpty() }

        val email = try {
            file.email?.let(::parseEmail)
        } catch (e: InvalidPattern) {
            return Result.Failure(e.reason)
        }

        return Result.Success(
            ExtractionRules(
                version = version,
                releasedAt = file.releasedAt?.takeIf { it.isNotBlank() } ?: "unknown",
                spendKeywords = spend,
                receiveKeywords = receive,
                // Optional: absent in v1 files, and an old app reading a newer
                // file simply ignores it and keeps the pre-tie-break behaviour.
                weakDirectionKeywords = file.weakDirectionKeywords.clean(),
                otpPhrases = file.otpPhrases.clean(),
                nonTransactionalPhrases = file.nonTransactionalPhrases.clean(),
                txnDisqualifiers = file.txnDisqualifiers.clean(),
                creditCardBillPhrases = file.creditCardBillPhrases.clean(),
                amountPatterns = patterns,
                balanceLookback = lookback,
                categories = categories,
                email = email
            )
        )
    }

    private class InvalidPattern(val reason: String) : Exception(reason)

    private fun parseEmail(file: EmailRulesFile): EmailRules {
        val debit = file.debitPhrases.clean()
        val credit = file.creditPhrases.clean()
        if (debit.isEmpty() || credit.isEmpty()) {
            throw InvalidPattern("Email rules need debit and credit phrases.")
        }
        val amounts = compile(file.amountPatterns.clean(), "An email amount pattern")
        if (amounts.isEmpty()) throw InvalidPattern("Email rules need an amount pattern.")
        val lookback = file.nonAmountLookback ?: 30
        if (lookback !in 0..200) throw InvalidPattern("nonAmountLookback is out of range.")

        return EmailRules(
            footerMarkers = file.footerMarkers.clean(),
            ignoredSubjectPhrases = file.ignoredSubjectPhrases.clean(),
            ignoredPhrases = file.ignoredPhrases.clean(),
            debitPhrases = debit,
            creditPhrases = credit,
            weakDebitPhrases = file.weakDebitPhrases.clean(),
            amountPatterns = amounts,
            nonAmountWords = file.nonAmountWords.clean(),
            nonAmountLookback = lookback,
            merchantLabels = file.merchantLabels.clean(),
            merchantPatterns = compile(file.merchantPatterns.clean(), "An email merchant pattern"),
            rejectedMerchantWords = file.rejectedMerchantWords.clean(),
            referencePatterns = compile(file.referencePatterns.clean(), "An email reference pattern")
        )
    }

    /** Compiles [raw]; every pattern must expose its value as group 1. */
    private fun compile(raw: List<String>, what: String): List<Regex> {
        if (raw.size > MAX_PATTERNS) throw InvalidPattern("$what list is too long.")
        return raw.map { pattern ->
            if (pattern.length > MAX_PATTERN_LENGTH) {
                throw InvalidPattern("$what is unreasonably long.")
            }
            val compiled = try {
                Regex(pattern, RegexOption.IGNORE_CASE)
            } catch (e: Exception) {
                throw InvalidPattern("$what isn't a valid regex.")
            }
            if (compiled.toPattern().matcher("").groupCount() < 1) {
                throw InvalidPattern("$what has no capture group.")
            }
            compiled
        }
    }

    private fun List<String?>?.clean(): List<String> =
        orEmpty().mapNotNull { it?.trim()?.takeIf { t -> t.isNotBlank() } }
            .take(MAX_TERMS_PER_LIST)
}

/**
 * Holds the rule set currently in force. Initialised once at app startup so the
 * broadcast receivers, which construct [TransactionExtractor] on the fly, don't
 * each need a Context.
 */
object ExtractionRulesRepository {

    @Volatile
    private var cached: ExtractionRules? = null

    /** Never null: falls back to the compiled-in defaults before initialisation. */
    fun current(): ExtractionRules = cached ?: DefaultExtractionRules.rules

    /** Test seam: installs a rule set directly, bypassing asset/file loading. */
    internal fun install(rules: ExtractionRules?) {
        cached = rules
    }

    fun initialize(context: Context) {
        val appContext = context.applicationContext
        val active = runCatching {
            RemoteResourceLoader.readActive(appContext, RemoteResource.EXTRACTION_RULES)
        }.getOrNull() ?: return

        when (val result = ExtractionRulesParser.parse(active)) {
            is ExtractionRulesParser.Result.Success ->
                cached = newerOf(result.rules, bundledRules(appContext))

            is ExtractionRulesParser.Result.Failure -> {
                AppLog.e("ExtractionRules", "Active rules rejected: ${result.reason}")
                // A previously downloaded file has gone bad — drop back to the
                // baseline that shipped with this build.
                RemoteResourceLoader.revertToBundled(appContext, RemoteResource.EXTRACTION_RULES)
                bundledRules(appContext)?.let { cached = it }
            }
        }
    }

    private fun bundledRules(context: Context): ExtractionRules? = runCatching {
        RemoteResourceLoader.readBundled(context, RemoteResource.EXTRACTION_RULES)
    }.getOrNull()?.let {
        (ExtractionRulesParser.parse(it) as? ExtractionRulesParser.Result.Success)?.rules
    }

    /**
     * A download made before an app update must not outrank the newer rules the
     * update shipped with; it would also hide sections it knows nothing about.
     */
    internal fun newerOf(active: ExtractionRules, bundled: ExtractionRules?): ExtractionRules =
        if (bundled != null && bundled.version > active.version) bundled else active

    sealed interface UpdateOutcome {
        data class Updated(val from: Int, val to: Int, val releasedAt: String) : UpdateOutcome
        data class AlreadyCurrent(val version: Int) : UpdateOutcome
        data class Failed(val reason: String) : UpdateOutcome
    }

    /** Fetches the published rules and adopts them only if they validate. */
    suspend fun update(context: Context): UpdateOutcome = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val previous = current()

        val fetched = RemoteResourceLoader.fetch(RemoteResource.EXTRACTION_RULES) { text ->
            ExtractionRulesParser.parse(text) is ExtractionRulesParser.Result.Success
        }

        val text = fetched.getOrElse { error ->
            return@withContext UpdateOutcome.Failed(
                error.message ?: "Could not download the rules."
            )
        }

        when (val parsed = ExtractionRulesParser.parse(text)) {
            is ExtractionRulesParser.Result.Failure ->
                UpdateOutcome.Failed(parsed.reason)

            is ExtractionRulesParser.Result.Success -> {
                if (parsed.rules.version < previous.version) {
                    return@withContext UpdateOutcome.Failed(
                        "Published rules (v${parsed.rules.version}) are older than the ones in use (v${previous.version})."
                    )
                }
                if (parsed.rules.version == previous.version) {
                    return@withContext UpdateOutcome.AlreadyCurrent(previous.version)
                }
                RemoteResourceLoader.persist(appContext, RemoteResource.EXTRACTION_RULES, text)
                cached = parsed.rules
                UpdateOutcome.Updated(
                    from = previous.version,
                    to = parsed.rules.version,
                    releasedAt = parsed.rules.releasedAt
                )
            }
        }
    }

    fun revert(context: Context) {
        val appContext = context.applicationContext
        RemoteResourceLoader.revertToBundled(appContext, RemoteResource.EXTRACTION_RULES)
        cached = null
        initialize(appContext)
    }
}
