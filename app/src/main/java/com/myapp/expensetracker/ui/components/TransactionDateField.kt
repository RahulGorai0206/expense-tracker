package com.myapp.expensetracker.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** The day a transaction happened: today or earlier. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionDateField(date: LocalDate, onDateChange: (LocalDate) -> Unit) {
    var showPicker by remember { mutableStateOf(false) }

    if (showPicker) {
        val today = remember { LocalDate.now() }
        val state = rememberDatePickerState(
            initialSelectedDateMillis = TransactionDate.toPickerMillis(date),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) =
                    !TransactionDate.fromPickerMillis(utcTimeMillis).isAfter(today)

                override fun isSelectableYear(year: Int) = year <= today.year
            }
        )
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = {
                TextButton(
                    enabled = state.selectedDateMillis != null,
                    onClick = {
                        state.selectedDateMillis?.let {
                            onDateChange(TransactionDate.fromPickerMillis(it))
                        }
                        showPicker = false
                    }
                ) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { showPicker = false }) { Text("Cancel") } }
        ) {
            DatePicker(state = state)
        }
    }

    Box {
        OutlinedTextField(
            value = TransactionDate.label(date, LocalDate.now()),
            onValueChange = {},
            readOnly = true,
            label = { Text("Date") },
            modifier = Modifier.fillMaxWidth(),
            leadingIcon = { Icon(Icons.Default.CalendarMonth, null) }
        )
        // A read-only field still takes taps for its cursor, so catch them above it.
        Box(
            modifier = Modifier
                .matchParentSize()
                .clickable(
                    onClickLabel = "Change date",
                    role = Role.Button,
                    onClick = { showPicker = true }
                )
        )
    }
}

internal object TransactionDate {

    /** The picker works in UTC midnights, whatever the phone's time zone. */
    fun toPickerMillis(date: LocalDate): Long =
        date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    fun fromPickerMillis(millis: Long): LocalDate =
        Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()

    /**
     * [date] at the current time of day. A fixed time such as midnight would
     * give every entry for a past day the same timestamp, and the sheet drops
     * equal amounts with matching times as duplicates.
     */
    fun timestamp(date: LocalDate, now: ZonedDateTime = ZonedDateTime.now()): Long =
        date.atTime(now.toLocalTime()).atZone(now.zone).toInstant().toEpochMilli()

    fun dateOf(timestamp: Long, zone: ZoneId = ZoneId.systemDefault()): LocalDate =
        Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate()

    /**
     * An existing transaction moved to [date], keeping its time of day. Left
     * exactly as it was when the day hasn't changed, and never in the future:
     * moving yesterday's 9 pm to this morning gives now instead.
     */
    fun moved(original: Long, date: LocalDate, now: ZonedDateTime = ZonedDateTime.now()): Long {
        if (dateOf(original, now.zone) == date) return original
        val time = Instant.ofEpochMilli(original).atZone(now.zone)
        return timestamp(date, time).coerceAtMost(now.toInstant().toEpochMilli())
    }

    fun label(date: LocalDate, today: LocalDate): String = when (date) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> date.format(DateTimeFormatter.ofPattern("EEE, d MMM yyyy"))
    }
}
