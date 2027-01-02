package com.myapp.expensetracker.ui.components

import androidx.compose.foundation.lazy.items
import android.annotation.SuppressLint
import android.location.Location
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Notes
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.google.android.gms.location.LocationServices
import com.myapp.expensetracker.AppDatabase
import com.myapp.expensetracker.CloudSettingsBackupManager
import com.myapp.expensetracker.PaymentDraft
import com.myapp.expensetracker.Transaction
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.time.LocalDate
import java.time.ZoneId

@SuppressLint("MissingPermission")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManualTransactionBottomSheet(
    onDismiss: () -> Unit,
    onTransactionSaved: () -> Unit,
    /** Found in a shared image, for the user to check. */
    draft: PaymentDraft? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val fusedLocationClient = remember { LocationServices.getFusedLocationProviderClient(context) }

    var amount by remember {
        mutableStateOf(draft?.amount?.toBigDecimal()?.stripTrailingZeros()?.toPlainString().orEmpty())
    }
    var merchant by remember { mutableStateOf(draft?.payee.orEmpty()) }
    var category by remember { mutableStateOf(draft?.category ?: "Other") }
    var body by remember {
        mutableStateOf(draft?.reference?.let { "UPI ref $it" }.orEmpty())
    }
    var location by remember { mutableStateOf<Location?>(null) }
    var isCapturingLocation by remember { mutableStateOf(false) }
    var isDebit by remember { mutableStateOf(draft?.isDebit ?: true) }
    var selectedTag by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(draft?.date ?: LocalDate.now()) }
    var alreadyRecorded by remember { mutableStateOf<String?>(null) }

    if (draft != null) {
        LaunchedEffect(amount, date) {
            val value = amount.toDoubleOrNull()
            alreadyRecorded = value?.let {
                val zone = ZoneId.systemDefault()
                AppDatabase.getDatabase(context).transactionDao().findSameAmount(
                    amount = it,
                    from = date.atStartOfDay(zone).toInstant().toEpochMilli(),
                    until = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                )?.sender
            }
        }
    }

    val savedTags = remember {
        CloudSettingsBackupManager.getSavedTags(context)
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .padding(horizontal = 24.dp)
                .padding(bottom = 40.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                if (draft == null) "Manual Log" else "Check and save",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold
            )

            val warnings = listOfNotNull(
                draft?.problem,
                alreadyRecorded?.let { "You already have this amount on this day: $it." }
            )
            if (warnings.isNotEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        warnings.joinToString("\n"),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }

            OutlinedTextField(
                value = amount,
                onValueChange = { if (it.isEmpty() || it.toDoubleOrNull() != null) amount = it },
                label = { Text("Amount (\u20B9)") },
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                leadingIcon = { Icon(Icons.Default.CurrencyRupee, null) }
            )

            OutlinedTextField(
                value = merchant,
                onValueChange = { merchant = it },
                label = { Text("Merchant / Description") },
                modifier = Modifier.fillMaxWidth(),
                leadingIcon = { Icon(Icons.Default.Store, null) }
            )

            TransactionDateField(date = date, onDateChange = { date = it })

            OutlinedTextField(
                value = body,
                onValueChange = { body = it },
                label = { Text("Source Message / Notes") },
                modifier = Modifier.fillMaxWidth(),
                minLines = 2,
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.Notes, null) }
            )

            Text("Type", style = MaterialTheme.typography.labelLarge)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                FilterChip(
                    selected = isDebit,
                    onClick = { isDebit = true },
                    label = { Text("Debit") },
                    leadingIcon = if (isDebit) {
                        { Icon(Icons.Default.Remove, null, modifier = Modifier.size(16.dp)) }
                    } else null,
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.errorContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onErrorContainer,
                        selectedLeadingIconColor = MaterialTheme.colorScheme.onErrorContainer
                    )
                )
                FilterChip(
                    selected = !isDebit,
                    onClick = { isDebit = false },
                    label = { Text("Credit") },
                    leadingIcon = if (!isDebit) {
                        { Icon(Icons.Default.Add, null, modifier = Modifier.size(16.dp)) }
                    } else null,
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = androidx.compose.ui.graphics.Color(0xFFE8F5E9),
                        selectedLabelColor = androidx.compose.ui.graphics.Color(0xFF2E7D32),
                        selectedLeadingIconColor = androidx.compose.ui.graphics.Color(0xFF2E7D32)
                    )
                )
            }

            Text("Category", style = MaterialTheme.typography.labelLarge)
            androidx.compose.foundation.lazy.LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(horizontal = 4.dp)
            ) {
                items(TRANSACTION_CATEGORIES, key = { it }) { cat ->
                    FilterChip(
                        selected = category == cat,
                        onClick = { category = cat },
                        label = { Text(cat) },
                        leadingIcon = if (category == cat) {
                            { Icon(Icons.Default.Check, null, modifier = Modifier.size(16.dp)) }
                        } else null
                    )
                }
            }

            if (savedTags.isNotEmpty()) {
                Text("Tag", style = MaterialTheme.typography.labelLarge)
                androidx.compose.foundation.lazy.LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(horizontal = 4.dp)
                ) {
                    item {
                        FilterChip(
                            selected = selectedTag.isBlank(),
                            onClick = { selectedTag = "" },
                            label = { Text("No tag") },
                            leadingIcon = if (selectedTag.isBlank()) {
                                { Icon(Icons.Default.Check, null, modifier = Modifier.size(16.dp)) }
                            } else null
                        )
                    }
                    items(savedTags, key = { it }) { tag ->
                        FilterChip(
                            selected = selectedTag == tag,
                            onClick = { selectedTag = tag },
                            label = { Text(tag) },
                            leadingIcon = if (selectedTag == tag) {
                                { Icon(Icons.Default.Check, null, modifier = Modifier.size(16.dp)) }
                            } else null
                        )
                    }
                }
            }

            Button(
                onClick = {
                    scope.launch {
                        isCapturingLocation = true
                        try {
                            location = fusedLocationClient.lastLocation.await()
                        } catch (_: Exception) {
                            // Handle error
                        } finally {
                            isCapturingLocation = false
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (location != null) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = if (location != null) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                )
            ) {
                if (isCapturingLocation) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    Icon(if (location != null) Icons.Default.LocationOn else Icons.Default.MyLocation, null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(if (location != null) "Location Captured" else "Tap to Fetch Location")
                }
            }

            Button(
                onClick = {
                    if (amount.isNotEmpty() && merchant.isNotEmpty()) {
                        scope.launch {
                            val rawAmount = amount.toDouble()
                            val doubleAmount = Math.round(rawAmount * 100.0) / 100.0
                            val transaction = Transaction(
                                amount = if (isDebit) -doubleAmount else doubleAmount,
                                sender = merchant,
                                body = body,
                                // The time in the image, unless the day was changed.
                                date = draft?.time?.takeIf { date == draft.date }?.let {
                                    TransactionDate.timestamp(date, it.atDate(date).atZone(ZoneId.systemDefault()))
                                        .coerceAtMost(System.currentTimeMillis())
                                } ?: TransactionDate.timestamp(date),
                                category = category,
                                tag = selectedTag.trim(),
                                type = "manual",
                                latitude = location?.latitude,
                                longitude = location?.longitude,
                                syncStatus = "pending"
                            )
                            
                            // 1. Save locally IMMEDIATELY
                            val db = AppDatabase.getDatabase(context)
                            val localId = db.transactionDao().insertAndReturnId(transaction)
                            
                            // 2. Hide sheet IMMEDIATELY
                            sheetState.hide()
                            onTransactionSaved()
                            Toast.makeText(context, "Transaction saved locally", Toast.LENGTH_SHORT).show()

                            // Update widget
                            com.myapp.expensetracker.enqueueWidgetUpdate(context)

                            // 3. Sync to sheets in background via robust scope
                            com.myapp.expensetracker.GoogleSheetsLogger.logAsync(context, transaction, localId)
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
                shape = MaterialTheme.shapes.medium,
                enabled = amount.isNotEmpty() && merchant.isNotEmpty()
            ) {
                Text("Save Transaction", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}
