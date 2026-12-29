package uk.co.jacksonsoftware.dosh.ui.wallet

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import uk.co.jacksonsoftware.dosh.core.Money
import uk.co.jacksonsoftware.dosh.payment.Bip321
import uk.co.jacksonsoftware.dosh.payment.PaymentSession
import uk.co.jacksonsoftware.dosh.ui.LocalGraph
import uk.co.jacksonsoftware.dosh.ui.components.SectionCard
import uk.co.jacksonsoftware.dosh.ui.components.ValueRow
import uk.co.jacksonsoftware.dosh.ui.theme.WarningAmber
import uk.co.jacksonsoftware.dosh.wallet.CashuSweeper

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WalletScreen(onBack: () -> Unit) {
    val graph = LocalGraph.current
    val settings by graph.settings.state.collectAsStateWithLifecycle()
    val balances by graph.bark.balances.collectAsStateWithLifecycle()
    val cashuBalances by graph.cashu.balances.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val focus = LocalFocusManager.current
    var busy by remember { mutableStateOf(false) }
    var minBoard by remember { mutableStateOf<Long?>(null) }

    fun run(label: String, onSuccess: () -> Unit = {}, action: suspend () -> String) {
        if (busy) return
        focus.clearFocus()
        scope.launch {
            busy = true
            // The app scope keeps a payment going if the merchant leaves this screen.
            val result = graph.appScope.async { runCatching { action() } }.await()
            busy = false
            result.onSuccess { onSuccess() }
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(
                result.getOrElse { "$label failed: ${it.message}" },
                withDismissAction = true,
                duration = SnackbarDuration.Long,
            )
        }
    }

    LaunchedEffect(Unit) {
        graph.bark.refreshBalances()
        graph.cashu.refreshBalances()
        minBoard = graph.bark.minBoardAmountSat()
    }

    Scaffold(
        topBar = {
            Box {
                TopAppBar(
                    title = { Text("Wallet") },
                    navigationIcon = {
                        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                    },
                )
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.BottomCenter))
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding()
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val b = balances
            SectionCard("Ark") {
                if (b == null) {
                    Text("Wallet not connected", color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    ValueRow("Spendable", Money.formatSats(b.spendableSat), emphasise = true)
                    // Expired or too-deep VTXOs: not sendable until a round refreshes them.
                    if (b.needsRefreshSat > 0) ValueRow("Needs refresh", Money.formatSats(b.needsRefreshSat))
                    if (b.pendingInRoundSat > 0) ValueRow("Refreshing in round", Money.formatSats(b.pendingInRoundSat))
                    if (b.pendingArkoorSendSat > 0) ValueRow("Outgoing Ark", Money.formatSats(b.pendingArkoorSendSat))
                    if (b.pendingOffboardSat > 0) ValueRow("Moving on-chain", Money.formatSats(b.pendingOffboardSat))
                    if (b.claimableLightningReceiveSat > 0) {
                        ValueRow("Incoming Lightning", Money.formatSats(b.claimableLightningReceiveSat))
                    }
                    if (b.pendingLightningSendSat > 0) ValueRow("Outgoing Lightning", Money.formatSats(b.pendingLightningSendSat))
                    if (b.pendingBoardSat > 0) ValueRow("Boarding", Money.formatSats(b.pendingBoardSat))
                    if (b.pendingExitSat > 0) ValueRow("Exiting", Money.formatSats(b.pendingExitSat))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(enabled = !busy, onClick = { run("Sync") { graph.bark.sync(); "Wallet synced" } }) { Text("Sync") }
                    OutlinedButton(enabled = !busy, onClick = {
                        run("Refresh") { graph.bark.maintenanceRefresh() }
                    }) { Text("Refresh VTXOs") }
                }
            }

            val onchainConfirmed = b?.onchainConfirmedSat ?: 0
            val onchainPending = b?.onchainPendingSat ?: 0
            if (settings.acceptOnchain || onchainConfirmed + onchainPending > 0) {
                SectionCard("On-chain") {
                    ValueRow("Confirmed", Money.formatSats(onchainConfirmed))
                    if (onchainPending > 0) ValueRow("Unconfirmed", Money.formatSats(onchainPending))
                    if (onchainConfirmed + onchainPending > 0) {
                        val boardable = onchainConfirmed >= (minBoard ?: Long.MAX_VALUE)
                        OutlinedButton(
                            enabled = boardable && !busy,
                            onClick = {
                                run("Board") {
                                    val board = graph.bark.boardAll()
                                    "Boarding ${Money.formatSats(board.amountSats.toLong())} into Ark (tx ${board.txid.take(12)}…)"
                                }
                            },
                        ) { Text("Move on-chain funds to Ark") }
                        if (!boardable) {
                            minBoard?.let {
                                Text(
                                    "Boarding needs at least ${Money.formatSats(it)} confirmed.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            val ecash = cashuBalances.filterValues { it > 0 }
            if (settings.cashuEnabled || ecash.isNotEmpty()) {
                SectionCard("Cashu") {
                    if (ecash.isEmpty()) ValueRow("Balance", Money.formatSats(0))
                    ecash.forEach { (mint, sats) -> ValueRow(PaymentSession.host(mint), Money.formatSats(sats)) }
                    if (ecash.isNotEmpty()) {
                        Text(
                            "Ecash is an IOU from the mint operator. Move it to your Bark wallet regularly.",
                            style = MaterialTheme.typography.bodySmall,
                            color = WarningAmber,
                        )
                        Button(
                            enabled = !busy,
                            onClick = {
                                run("Moving ecash to Bark") {
                                    graph.sweeper.sweepAbove(1).joinToString("\n") { result ->
                                        when (result) {
                                            is CashuSweeper.Result.Swept ->
                                                "Moved ${Money.formatSats(result.amountSat)} from ${PaymentSession.host(result.mint)} " +
                                                    "(fees ${Money.formatSats(result.feeSat)})"
                                            is CashuSweeper.Result.Unconfirmed ->
                                                "${PaymentSession.host(result.mint)} reports ${Money.formatSats(result.amountSat)} " +
                                                    "sent, but Bark has not received it yet"
                                            is CashuSweeper.Result.Skipped -> result.reason
                                        }
                                    }.ifEmpty { "Nothing to move" }
                                }
                            },
                        ) { Text("Move ecash to Bark") }
                    }
                }
            }

            WithdrawCard(busy) { destination, amount, onSent ->
                run("Withdrawal", onSent) { graph.withdraw(destination, amount) }
            }
        }
    }
}

@Composable
private fun WithdrawCard(busy: Boolean, onWithdraw: (destination: String, amountSat: Long?, onSent: () -> Unit) -> Unit) {
    var destination by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        val scanned = result.contents?.let(Bip321::parseScan) ?: return@rememberLauncherForActivityResult
        destination = scanned.destination
        // Keep a typed amount for addresses: an empty amount would send the whole balance on-chain.
        if (scanned.amountSat != null || scanned.isInvoice) amount = scanned.amountSat?.toString().orEmpty()
    }
    SectionCard("Withdraw") {
        OutlinedTextField(
            value = destination,
            onValueChange = { destination = it.trim() },
            label = { Text("Invoice, Lightning/Ark/Bitcoin address") },
            trailingIcon = {
                IconButton(onClick = {
                    scanner.launch(
                        ScanOptions()
                            .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                            .setPrompt("Scan an invoice or address")
                            .setBeepEnabled(false),
                    )
                }) { Icon(Icons.Filled.PhotoCamera, contentDescription = "Scan QR code") }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = amount,
            onValueChange = { value -> amount = value.filter(Char::isDigit).take(10) },
            label = { Text("Amount (sats)") },
            supportingText = { Text("Leave empty to send an invoice's amount, or the full Ark balance on-chain") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            enabled = destination.isNotBlank() && !busy,
            onClick = {
                onWithdraw(destination, amount.toLongOrNull()) {
                    destination = ""
                    amount = ""
                }
            },
        ) { Text("Send") }
    }
}
