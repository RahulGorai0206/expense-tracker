package com.myapp.expensetracker.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class TransactionDateTest {

    private val day = LocalDate.of(2027, 1, 1)

    @Test
    fun `the picked day survives the picker's utc dates in every zone`() {
        assertEquals(day, TransactionDate.fromPickerMillis(TransactionDate.toPickerMillis(day)))

        listOf("Asia/Kolkata", "America/Los_Angeles", "Pacific/Auckland").map(ZoneId::of).forEach { zone ->
            listOf(0, 12, 23).forEach { hour ->
                val now = ZonedDateTime.of(2027, 1, 5, hour, 30, 0, 0, zone)
                val saved = Instant.ofEpochMilli(TransactionDate.timestamp(day, now)).atZone(zone)
                assertEquals(day, saved.toLocalDate())
                assertEquals(now.toLocalTime(), saved.toLocalTime())
            }
        }
    }

    @Test
    fun `today is saved as right now`() {
        val now = ZonedDateTime.of(2027, 1, 1, 9, 15, 42, 0, ZoneId.of("Asia/Kolkata"))
        assertEquals(now.toInstant().toEpochMilli(), TransactionDate.timestamp(day, now))
    }

    @Test
    fun `entries for the same past day get different times`() {
        val now = ZonedDateTime.of(2027, 1, 5, 9, 0, 0, 0, ZoneId.of("Asia/Kolkata"))
        assertNotEquals(
            TransactionDate.timestamp(day, now),
            TransactionDate.timestamp(day, now.plusSeconds(20))
        )
    }

    @Test
    fun `moving a transaction keeps its time, and never lands in the future`() {
        val zone = ZoneId.of("Asia/Kolkata")
        fun at(d: Int, hour: Int) = ZonedDateTime.of(2027, 1, d, hour, 30, 15, 0, zone)
        fun millis(time: ZonedDateTime) = time.toInstant().toEpochMilli()
        val now = at(5, 9)
        val original = millis(at(4, 21)) + 123

        // Same day: untouched, down to the millisecond.
        assertEquals(original, TransactionDate.moved(original, LocalDate.of(2027, 1, 4), now))
        assertEquals(
            millis(at(2, 21)) + 123,
            TransactionDate.moved(original, LocalDate.of(2027, 1, 2), now)
        )
        assertEquals(millis(now), TransactionDate.moved(original, LocalDate.of(2027, 1, 5), now))
    }

    @Test
    fun `recent days are named`() {
        assertEquals("Today", TransactionDate.label(day, day))
        assertEquals("Yesterday", TransactionDate.label(day, day.plusDays(1)))
    }
}
