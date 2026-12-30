package com.myapp.expensetracker

import android.util.Log
import com.google.mlkit.nl.entityextraction.Entity
import com.google.mlkit.nl.entityextraction.EntityExtraction
import com.google.mlkit.nl.entityextraction.EntityExtractionParams
import com.google.mlkit.nl.entityextraction.EntityExtractorOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Finds amounts of money in text with ML Kit, on the device.
 *
 * Returns where they are, not which one matters or how much they are worth:
 * [EmailTransactionParser] decides that.
 */
object MlKitMoneyFinder {

    private const val TAG = "MlKitMoneyFinder"

    /** Covers the model download on first use, as well as the reading itself. */
    private const val TIMEOUT_MS = 30_000L

    private val extractor by lazy {
        EntityExtraction.getClient(
            EntityExtractorOptions.Builder(EntityExtractorOptions.ENGLISH).build()
        )
    }

    /** Empty if ML Kit isn't available; the amount patterns still apply then. */
    suspend fun find(text: String): List<IntRange> = try {
        withTimeoutOrNull(TIMEOUT_MS) {
            extractor.downloadModelIfNeeded().await()
            extractor.annotate(
                EntityExtractionParams.Builder(text)
                    .setEntityTypesFilter(setOf(Entity.TYPE_MONEY))
                    .build()
            ).await().map { it.start until it.end }
        }.orEmpty()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "ML Kit unavailable: ${e.javaClass.simpleName}")
        emptyList()
    }
}
