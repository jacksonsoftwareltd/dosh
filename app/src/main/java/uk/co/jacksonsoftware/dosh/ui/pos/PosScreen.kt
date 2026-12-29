package uk.co.jacksonsoftware.dosh.ui.pos

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import uk.co.jacksonsoftware.dosh.WalletState
import uk.co.jacksonsoftware.dosh.core.Money
import uk.co.jacksonsoftware.dosh.payment.FiatSnapshot
import uk.co.jacksonsoftware.dosh.ui.LocalGraph
import uk.co.jacksonsoftware.dosh.ui.Routes
import uk.co.jacksonsoftware.dosh.ui.components.NetworkBadge
import uk.co.jacksonsoftware.dosh.ui.theme.WarningAmber

private const val MAX_SATS = 100_000_000L
private const val MAX_FIAT_MINOR = 99_999_999L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PosScreen(onCharge: () -> Unit, onOpen: (String) -> Unit) {
    val graph = LocalGraph.current
    val haptics = LocalHapticFeedback.current
    val settings by graph.settings.state.collectAsStateWithLifecycle()
    val prices by graph.prices.prices.collectAsStateWithLifecycle()
    val walletState by graph.walletState.collectAsStateWithLifecycle()

    val enabledFiats = settings.fiatCurrencies.map(Money::fiat)
    var entry by rememberSaveable { mutableLongStateOf(0L) }
    var activeUnit by rememberSaveable {
        mutableStateOf(if (settings.enterInFiat && enabledFiats.isNotEmpty()) enabledFiats.first().code else "sats")
    }
    LaunchedEffect(settings.fiatCurrencies, settings.enterInFiat) {
        if (activeUnit != "sats" && activeUnit !in settings.fiatCurrencies) {
            activeUnit = if (settings.enterInFiat && enabledFiats.isNotEmpty()) enabledFiats.first().code else "sats"
            entry = 0
        }
    }

    val selectedFiat = enabledFiats.firstOrNull { it.code == activeUnit }
    val displayFiat = selectedFiat ?: enabledFiats.firstOrNull() ?: Money.fiat(settings.fiatCurrency)
    val rate = prices?.perBtc?.get(displayFiat.code)
    val fiatMode = selectedFiat != null && rate != null

    val amountSat = if (fiatMode) Money.fiatMinorToSats(entry, selectedFiat, rate) else entry
    val primary = if (fiatMode) Money.formatFiat(entry, selectedFiat) else Money.formatSats(entry)
    val secondary = when {
        fiatMode -> "≈ " + Money.formatSats(amountSat)
        enabledFiats.isEmpty() -> ""
        rate != null -> "≈ " + Money.formatFiat(Money.satsToFiatMinor(entry, displayFiat, rate), displayFiat)
        else -> "Exchange rate unavailable"
    }
    val ready = walletState as? WalletState.Ready
    val canCharge = amountSat > 0 && ready != null && (ready.barkReady || ready.cashuReady)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(settings.merchantName, maxLines = 1)
                        NetworkBadge(graph.network)
                    }
                },
                actions = {
                    IconButton(onClick = { onOpen(Routes.HISTORY) }) {
                        Icon(Icons.AutoMirrored.Filled.ReceiptLong, contentDescription = "Sales")
                    }
                    IconButton(onClick = { onOpen(Routes.WALLET) }) {
                        Icon(Icons.Filled.AccountBalanceWallet, contentDescription = "Wallet")
                    }
                    IconButton(onClick = { onOpen(Routes.SETTINGS) }) {
                        Icon(Icons.Filled.Settings, contentDescription = "Settings")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            StatusBanner(
                walletState = walletState,
                onRetry = graph::retryBark,
            )
            Spacer(Modifier.weight(1f))
            Text(
                primary,
                autoSize = TextAutoSize.StepBased(minFontSize = 16.sp, maxFontSize = 48.sp, stepSize = 1.sp),
                lineHeight = 56.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                textAlign = TextAlign.Center,
            )
            Text(secondary, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(
                Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                enabledFiats.forEach { fiatOption ->
                    val optionRate = prices?.perBtc?.get(fiatOption.code)
                    FilterChip(
                        selected = fiatMode && selectedFiat.code == fiatOption.code,
                        enabled = optionRate != null,
                        onClick = { activeUnit = fiatOption.code; entry = 0 },
                        label = { Text(fiatOption.code) },
                    )
                }
                FilterChip(
                    selected = !fiatMode,
                    onClick = { activeUnit = "sats"; entry = 0 },
                    label = { Text("sats") },
                )
            }
            Spacer(Modifier.weight(1f))
            Keypad(
                onDigit = { digit ->
                    val limit = if (fiatMode) MAX_FIAT_MINOR else MAX_SATS
                    val next = entry * 10 + digit
                    if (next <= limit) entry = next
                },
                onDoubleZero = {
                    val limit = if (fiatMode) MAX_FIAT_MINOR else MAX_SATS
                    if (entry * 100 <= limit) entry *= 100
                },
                onBackspace = { entry /= 10 },
            )
            val keyGap = 8.dp
            Spacer(Modifier.height(keyGap))
            Row(Modifier.fillMaxWidth().height(64.dp)) {
                Button(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.KeyboardTap)
                        entry = 0
                    },
                    enabled = entry != 0L,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                    modifier = Modifier.weight(1f).fillMaxHeight().padding(end = keyGap * 2 / 3)
                        .semantics { contentDescription = "Clear amount" },
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Text("C", fontSize = 24.sp, fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = {
                        val snapshot = if (enabledFiats.isNotEmpty() && rate != null) {
                            FiatSnapshot(
                                displayFiat.code,
                                if (fiatMode) entry else Money.satsToFiatMinor(entry, displayFiat, rate),
                                rate,
                            )
                        } else {
                            null
                        }
                        graph.payments.start(amountSat, snapshot)
                        entry = 0
                        onCharge()
                    },
                    enabled = canCharge,
                    modifier = Modifier.weight(2f).fillMaxHeight().padding(start = keyGap / 3),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Text("Charge", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun StatusBanner(walletState: WalletState, onRetry: () -> Unit) {
    when {
        walletState is WalletState.Opening -> Banner("Connecting to the Ark server…", showProgress = true)
        walletState is WalletState.Ready && !walletState.barkReady -> Banner(
            text = "Ark unavailable." + if (walletState.cashuReady) " Cashu fallback active." else "",
            action = "Retry",
            onAction = onRetry,
        )
    }
}

@Composable
private fun Banner(text: String, showProgress: Boolean = false, action: String? = null, onAction: () -> Unit = {}) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (showProgress) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.size(8.dp))
            }
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = WarningAmber)
            if (action != null) TextButton(onClick = onAction) { Text(action) }
        }
    }
}

@Composable
private fun Keypad(onDigit: (Int) -> Unit, onDoubleZero: () -> Unit, onBackspace: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("00", "0", "⌫"))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { key ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(64.dp)
                            .clickable {
                                haptics.performHapticFeedback(HapticFeedbackType.KeyboardTap)
                                when (key) {
                                    "⌫" -> onBackspace()
                                    "00" -> onDoubleZero()
                                    else -> onDigit(key.toInt())
                                }
                            },
                    ) {
                        Row(Modifier.fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
                            if (key == "⌫") {
                                Icon(
                                    Icons.AutoMirrored.Filled.Backspace,
                                    contentDescription = "Delete",
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            } else {
                                Text(
                                    key,
                                    modifier = Modifier.fillMaxWidth(),
                                    textAlign = TextAlign.Center,
                                    fontSize = 28.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
