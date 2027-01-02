package com.myapp.expensetracker

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

/** An image shared from another app, waiting until the app is unlocked and ready. */
object SharedImage {
    val pending = MutableStateFlow<Uri?>(null)
}

/** Reads a shared screenshot or bill. Nothing leaves the phone. */
object PaymentImageReader {

    class UnreadableImage(message: String) : Exception(message)

    private const val MAX_SHORT_SIDE = 1440
    private const val MAX_LONG_SIDE = 5000

    suspend fun read(context: Context, uri: Uri): PaymentDraft = withContext(Dispatchers.Default) {
        val text = readText(context, decode(context, uri))
        if (text.isBlank()) throw UnreadableImage("No text found in this image.")

        val userName = context.getSharedPreferences("prefs", Context.MODE_PRIVATE)
            .getString(AppUserStore.PREF_KEY, "").orEmpty()
        complete(context, text, PaymentTextParser.parse(text, userName), userName)
    }

    private fun complete(
        context: Context, text: String, found: PaymentDraft, userName: String
    ): PaymentDraft {
        fun known(payee: String?) = payee?.let { TransactionText.categorize(it) } ?: "Other"

        var draft = found.copy(category = known(found.payee))
        if (draft.amount == null || draft.payee == null || draft.category == "Other") {
            // Loading it takes a while, so only when the rules left a gap.
            PaymentAssistant.open(context)?.use { assistant ->
                if (draft.amount == null || draft.payee == null) {
                    assistant.details(text)?.let { details ->
                        val payee = draft.payee
                            ?: PaymentTextParser.confirmedPayee(details.payee, text, userName)
                        draft = draft.copy(
                            amount = draft.amount
                                ?: PaymentTextParser.confirmedAmount(details.amount, text),
                            payee = payee,
                            category = known(payee)
                        )
                    }
                }
                val payee = draft.payee ?: PaymentTextParser.headline(text)
                if (payee != null && known(payee) == "Other") {
                    assistant.category(payee)?.let { draft = draft.copy(category = it) }
                }
            }
        }
        if (draft.payee == null) {
            val headline = PaymentTextParser.headline(text)
            draft = draft.copy(
                payee = headline,
                category = if (draft.category == "Other") known(headline) else draft.category
            )
        }
        if (draft.amount == null && draft.reference == null && draft.date == null) {
            throw UnreadableImage("This doesn't look like a payment or a bill.")
        }
        return draft
    }

    private fun decode(context: Context, uri: Uri): PixelImage {
        val bitmap = try {
            ImageDecoder.decodeBitmap(
                ImageDecoder.createSource(context.contentResolver, uri)
            ) { decoder, info, _ ->
                // Hardware bitmaps can't be read back pixel by pixel.
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val short = min(info.size.width, info.size.height)
                val long = max(info.size.width, info.size.height)
                val scale = minOf(1f, MAX_SHORT_SIDE.toFloat() / short, MAX_LONG_SIDE.toFloat() / long)
                if (scale < 1f) {
                    decoder.setTargetSize(
                        max(1, (info.size.width * scale).toInt()),
                        max(1, (info.size.height * scale).toInt())
                    )
                }
            }
        } catch (e: Exception) {
            throw UnreadableImage("Couldn't open this image.")
        }
        val readable = if (bitmap.config == Bitmap.Config.ARGB_8888) bitmap else {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)
        }
        val pixels = IntArray(readable.width * readable.height)
        readable.getPixels(pixels, 0, readable.width, 0, 0, readable.width, readable.height)
        return PixelImage(readable.width, readable.height, pixels).also {
            if (readable !== bitmap) readable.recycle()
            bitmap.recycle()
        }
    }

    private suspend fun readText(context: Context, image: PixelImage): String {
        val coroutine = currentCoroutineContext()
        val (detector, reader, dictionary) =
            AiModel.TEXT_READER.files.map { AiModel.TEXT_READER.file(context, it.name) }
        // split, not readLines: a stray carriage return would shift every
        // character after it.
        val characters = dictionary.readText().removeSuffix("\n").split('\n')
        return Model(detector.path).use { detect ->
            Model(reader.path).use { recognize ->
                TextRecognizer(characters, detect::run, recognize::run)
                    .read(image) { coroutine.ensureActive() }
            }
        }
    }

    /** One input, one output. On the CPU: GPU support varies too much between phones. */
    private class Model(path: String) : AutoCloseable {
        private val model = CompiledModel.create(path, CompiledModel.Options(Accelerator.CPU))
        private val input = model.createInputBuffers()
        private val output = model.createOutputBuffers()

        fun run(values: FloatArray): FloatArray {
            input[0].writeFloat(values)
            model.run(input, output)
            return output[0].readFloat()
        }

        override fun close() {
            (input + output).forEach { it.close() }
            model.close()
        }
    }
}
