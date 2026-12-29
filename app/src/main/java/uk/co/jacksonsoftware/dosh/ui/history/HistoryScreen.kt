package uk.co.jacksonsoftware.dosh.ui.history

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import uk.co.jacksonsoftware.dosh.R
import uk.co.jacksonsoftware.dosh.core.Money
import uk.co.jacksonsoftware.dosh.payment.PaymentRecord
import uk.co.jacksonsoftware.dosh.print.ReceiptLine
import uk.co.jacksonsoftware.dosh.ui.LocalGraph
import uk.co.jacksonsoftware.dosh.ui.theme.WarningAmber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(onBack: () -> Unit) {
    val graph = LocalGraph.current
    val records by graph.history.records.collectAsStateWithLifecycle()
    var selected by remember { mutableStateOf<PaymentRecord?>(null) }
    val dateFormat = remember { SimpleDateFormat("dd MMM HH:mm", Locale.UK) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Sales") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
            )
        },
    ) { padding ->
        if (records.isEmpty()) {
            Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No sales yet", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            LazyColumn(Modifier.padding(padding).fillMaxSize()) {
                item {
                    val total = records.sumOf { it.receivedSat }
                    ListItem(headlineContent = { Text("${records.size} sales · ${Money.formatSats(total)}") })
                    HorizontalDivider()
                }
                items(records, key = { "${it.id}-${it.createdAt}" }) { record ->
                    val fiat = record.fiatCode?.let(Money::fiat)
                    ListItem(
                        headlineContent = {
                            Text(
                                if (fiat != null && record.fiatMinor != null) {
                                    "${Money.formatFiat(record.fiatMinor, fiat)} · ${Money.formatSats(record.receivedSat)}"
                                } else {
                                    Money.formatSats(record.receivedSat)
                                },
                            )
                        },
                        supportingContent = { Text("${record.rail.label} · ${dateFormat.format(Date(record.createdAt))}") },
                        trailingContent = {
                            when {
                                !record.confirmed -> Text("Unconfirmed", color = WarningAmber)
                                record.rail.custodial -> Text("Custodial", color = WarningAmber)
                            }
                        },
                        modifier = Modifier.clickable { selected = record },
                    )
                    HorizontalDivider()
                }
            }
        }
    }

    selected?.let { record -> ReceiptDialog(record, onDismiss = { selected = null }) }
}

@Composable
private fun ReceiptDialog(record: PaymentRecord, onDismiss: () -> Unit) {
    val graph = LocalGraph.current
    val printerAvailable by graph.printer.available.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }
    val lines = remember(record) { graph.receiptLines(record) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Receipt") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Column(
                    Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 8.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Image(
                        painterResource(R.drawable.receipt_bitcoin),
                        contentDescription = "Bitcoin",
                        modifier = Modifier.size(56.dp),
                    )
                    lines.forEach { line ->
                        Text(
                            line.text,
                            modifier = Modifier.fillMaxWidth(),
                            color = Color.Black,
                            textAlign = when (line.align) {
                                ReceiptLine.Align.CENTER -> TextAlign.Center
                                ReceiptLine.Align.RIGHT -> TextAlign.Right
                                ReceiptLine.Align.LEFT -> TextAlign.Left
                            },
                            fontFamily = FontFamily.Monospace,
                            fontWeight = if (line.bold) FontWeight.Bold else FontWeight.Normal,
                            fontSize = if (line.large) 16.sp else 12.sp,
                            lineHeight = if (line.large) 21.sp else 16.sp,
                            letterSpacing = 0.sp,
                        )
                    }
                }
                status?.let { Text(it, modifier = Modifier.padding(top = 8.dp)) }
            }
        },
        confirmButton = {
            if (printerAvailable) {
                TextButton(onClick = {
                    scope.launch {
                        status = "Printing…"
                        status = runCatching { graph.printReceipt(record) }
                            .fold(onSuccess = { "Receipt printed" }, onFailure = { it.message ?: "Printing failed" })
                    }
                }) { Text("Print") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
