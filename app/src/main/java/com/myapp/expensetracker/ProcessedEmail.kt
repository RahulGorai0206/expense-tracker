package com.myapp.expensetracker

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * An email that has been looked at. Each check overlaps the one before it, and
 * these rows are what stop the overlap from recording anything twice.
 */
@Entity(tableName = "processed_emails")
data class ProcessedEmail(
    /** Gmail's id for the message. */
    @PrimaryKey val messageId: String,
    val outcome: String,
    val receivedAt: Long,
    val amount: Double? = null,
    val reference: String? = null,
    // Kept only for unreadable emails, so Settings can say which ones they were.
    val sender: String? = null,
    val subject: String? = null,
    val reason: String? = null
) {
    companion object {
        const val QUEUED = "queued"
        const val IGNORED = "ignored"
        const val UNREADABLE = "unreadable"
    }
}

@Dao
interface ProcessedEmailDao {

    /** Unreadable emails become readable when the rules improve, so replace. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(email: ProcessedEmail)

    /**
     * Settled for good. Unreadable emails don't count: they are tried again
     * while they are still inside the overlap, in case the rules were updated.
     */
    @Query("SELECT COUNT(*) FROM processed_emails WHERE messageId = :messageId AND outcome != 'unreadable'")
    suspend fun countSettled(messageId: String): Int

    @Query("SELECT COUNT(*) FROM processed_emails WHERE messageId = :messageId AND outcome = 'queued'")
    suspend fun countQueued(messageId: String): Int

    /** Banks sometimes send two emails about one payment. */
    @Query(
        "SELECT COUNT(*) FROM processed_emails WHERE outcome = 'queued' " +
                "AND reference = :reference AND ABS(amount - :amount) < 0.001"
    )
    suspend fun countSamePayment(reference: String, amount: Double): Int

    @Query("SELECT * FROM processed_emails WHERE outcome = 'unreadable' ORDER BY receivedAt DESC LIMIT 50")
    fun observeUnreadable(): Flow<List<ProcessedEmail>>

    @Query("DELETE FROM processed_emails WHERE outcome = 'unreadable'")
    suspend fun clearUnreadable()

    /** Unreadable ones stay until the user clears them: Lazy Sync lists old emails too. */
    @Query("DELETE FROM processed_emails WHERE receivedAt < :before AND outcome != 'unreadable'")
    suspend fun deleteOlderThan(before: Long)
}
