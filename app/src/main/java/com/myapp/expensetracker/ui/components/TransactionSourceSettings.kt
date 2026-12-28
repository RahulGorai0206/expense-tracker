package com.myapp.expensetracker.ui.components

import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.myapp.expensetracker.AppDatabase
import com.myapp.expensetracker.EmailSourceState
import com.myapp.expensetracker.GmailClient
import com.myapp.expensetracker.GmailException
import com.myapp.expensetracker.ProcessedEmail
import com.myapp.expensetracker.TransactionSource
import com.myapp.expensetracker.TransactionSourceStore
import com.myapp.expensetracker.ui.screens.SettingsItem
import com.myapp.expensetracker.worker.EmailSyncWorker
import kotlinx.coroutines.launch

/**
 * Chooses between SMS and email, with everything email mode needs beneath it.
 *
 * Tapping Email only opens the label list. The switch happens once a label is
 * picked, so there's never a gap where neither source is being read.
 */
@Composable
fun TransactionSourceSettings(state: EmailSourceState, isCloudConnected: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    val usesEmail = state.source == TransactionSource.EMAIL
    val unreadable by remember {
        AppDatabase.getDatabase(context).processedEmailDao().observeUnreadable()
    }.collectAsState(initial = emptyList())
    val isSyncing by remember { EmailSyncWorker.isSyncingNow(context) }
        .collectAsState(initial = false)

    var showLabels by remember { mutableStateOf(false) }
    var confirmSms by remember { mutableStateOf(false) }
    var showUnreadable by remember { mutableStateOf(false) }

    if (showLabels) {
        LabelPickerDialog(
            current = state.label.takeIf { usesEmail },
            onDismiss = { showLabels = false },
            onPick = { label ->
                showLabels = false
                TransactionSourceStore.useEmail(context, label)
                Toast.makeText(context, "Reading new emails under $label", Toast.LENGTH_SHORT)
                    .show()
            }
        )
    }

    if (confirmSms) {
        AlertDialog(
            onDismissRequest = { confirmSms = false },
            title = { Text("Switch to SMS?", fontWeight = FontWeight.Black) },
            text = {
                Text("Emails will no longer be checked. SMS you received while using email won't be added.")
            },
            confirmButton = {
                Button(onClick = {
                    confirmSms = false
                    TransactionSourceStore.useSms(context)
                }) { Text("Switch") }
            },
            dismissButton = {
                TextButton(onClick = { confirmSms = false }) { Text("Cancel") }
            },
            shape = RoundedCornerShape(28.dp)
        )
    }

    if (showUnreadable) {
        UnreadableEmailsDialog(
            emails = unreadable,
            onDismiss = { showUnreadable = false },
            onClear = {
                showUnreadable = false
                scope.launch {
                    AppDatabase.getDatabase(context).processedEmailDao().clearUnreadable()
                }
            }
        )
    }

    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        SegmentedButton(
            selected = !usesEmail,
            onClick = {
                if (usesEmail) {
                    haptics.tick()
                    confirmSms = true
                }
            },
            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
            icon = { Icon(Icons.Default.Sms, null, modifier = Modifier.size(18.dp)) }
        ) { Text("SMS", fontWeight = FontWeight.Bold) }
        SegmentedButton(
            selected = usesEmail,
            enabled = usesEmail || isCloudConnected,
            onClick = {
                if (!usesEmail) {
                    haptics.tick()
                    showLabels = true
                }
            },
            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
            icon = { Icon(Icons.Default.Email, null, modifier = Modifier.size(18.dp)) }
        ) { Text("Email", fontWeight = FontWeight.Bold) }
    }

    Spacer(modifier = Modifier.height(8.dp))
    Text(
        when {
            usesEmail -> "Bank emails are checked about every 30 minutes. SMS isn't read."
            isCloudConnected -> "Bank SMS are read as they arrive."
            else -> "Bank SMS are read as they arrive. To use email, set up Google Sheets Sync first."
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )

    if (!usesEmail) return

    Spacer(modifier = Modifier.height(8.dp))
    SettingsItem(
        title = "Gmail label",
        subtitle = state.label,
        icon = Icons.AutoMirrored.Filled.Label,
        onClick = { showLabels = true }
    )
    SourceDivider()
    SettingsItem(
        title = "Sync now",
        subtitle = if (isSyncing) "Checking for new emails..." else "Check for new emails",
        icon = Icons.Default.Refresh,
        onClick = { if (!isSyncing) EmailSyncWorker.syncNow(context) },
        trailing = {
            if (isSyncing) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }
    )
    SourceDivider()
    val error = state.lastError
    SettingsItem(
        title = if (error != null) "Last check failed" else "Last check",
        subtitle = error ?: lastCheckText(state),
        icon = if (error != null) Icons.Default.ErrorOutline else Icons.Default.Schedule,
        iconColor = if (error != null) {
            MaterialTheme.colorScheme.error
        } else {
            MaterialTheme.colorScheme.primary
        }
    )
    if (unreadable.isNotEmpty()) {
        SourceDivider()
        SettingsItem(
            title = "Emails we couldn't read",
            subtitle = if (unreadable.size == 1) "1 email" else "${unreadable.size} emails",
            icon = Icons.Default.ErrorOutline,
            iconColor = MaterialTheme.colorScheme.error,
            onClick = { showUnreadable = true }
        )
    }
}

private fun lastCheckText(state: EmailSourceState): String {
    if (state.lastCheckedAt == 0L) return "Not checked yet"
    val found = when (state.lastFound) {
        0 -> "nothing new"
        1 -> "1 transaction found"
        else -> "${state.lastFound} transactions found"
    }
    return "${relativeTime(state.lastCheckedAt)}, $found"
}

private fun relativeTime(millis: Long): String = DateUtils.getRelativeTimeSpanString(
    millis, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS
).toString()

@Composable
private fun SourceDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(vertical = 8.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    )
}

@Composable
private fun LabelPickerDialog(
    current: String?,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit
) {
    val context = LocalContext.current
    var attempt by remember { mutableIntStateOf(0) }
    var labels by remember { mutableStateOf<GmailClient.Labels?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(attempt) {
        labels = null
        error = null
        try {
            labels = GmailClient.labels(context)
        } catch (e: GmailException) {
            error = e.message
        }
    }

    val loaded = labels
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Gmail label", fontWeight = FontWeight.Black) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                when {
                    error != null -> Text(error.orEmpty(), color = MaterialTheme.colorScheme.error)

                    loaded == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text("Loading labels...")
                    }

                    loaded.names.isEmpty() && loaded.complete -> Text(
                        "No labels found. In Gmail, create a label and a filter that adds it to your bank's emails."
                    )

                    else -> {
                        Text(
                            "Choose the label your bank's emails get. Only emails that arrive from now on are read.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        if (!loaded.complete) {
                            Text(
                                "Your script is an older version that only shows labels starting with \"Expense\". Copy the new one from Google Sheets Sync and redeploy it to see them all.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                        loaded.names.forEach { label ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onPick(label) }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(selected = label == current, onClick = { onPick(label) })
                                Text(label, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (error != null || loaded?.names?.isEmpty() == true) {
                Button(onClick = { attempt++ }) { Text("Try again") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        shape = RoundedCornerShape(28.dp)
    )
}

@Composable
private fun UnreadableEmailsDialog(
    emails: List<ProcessedEmail>,
    onDismiss: () -> Unit,
    onClear: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Emails we couldn't read", fontWeight = FontWeight.Black) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 400.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    "If any of these were transactions, add them yourself.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                emails.forEach { email ->
                    Column {
                        Text(
                            email.subject.orEmpty().ifBlank { "(No subject)" },
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "${email.sender.orEmpty()}, ${relativeTime(email.receivedAt)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            email.reason.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        },
        confirmButton = { Button(onClick = onDismiss) { Text("Close") } },
        dismissButton = { TextButton(onClick = onClear) { Text("Clear list") } },
        shape = RoundedCornerShape(28.dp)
    )
}
