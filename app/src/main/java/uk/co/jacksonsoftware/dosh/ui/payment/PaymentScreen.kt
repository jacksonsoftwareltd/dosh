package uk.co.jacksonsoftware.dosh.ui.payment

import android.nfc.NfcAdapter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.material.icons.filled.Print
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import uk.co.jacksonsoftware.dosh.core.Money
import uk.co.jacksonsoftware.dosh.payment.Bip321
import uk.co.jacksonsoftware.dosh.payment.PaymentRecord
import uk.co.jacksonsoftware.dosh.payment.PaymentRequests
import uk.co.jacksonsoftware.dosh.payment.PaymentSession
import uk.co.jacksonsoftware.dosh.payment.PaymentState
import uk.co.jacksonsoftware.dosh.ui.LocalGraph
import uk.co.jacksonsoftware.dosh.ui.components.QrCode
import uk.co.jacksonsoftware.dosh.ui.components.SuccessHeader
import uk.co.jacksonsoftware.dosh.ui.theme.WarningAmber

private enum class QrOption(val label: String, val hint: String) {
    ALL("Any wallet", "Lightning, Ark or on-chain: the wallet picks the best option"),
    LIGHTNING("Lightning", "Lightning invoice"),
    ARK("Ark", "Instant Ark payment (Bark, Noah and other Ark wallets)"),
    ONCHAIN("On-chain", "On-chain Bitcoin payment"),
    ;

    fun content(r: PaymentRequests): String? = when (this) {
        ALL -> r.qrUnified
        LIGHTNING -> r.bolt11?.let { "lightning:$it".uppercase() }
        ARK -> r.arkAddress?.let { Bip321.build(amountSat = r.amountSat, ark = it) }
        ONCHAIN -> r.onchainAddress?.let { Bip321.legacyOnchain(it, r.amountSat) }
    }
}

@Composable
fun PaymentScreen(onExit: () -> Unit) {
    val graph = LocalGraph.current
    val session by graph.payments.active.collectAsStateWithLifecycle()
    val current = session
    if (current == null) {
        LaunchedEffect(Unit) { onExit() }
        return
    }
    val state by current.state.collectAsStateWithLifecycle()
    val leave = {
        if (state is PaymentState.Paid || state is PaymentState.Failed) graph.payments.dismiss() else graph.payments.cancel()
        onExit()
    }
    BackHandler(onBack = leave)

    Scaffold { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (val s = state) {
                PaymentState.Preparing, is PaymentState.Awaiting -> PaymentRequest(
                    current, s as? PaymentState.Awaiting, onCancel = leave,
                )
                is PaymentState.Paid -> PaymentComplete(s.record, onNewSale = leave)
                is PaymentState.Failed -> Centered {
                    Icon(Icons.Filled.ErrorOutline, null, Modifier.size(96.dp), tint = MaterialTheme.colorScheme.error)
                    Text("Could not create a payment request", style = MaterialTheme.typography.titleLarge)
                    Text(s.message, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onClick = leave) { Text("Back") }
                }
            }
        }
    }
}

@Composable
private fun PaymentRequest(session: PaymentSession, awaiting: PaymentState.Awaiting?, onCancel: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        AmountHeader(session)
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (awaiting == null) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    CircularProgressIndicator()
                    Text("Preparing payment request…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                AwaitingPayment(awaiting)
            }
        }
        OutlinedButton(onClick = onCancel, modifier = Modifier.padding(horizontal = 8.dp).fillMaxWidth().height(52.dp)) {
            Text("Cancel")
        }
    }
}

@Composable
private fun AwaitingPayment(state: PaymentState.Awaiting) {
    val graph = LocalGraph.current
    val settings by graph.settings.state.collectAsStateWithLifecycle()
    val requests = state.requests
    val options = remember(requests) { QrOption.entries.filter { it.content(requests) != null } }
    var selected by remember(requests) { mutableStateOf(options.first()) }
    val nfcAvailable = settings.nfcEnabled && NfcAdapter.getDefaultAdapter(LocalContext.current) != null

    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (options.size > 1) {
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
            ) {
                options.forEach { option ->
                    FilterChip(
                        selected = option == selected,
                        onClick = { selected = option },
                        label = { Text(option.label, style = MaterialTheme.typography.labelMedium) },
                    )
                }
            }
        }
        QrCode(selected.content(requests) ?: requests.qrUnified, Modifier.size(300.dp))
        Text(
            selected.hint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (nfcAvailable) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.Nfc, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(
                    if (state.payerNearby) "Phone connected, keep it close…" else "Or tap a phone or Bolt Card",
                    fontWeight = FontWeight.Medium,
                )
            }
        }
        state.status?.let { Text(it, textAlign = TextAlign.Center, color = WarningAmber) }
        requests.notices.forEach {
            Text(it, style = MaterialTheme.typography.bodySmall, color = WarningAmber, textAlign = TextAlign.Center)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Text("Waiting for payment", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun AmountHeader(session: PaymentSession) {
    val fiat = session.fiat
    if (fiat != null) {
        Text(Money.formatFiat(fiat.minor, Money.fiat(fiat.code)), fontSize = 36.sp, fontWeight = FontWeight.Bold)
        Text(Money.formatSats(session.amountSat), color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        Text(Money.formatSats(session.amountSat), fontSize = 36.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun PaymentComplete(record: PaymentRecord, onNewSale: () -> Unit) {
    val graph = LocalGraph.current
    val printerAvailable by graph.printer.available.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var printStatus by remember { mutableStateOf<String?>(null) }
    val print = {
        scope.launch {
            printStatus = "Printing…"
            printStatus = runCatching { graph.printReceipt(record) }
                .fold(onSuccess = { "Receipt printed" }, onFailure = { it.message ?: "Printing failed" })
        }
        Unit
    }
    LaunchedEffect(record.id) {
        if (graph.settings.current.autoPrint && graph.printer.available.value) print()
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Spacer(Modifier.weight(1f))
        SuccessHeader("Payment received", MaterialTheme.typography.headlineMedium)
        val fiat = record.fiatCode?.let(Money::fiat)
        val sats = Money.formatSats(record.receivedSat)
        val fiatAmount = if (fiat != null && record.fiatMinor != null) {
            Money.formatFiat(record.fiatMinor, fiat)
        } else {
            null
        }
        Text(fiatAmount ?: sats, fontSize = 36.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text(
            if (fiatAmount != null) "$sats via ${record.rail.label}" else "via ${record.rail.label}",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (record.receivedSat > record.amountSat) {
            Text("Overpaid by ${Money.formatSats(record.receivedSat - record.amountSat)}", color = WarningAmber)
        }
        if (!record.confirmed) Text("Unconfirmed on-chain payment", color = WarningAmber)
        if (record.rail.custodial) {
            Text(
                "Held by a Cashu mint until moved to your Bark wallet",
                color = WarningAmber,
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
            )
        }
        record.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center) }
        Spacer(Modifier.weight(1f))
        if (printerAvailable) {
            OutlinedButton(onClick = print, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Icon(Icons.Filled.Print, contentDescription = null)
                Spacer(Modifier.size(8.dp))
                Text("Print receipt")
            }
        }
        printStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        Button(onClick = onNewSale, modifier = Modifier.fillMaxWidth().height(56.dp)) {
            Text("New sale", fontSize = 18.sp)
        }
    }
}

@Composable
private fun Centered(content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) { content() }
}
