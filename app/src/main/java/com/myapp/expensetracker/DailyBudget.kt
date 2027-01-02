package com.myapp.expensetracker

import java.util.Calendar
import java.util.TimeZone

/**
 * How much can be spent today to stay inside the month's budget.
 *
 * The allowance is fixed at the start of the day: what was left of the budget
 * then, shared evenly over the days left, today included. Using what's left
 * *now* would take today's spending off twice, once here and once in
 * [remainingToday].
 */
data class DailyBudget(
    val budget: Double,
    val spentBeforeToday: Double,
    val spentToday: Double,
    /** Days left in the month, counting today. Never below 1. */
    val daysLeft: Int
) {
    /** Zero once the month's budget is used up. */
    val allowedToday: Double
        get() = ((budget - spentBeforeToday) / daysLeft).coerceAtLeast(0.0)

    /** Negative when today's spending has gone over the allowance. */
    val remainingToday: Double get() = allowedToday - spentToday

    /** The millisecond boundaries this is worked out from. */
    data class Day(
        val monthStart: Long,
        val start: Long,
        /** The next midnight, which belongs to tomorrow. */
        val end: Long,
        val daysLeft: Int
    )

    companion object {
        fun dayAt(nowMillis: Long, timeZone: TimeZone = TimeZone.getDefault()): Day {
            val day = Calendar.getInstance(timeZone).apply {
                timeInMillis = nowMillis
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val start = day.timeInMillis
            val daysLeft =
                day.getActualMaximum(Calendar.DAY_OF_MONTH) - day.get(Calendar.DAY_OF_MONTH) + 1
            // Calendar steps, not 24 hours: clock changes make some days longer.
            val end = (day.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, 1) }.timeInMillis
            val monthStart =
                (day.clone() as Calendar).apply { set(Calendar.DAY_OF_MONTH, 1) }.timeInMillis
            return Day(monthStart, start, end, daysLeft)
        }
    }
}
