package com.myapp.expensetracker

import android.content.Context
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.SamplerConfig

/**
 * Asks Qwen3 0.6B small questions about payments, on the phone.
 *
 * It is never asked whether money went in or out: in testing it got about a
 * third of the unclear cases wrong. Callers check names and amounts against the
 * original text.
 */
class PaymentAssistant private constructor(private val engine: Engine) : AutoCloseable {

    data class Details(val payee: String, val amount: String)

    /** Who was paid and how much, from text read off a screenshot or bill. */
    fun details(text: String): Details? = ask(DETAILS, DETAILS_EXAMPLES, shorten(text))
        ?.let(::parseDetails)

    /** A category for a shop's name, or null when it has no reliable answer. */
    fun category(payee: String): String? = ask(CATEGORY, CATEGORY_EXAMPLES, payee)
        ?.let(::parseCategory)

    private fun ask(
        instruction: String,
        examples: List<Pair<String, String>>,
        question: String
    ): String? = try {
        engine.createConversation(
            ConversationConfig(
                systemInstruction = Contents.of(instruction),
                // As earlier turns of the chat: given in one message, it
                // comments on the examples instead of answering.
                initialMessages = examples.flatMap { (asked, answered) ->
                    listOf(Message.user(asked), Message.model(answered))
                },
                samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 0.0),
                maxOutputToken = MAX_ANSWER_TOKENS
            )
        ).use { chat ->
            chat.sendMessage(question).contents.contents
                .filterIsInstance<Content.Text>().joinToString("") { it.text }.trim()
        }
    } catch (e: Exception) {
        Log.w(TAG, "No answer: ${e.javaClass.simpleName}")
        null
    }

    override fun close() = engine.close()

    companion object {
        private const val TAG = "PaymentAssistant"
        private const val MAX_ANSWER_TOKENS = 60

        /** What the model file was built for, answer included. */
        private const val MAX_TOKENS = 1280
        private const val MAX_TEXT = 1200

        /** Null if the model isn't downloaded or can't run here. Takes a second or more. */
        fun open(context: Context): PaymentAssistant? {
            val model = AiModel.ASSISTANT
            if (!model.isInstalled(context)) return null
            return try {
                val engine = Engine(
                    EngineConfig(
                        modelPath = model.file(context, model.files.single().name).path,
                        backend = Backend.CPU(),
                        maxNumTokens = MAX_TOKENS,
                        cacheDir = context.cacheDir.path
                    )
                )
                try {
                    engine.initialize()
                } catch (e: Throwable) {
                    engine.close()
                    throw e
                }
                PaymentAssistant(engine)
            } catch (e: Throwable) {
                // Includes a missing native library, which is an Error.
                Log.w(TAG, "Couldn't start: ${e.javaClass.simpleName}")
                null
            }
        }

        /** The shop is at the top of a bill and the total at the bottom. */
        internal fun shorten(text: String): String =
            if (text.length <= MAX_TEXT) text
            else text.take(MAX_TEXT / 2) + "\n" + text.takeLast(MAX_TEXT / 2)

        internal fun parseDetails(answer: String): Details? {
            val parts = answer.lineSequence().first().split('|').map { it.trim() }
            return if (parts.size >= 2) Details(parts[0], parts[1]) else null
        }

        /** "Shopping" is what it says when it doesn't know, so that counts as no answer. */
        internal fun parseCategory(answer: String): String? =
            answer.lineSequence().first().substringAfterLast("->", "").trim()
                .takeIf { it in CATEGORIES }

        private val CATEGORIES =
            setOf("Dining", "Transport", "Groceries", "Bills", "Entertainment", "Health")

        private const val DETAILS =
            "You read text from payment screenshots and bills. Reply with one line: " +
                "who was paid or who sent the money | final total | date"

        private val DETAILS_EXAMPLES = listOf(
            "To Apollo Pharmacy\n₹320\nCompleted\n4 Mar 2026, 6:10 pm\nFrom: SURESH K (ICICI Bank)" to
                "Apollo Pharmacy | 320 | 4 Mar 2026",
            "Money Received\n₹1,500\nFrom\nNeha Verma\nTo\nSuresh Kumar\n12 Feb 2026, 9:30 AM" to
                "Neha Verma | 1,500 | 12 Feb 2026",
            "FRESH MART\nDate: 05/03/2026\nRice 5kg  410.00\nOil 1L  150.00\nSub Total  560.00\nGrand Total  588.00" to
                "FRESH MART | 588.00 | 05/03/2026"
        )

        private const val CATEGORY =
            "For each payee in India, say what it is in a few words, then its category. " +
                "Dining = food and restaurants. Transport = taxi, fuel, train, bus. " +
                "Groceries = food shops. Shopping = clothes, electronics, online stores. " +
                "Bills = phone, internet, electricity, rent. Entertainment = films, music, games. " +
                "Health = medicine, doctors, tests. Other = a person, or unclear."

        private val CATEGORY_EXAMPLES = listOf(
            "Domino's Pizza" to "pizza restaurant -> Dining",
            "Priya Singh" to "a person -> Other",
            "Gupta Kirana" to "grocery shop -> Groceries",
            "Ola Cabs" to "taxi app -> Transport",
            "Hotel Saravana" to "restaurant -> Dining",
            "Spotify" to "music app -> Entertainment",
            "Shree Traders" to "unclear -> Other",
            "City Hospital" to "hospital -> Health",
            "Vodafone Idea" to "phone company -> Bills",
            "Flipkart" to "online store -> Shopping",
            "Tea Junction" to "tea shop -> Dining",
            "HP Petrol" to "fuel station -> Transport",
            "INOX" to "cinema -> Entertainment",
            "Tata Power" to "electricity company -> Bills",
            "Zepto" to "grocery app -> Groceries",
            "Wellness Chemist" to "medicine shop -> Health",
            "Westside" to "clothes shop -> Shopping",
            "Arjun Das" to "a person -> Other",
            "Hotstar" to "video app -> Entertainment",
            "Thyrocare" to "medical tests -> Health"
        )
    }
}
