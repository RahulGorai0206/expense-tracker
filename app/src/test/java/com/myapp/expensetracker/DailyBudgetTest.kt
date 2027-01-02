package com.myapp.expensetracker

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class DailyBudgetTest {

    private val india = TimeZone.getTimeZone("Asia/Kolkata")

    private fun millis(year: Int, month: Int, day: Int, hour: Int = 0, zone: TimeZone = india) =
        Calendar.getInstance(zone).apply {
            clear()
            set(year, month - 1, day, hour, 0, 0)
        }.timeInMillis

    @Test
    fun `what was left this morning is shared over the days left`() {
        val today = DailyBudget(30_000.0, spentBeforeToday = 10_000.0, spentToday = 0.0, daysLeft = 20)
        assertEquals(1_000.0, today.allowedToday, 0.0)
        assertEquals(1_000.0, today.remainingToday, 0.0)
    }

    @Test
    fun `today's spending comes off once and leaves the allowance alone`() {
        val today = DailyBudget(30_000.0, spentBeforeToday = 10_000.0, spentToday = 400.0, daysLeft = 20)
        assertEquals(1_000.0, today.allowedToday, 0.0)
        assertEquals(600.0, today.remainingToday, 0.0)
    }

    @Test
    fun `going over today shows as negative`() {
        val today = DailyBudget(30_000.0, 10_000.0, spentToday = 1_250.0, daysLeft = 20)
        assertEquals(-250.0, today.remainingToday, 0.0)
    }

    @Test
    fun `with the month's budget gone nothing is allowed`() {
        val today = DailyBudget(30_000.0, 31_000.0, spentToday = 100.0, daysLeft = 5)
        assertEquals(0.0, today.allowedToday, 0.0)
        assertEquals(-100.0, today.remainingToday, 0.0)
    }

    @Test
    fun `days left count today`() {
        assertEquals(31, DailyBudget.dayAt(millis(2027, 1, 1, 9), india).daysLeft)
        assertEquals(1, DailyBudget.dayAt(millis(2027, 1, 31, 23), india).daysLeft)
        assertEquals(1, DailyBudget.dayAt(millis(2027, 2, 28), india).daysLeft)
        assertEquals(2, DailyBudget.dayAt(millis(2028, 2, 28), india).daysLeft)
    }

    @Test
    fun `the day runs midnight to midnight in local time`() {
        val day = DailyBudget.dayAt(millis(2027, 1, 31, 15), india)
        assertEquals(millis(2027, 1, 1), day.monthStart)
        assertEquals(millis(2027, 1, 31), day.start)
        assertEquals(millis(2027, 2, 1), day.end)
    }

    @Test
    fun `a day with a clock change still ends at midnight`() {
        val newYork = TimeZone.getTimeZone("America/New_York")
        val day = DailyBudget.dayAt(millis(2027, 3, 14, 12, newYork), newYork)
        assertEquals(millis(2027, 3, 15, 0, newYork), day.end)
        assertEquals(23 * 60 * 60 * 1000L, day.end - day.start)
    }
}
