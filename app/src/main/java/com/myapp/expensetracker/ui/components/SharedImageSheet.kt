package com.myapp.expensetracker.ui.components

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.myapp.expensetracker.AiModel
import com.myapp.expensetracker.PaymentDraft
import com.myapp.expensetracker.PaymentImageReader
import com.myapp.expensetracker.worker.ModelDownloadWorker
import kotlinx.coroutines.CancellationException

private sealed interface ReadingState {
    data object Working : ReadingState
    data class Done(val draft: PaymentDraft) : ReadingState
    data class Failed(val reason: String) : ReadingState
}

/** Reads a shared image, then opens the add form with what it found. */
@Composable
fun SharedImageSheet(image: Uri, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val download by remember { ModelDownloadWorker.observe(context, AiModel.TEXT_READER) }
        .collectAsState(initial = ModelDownloadWorker.State.Idle)
    // Checked again each time the download changes state.
    val ready = remember(download) { AiModel.TEXT_READER.isInstalled(context) }

    // A second image shared before the first is saved starts over.
    key(image) {
        var state by remember { mutableStateOf<ReadingState>(ReadingState.Working) }

        LaunchedEffect(ready) {
            if (!ready || state is ReadingState.Done) return@LaunchedEffect
            state = try {
                ReadingState.Done(PaymentImageReader.read(context, image))
            } catch (e: CancellationException) {
                throw e
            } catch (e: PaymentImageReader.UnreadableImage) {
                ReadingState.Failed(e.message.orEmpty())
            } catch (e: Throwable) {
                // Running out of memory is an Error, and shouldn't close the app.
                ReadingState.Failed("Couldn't read this image.")
            }
        }

        val current = state
        when {
            current is ReadingState.Done -> ManualTransactionBottomSheet(
                onDismiss = onDismiss,
                onTransactionSaved = onDismiss,
                draft = current.draft
            )

            !ready -> DownloadSheet(download, onDismiss) {
                ModelDownloadWorker.start(context, AiModel.TEXT_READER)
            }

            current is ReadingState.Failed -> {
                var addByHand by remember { mutableStateOf(false) }
                if (addByHand) {
                    ManualTransactionBottomSheet(onDismiss, onDismiss)
                } else {
                    MessageSheet("Couldn't add this payment", current.reason, onDismiss) {
                        Button(onClick = { addByHand = true }) { Text("Enter it by hand") }
                    }
                }
            }

            else -> MessageSheet(
                "Reading image…", "This happens on your phone and can take a few seconds.", onDismiss
            ) { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        }
    }
}

@Composable
private fun DownloadSheet(
    download: ModelDownloadWorker.State,
    onDismiss: () -> Unit,
    onDownload: () -> Unit
) {
    val size = AiModel.TEXT_READER.sizeLabel
    when (download) {
        is ModelDownloadWorker.State.Running -> MessageSheet(
            "Downloading text reader", "${download.percent}% of $size", onDismiss
        ) {
            LinearProgressIndicator(
                progress = { download.percent / 100f }, modifier = Modifier.fillMaxWidth()
            )
        }

        ModelDownloadWorker.State.Waiting -> MessageSheet(
            "Downloading text reader", "Waiting for internet…", onDismiss
        ) { LinearProgressIndicator(Modifier.fillMaxWidth()) }

        else -> MessageSheet(
            "Read payments from images",
            (download as? ModelDownloadWorker.State.Failed)?.reason
                ?: "This needs a one-time download of $size. After that it works offline, and your images never leave your phone.",
            onDismiss
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onDownload) { Text("Download") }
                TextButton(onClick = onDismiss) { Text("Not now") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MessageSheet(
    title: String,
    message: String,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                title,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            content()
        }
    }
}
