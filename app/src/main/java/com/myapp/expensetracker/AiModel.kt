package com.myapp.expensetracker

import android.content.Context
import android.os.Process
import java.io.File

/**
 * Models that run on the phone. They are downloaded after install, never shipped
 * in the APK.
 *
 * Each URL is pinned to one revision and each file to its checksum, so what gets
 * installed is exactly what was tested. To host them elsewhere, such as on a
 * GitHub release, only the URLs need to change.
 */
enum class AiModel(val title: String, val files: List<ModelFile>) {

    /** PP-OCRv5: finds lines of text in an image, then reads each one. */
    TEXT_READER(
        "Image text reader",
        listOf(
            ModelFile(
                "ppocrv5_det.tflite", "$PP_OCR/ppocr_det_fp16.tflite", 10_094_464,
                "b635b1d7f0e171a19beda7e8f386a62d4f0a3a1c46ed42a09603a902f2059ccc"
            ),
            // fp32, not the smaller fp16: LiteRT can't speed up fp16 on a CPU.
            ModelFile(
                "ppocrv5_rec.tflite", "$PP_OCR/ppocr_rec_fp32.tflite", 32_911_100,
                "d042c452edd0c4c7f6737070b111926a6dfc9b1e6a139e13e50ad06e9e92b45d"
            ),
            ModelFile(
                "ppocrv5_dict.txt", "$PP_OCR/ppocrv5_dict.txt", 74_012,
                "d1979e9f794c464c0d2e0b70a7fe14dd978e9dc644c0e71f14158cdf8342af1b"
            )
        )
    ),

    /** Qwen3 0.6B: names the shop when its position doesn't, and picks a category. */
    ASSISTANT(
        "Qwen3 0.6B assistant",
        listOf(
            ModelFile(
                "qwen3_0.6b.litertlm",
                "https://huggingface.co/litert-community/Qwen3-0.6B-int4/resolve/" +
                    "677c3daa175e7950962460ef052355a7f92e3049/" +
                    "qwen3_0.6b_nothink_q4_block32_ekv1280.litertlm",
                347_251_840,
                "2df6821ec12702dafd33915e7a1a1adc7c4b053f3672fd9555dfaf3a114c4139"
            )
        )
    );

    val bytes: Long = files.sumOf { it.bytes }
    val sizeLabel: String = "${(bytes + 500_000) / 1_000_000} MB"

    /** LiteRT-LM has no 32-bit build. */
    val isSupported: Boolean get() = this != ASSISTANT || Process.is64Bit()

    fun file(context: Context, name: String): File = File(directory(context), name)

    /** Files only get their final name once verified, so the size is enough here. */
    fun isInstalled(context: Context): Boolean =
        isSupported && files.all { file(context, it.name).length() == it.bytes }

    fun delete(context: Context) {
        files.forEach {
            file(context, it.name).delete()
            file(context, it.name + PARTIAL).delete()
        }
    }

    companion object {
        const val PARTIAL = ".part"

        fun directory(context: Context): File = File(context.filesDir, "models")

        /** The 1.2 GB model older versions used; nothing can read it any more. */
        fun removeLegacy(context: Context) {
            File(context.filesDir, "gemma.bin").delete()
            File(context.filesDir, "gemma.bin.tmp").delete()
        }
    }
}

private const val PP_OCR =
    "https://huggingface.co/litert-community/PP-OCRv5-LiteRT/resolve/29209b8138959246443d9ef7eca6d3ebb3d72dd9"

data class ModelFile(val name: String, val url: String, val bytes: Long, val sha256: String)
