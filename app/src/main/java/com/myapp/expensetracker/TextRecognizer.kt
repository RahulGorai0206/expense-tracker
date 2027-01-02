package com.myapp.expensetracker

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** An image as packed RGB, row by row. */
class PixelImage(val width: Int, val height: Int, val pixels: IntArray)

/**
 * Turns an image into text with PP-OCRv5. The two models are passed in as plain
 * functions, so everything around them runs without Android.
 *
 * @param detect a 640×640 tile → how likely each pixel is to be text
 * @param recognize a 320×48 line → a score for every character at each step
 */
class TextRecognizer(
    private val characters: List<String>,
    private val detect: (FloatArray) -> FloatArray,
    private val recognize: (FloatArray) -> FloatArray
) {
    private class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val middle get() = (top + bottom) / 2
    }

    /** One line per row of the image; columns are separated by [COLUMN_GAP]. */
    fun read(image: PixelImage, checkCancelled: () -> Unit = {}): String {
        val found = findText(image, checkCancelled).mapNotNull { box ->
            checkCancelled()
            readLine(image, box)?.let { box to it }
        }
        return layOut(found)
    }

    private fun findText(image: PixelImage, checkCancelled: () -> Unit): List<Box> {
        // The short side fills a tile and the long side takes several. Squashing a
        // tall screenshot into one square would make its text unreadable.
        val scale = TILE.toFloat() / min(image.width, image.height)
        val width = max(TILE, (image.width * scale).roundToInt())
        val height = max(TILE, (image.height * scale).roundToInt())
        val small = resize(image, 0, 0, image.width, image.height, width, height)
        val text = FloatArray(width * height)

        for (top in tileStarts(height)) for (left in tileStarts(width)) {
            checkCancelled()
            val input = FloatArray(3 * TILE * TILE)
            for (y in 0 until TILE) for (x in 0 until TILE) for (c in 0..2) {
                val value = small[3 * ((top + y) * width + left + x) + c]
                input[(c * TILE + y) * TILE + x] = (value / 255f - MEAN[c]) / DEVIATION[c]
            }
            val output = detect(input)
            for (y in 0 until TILE) for (x in 0 until TILE) {
                val at = (top + y) * width + left + x
                text[at] = max(text[at], output[y * TILE + x])
            }
        }
        return boxes(text, width, height).map {
            Box(
                (it.left / scale).toInt(),
                (it.top / scale).toInt(),
                min(image.width, (it.right / scale).toInt()),
                min(image.height, (it.bottom / scale).toInt())
            )
        }.filter { it.right - it.left >= 2 && it.bottom - it.top >= 2 }
    }

    private fun tileStarts(length: Int): List<Int> = buildList {
        var at = 0
        while (at + TILE < length) {
            add(at)
            at += TILE - TILE_OVERLAP
        }
        add(length - TILE)
    }

    /** Groups touching text pixels, then grows each group: the model marks only a line's core. */
    private fun boxes(text: FloatArray, width: Int, height: Int): List<Box> {
        val seen = BooleanArray(text.size)
        val stack = IntArray(text.size)
        val boxes = mutableListOf<Box>()
        for (start in text.indices) {
            if (seen[start] || text[start] <= TEXT_PIXEL) continue
            var size = 0
            stack[size++] = start
            seen[start] = true
            var left = width; var right = 0; var top = height; var bottom = 0
            var total = 0.0; var count = 0
            fun visit(at: Int) {
                if (!seen[at] && text[at] > TEXT_PIXEL) {
                    seen[at] = true
                    stack[size++] = at
                }
            }
            while (size > 0) {
                val at = stack[--size]
                val x = at % width
                val y = at / width
                left = min(left, x); right = max(right, x + 1)
                top = min(top, y); bottom = max(bottom, y + 1)
                total += text[at]; count++
                if (x > 0) visit(at - 1)
                if (x < width - 1) visit(at + 1)
                if (y > 0) visit(at - width)
                if (y < height - 1) visit(at + width)
            }
            val short = min(right - left, bottom - top)
            if (short < 4 || total / count < 0.5) continue
            val grow = (short * 0.5f).toInt().coerceIn(2, 30)
            boxes += Box(
                max(0, left - grow), max(0, top - grow),
                min(width, right + grow), min(height, bottom + grow)
            )
        }
        return boxes
    }

    private fun readLine(image: PixelImage, box: Box): String? {
        val height = box.bottom - box.top
        val longest = max(1, height * LINE_WIDTH / LINE_HEIGHT)
        val text = StringBuilder()
        var confidence = 0f
        var count = 0
        var left = box.left
        while (left < box.right) {
            // Longer than the model takes: cut at the gap nearest the limit.
            val right = if (box.right - left <= longest) box.right else {
                emptiestColumn(image, box, left + longest * 6 / 10, left + longest) + 1
            }
            val width = ((right - left) * LINE_HEIGHT.toFloat() / height).roundToInt()
                .coerceIn(1, LINE_WIDTH)
            val line = resize(image, left, box.top, right, box.bottom, width, LINE_HEIGHT)
            // The unused end stays 0, mid-grey. Filling it with black, which looks
            // tidier, makes the model misread perfectly clear letters.
            val input = FloatArray(3 * LINE_HEIGHT * LINE_WIDTH)
            for (y in 0 until LINE_HEIGHT) for (x in 0 until width) for (c in 0..2) {
                input[(c * LINE_HEIGHT + y) * LINE_WIDTH + x] = line[3 * (y * width + x) + c] / 127.5f - 1f
            }

            val scores = recognize(input)
            val classes = characters.size + 2
            var previous = 0
            for (step in 0 until scores.size / classes) {
                val from = step * classes
                var best = 0
                for (i in 1 until classes) if (scores[from + i] > scores[from + best]) best = i
                // 0 means "nothing here"; a repeat is the same character still going.
                if (best != 0 && best != previous) {
                    text.append(characters.getOrElse(best - 1) { " " })
                    confidence += scores[from + best]
                    count++
                }
                previous = best
            }
            left = right
        }
        return text.toString().trim().takeIf { it.isNotEmpty() && confidence / count > 0.5f }
    }

    private fun emptiestColumn(image: PixelImage, box: Box, from: Int, until: Int): Int {
        fun contrast(x: Int): Int {
            var low = 255 * 3
            var high = 0
            for (y in box.top until box.bottom) {
                val p = image.pixels[y * image.width + x]
                val light = (p shr 16 and 255) + (p shr 8 and 255) + (p and 255)
                low = min(low, light)
                high = max(high, light)
            }
            return high - low
        }
        val columns = (from until until).map(::contrast)
        // Averaged over neighbours, so a gap between words beats one between letters.
        return from + columns.indices.minBy { i ->
            columns.subList(max(0, i - 2), min(columns.size, i + 3)).average()
        }
    }

    private fun layOut(found: List<Pair<Box, String>>): String {
        val rows = mutableListOf<MutableList<Pair<Box, String>>>()
        found.sortedBy { it.first.middle }.forEach { item ->
            val row = rows.lastOrNull()
            val first = row?.first()?.first
            val sameRow = first != null &&
                item.first.middle in first.top..first.bottom &&
                first.middle in item.first.top..item.first.bottom
            if (sameRow) row.add(item) else rows += mutableListOf(item)
        }
        return rows.joinToString("\n") { row ->
            row.sortedBy { it.first.left }.joinToString(COLUMN_GAP) { it.second }
        }
    }

    /**
     * Part of [image] at a new size, as red, green, blue for each pixel. Averages
     * when shrinking: skipping pixels would break up thin strokes.
     */
    private fun resize(
        image: PixelImage, left: Int, top: Int, right: Int, bottom: Int, width: Int, height: Int
    ): FloatArray {
        val columns = weights(right - left, width)
        val rows = weights(bottom - top, height)
        val sourceHeight = bottom - top
        val wide = FloatArray(3 * width * sourceHeight)
        for (y in 0 until sourceHeight) for (x in 0 until width) {
            var r = 0f; var g = 0f; var b = 0f
            val (first, shares) = columns[x]
            for (i in shares.indices) {
                val p = image.pixels[(top + y) * image.width + left + first + i]
                r += shares[i] * (p shr 16 and 255)
                g += shares[i] * (p shr 8 and 255)
                b += shares[i] * (p and 255)
            }
            val at = 3 * (y * width + x)
            wide[at] = r; wide[at + 1] = g; wide[at + 2] = b
        }
        val result = FloatArray(3 * width * height)
        for (y in 0 until height) {
            val (first, shares) = rows[y]
            for (i in shares.indices) {
                val from = 3 * (first + i) * width
                for (x in 0 until 3 * width) result[3 * y * width + x] += shares[i] * wide[from + x]
            }
        }
        return result
    }

    /** For each output pixel: the first input pixel it draws on, and how much of each. */
    private fun weights(from: Int, to: Int): List<Pair<Int, FloatArray>> {
        val scale = from.toFloat() / to
        val reach = max(1f, scale)
        return List(to) { i ->
            val center = (i + 0.5f) * scale - 0.5f
            val first = max(0, ceil(center - reach).toInt())
            val last = min(from - 1, floor(center + reach).toInt())
            val shares = FloatArray(last - first + 1) { max(0f, reach - kotlin.math.abs(first + it - center)) }
            val sum = shares.sum()
            if (sum > 0f) for (k in shares.indices) shares[k] /= sum else shares[0] = 1f
            first to shares
        }
    }

    companion object {
        const val COLUMN_GAP = "  "
        private const val TILE = 640
        private const val TILE_OVERLAP = 128
        private const val LINE_WIDTH = 320
        private const val LINE_HEIGHT = 48
        private const val TEXT_PIXEL = 0.3f
        private val MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
        private val DEVIATION = floatArrayOf(0.229f, 0.224f, 0.225f)
    }
}
