package uk.co.jacksonsoftware.dosh.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import uk.co.jacksonsoftware.dosh.BuildConfig
import uk.co.jacksonsoftware.dosh.settings.NfcRecordMode
import uk.co.jacksonsoftware.dosh.ui.LocalGraph
import uk.co.jacksonsoftware.dosh.ui.components.CurrencySelector
import uk.co.jacksonsoftware.dosh.ui.components.PinSetupContent
import uk.co.jacksonsoftware.dosh.ui.components.PinUnlockScreen
import uk.co.jacksonsoftware.dosh.ui.components.SectionCard
import uk.co.jacksonsoftware.dosh.ui.components.SwitchRow
import uk.co.jacksonsoftware.dosh.ui.components.ValueRow
import uk.co.jacksonsoftware.dosh.ui.onboarding.SeedWords
import uk.co.jacksonsoftware.dosh.ui.theme.WarningAmber

private sealed interface PinAction {
    data object SetNew : PinAction
    data object VerifyForChange : PinAction
    data object VerifyForRemove : PinAction
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val graph = LocalGraph.current
    val s by graph.settings.state.collectAsStateWithLifecycle()
    val pinSet by graph.pins.isSet.collectAsStateWithLifecycle()
    val update = graph.settings::update
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var confirmReveal by remember { mutableStateOf(false) }
    var revealed by remember { mutableStateOf<String?>(null) }
    var pinAction by remember { mutableStateOf<PinAction?>(null) }

    when (pinAction) {
        PinAction.VerifyForChange -> {
            PinUnlockScreen(
                title = "Current Manager PIN",
                subtitle = "Enter your current PIN to change it",
                pinStore = graph.pins,
                onUnlocked = { pinAction = PinAction.SetNew },
                onCancel = { pinAction = null },
            )
            return
        }
        PinAction.VerifyForRemove -> {
            PinUnlockScreen(
                title = "Remove Manager PIN",
                subtitle = "Enter your current PIN to disable the lock",
                pinStore = graph.pins,
                onUnlocked = {
                    graph.pins.clearPin()
                    pinAction = null
                    scope.launch { snackbar.showSnackbar("Manager PIN removed") }
                },
                onCancel = { pinAction = null },
            )
            return
        }
        PinAction.SetNew -> {
            var saving by remember { mutableStateOf(false) }
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = { Text(if (pinSet) "Change Manager PIN" else "Set Manager PIN") },
                        navigationIcon = {
                            IconButton(enabled = !saving, onClick = { pinAction = null }) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                            }
                        },
                    )
                },
            ) { padding ->
                Column(
                    Modifier
                        .padding(padding)
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    PinSetupContent(
                        title = if (pinSet) "New Manager PIN" else "Set Manager PIN",
                        subtitle = "Protects Wallet withdrawals, Settings, and your recovery phrase.",
                        busy = saving,
                        onConfirmed = { pin ->
                            saving = true
                            scope.launch {
                                graph.pins.setPin(pin)
                                pinAction = null
                                snackbar.showSnackbar("Manager PIN saved")
                            }
                        },
                    )
                }
            }
            return
        }
        null -> Unit
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
            )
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
            SectionCard("Business & receipts") {
                TextSetting("Business name", s.merchantName) { v -> update { it.copy(merchantName = v) } }
                TextSetting("Address (receipt header)", s.merchantAddress, singleLine = false) { v ->
                    update { it.copy(merchantAddress = v) }
                }
                TextSetting("Receipt footer", s.receiptFooter, singleLine = false) { v -> update { it.copy(receiptFooter = v) } }
                SwitchRow("Print receipts automatically", s.autoPrint, { v -> update { it.copy(autoPrint = v) } })
                SwitchRow("Play a sound when paid", s.paymentSound, { v -> update { it.copy(paymentSound = v) } })
            }

            SectionCard("Security") {
                ValueRow("Manager PIN", if (pinSet) "Enabled" else "Not set", emphasise = pinSet)
                Text(
                    "Requires a PIN to open Wallet and Settings while keeping the till open for staff.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (pinSet) {
                        OutlinedButton(onClick = { pinAction = PinAction.VerifyForChange }) { Text("Change PIN") }
                        OutlinedButton(onClick = { pinAction = PinAction.VerifyForRemove }) { Text("Remove PIN") }
                    } else {
                        OutlinedButton(onClick = { pinAction = PinAction.SetNew }) { Text("Set Manager PIN") }
                    }
                }
            }

            SectionCard("Currency") {
                Text(
                    "Select one or more fiat currencies to show on the till.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                CurrencySelector(s.fiatCurrencies) { next ->
                    update {
                        it.copy(
                            fiatCurrencies = next,
                            enterInFiat = if (next.isEmpty()) false else it.enterInFiat,
                        )
                    }
                }
                if (s.fiatCurrencies.isNotEmpty()) {
                    SwitchRow("Enter amounts in ${s.fiatCurrency} by default", s.enterInFiat, { v -> update { it.copy(enterInFiat = v) } })
                }
                Text(
                    "Exchange rates from mempool.space",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            SectionCard("Self-custodial payment methods") {
                SwitchRow("Show Ark address", s.acceptArk, { v -> update { it.copy(acceptArk = v) } })
                SwitchRow("Accept on-chain payments", s.acceptOnchain, { v -> update { it.copy(acceptOnchain = v) } })
                if (s.acceptOnchain) {
                    SwitchRow(
                        "Wait for 1 confirmation",
                        s.onchainRequireConfirmation,
                        { v -> update { it.copy(onchainRequireConfirmation = v) } },
                        detail = "Otherwise on-chain payments are accepted when seen in the mempool",
                    )
                }
            }

            SectionCard("Cashu ecash (custodial)") {
                Text(
                    "Mints hold ecash funds on your behalf. Only trust mints you know, and move ecash to Bark often.",
                    style = MaterialTheme.typography.bodySmall,
                    color = WarningAmber,
                )
                SwitchRow("Accept Cashu ecash over NFC", s.cashuEnabled, { v ->
                    update { it.copy(cashuEnabled = v) }
                    graph.refreshCashu()
                })
                if (s.cashuEnabled) {
                    SwitchRow(
                        "Lightning via mint when Ark is down",
                        s.cashuLightningFallback,
                        { v -> update { it.copy(cashuLightningFallback = v) } },
                    )
                    SwitchRow("Move ecash to Bark automatically", s.cashuAutoSweep, { v -> update { it.copy(cashuAutoSweep = v) } })
                    if (s.cashuAutoSweep) {
                        TextSetting(
                            label = "Move when a mint holds (sats)",
                            initial = s.cashuSweepThresholdSat.toString(),
                            keyboardType = KeyboardType.Number,
                        ) { v -> v.toLongOrNull()?.let { amount -> update { it.copy(cashuSweepThresholdSat = amount) } } }
                    }
                    TextSetting("Trusted mints (one per line)", s.cashuMints.joinToString("\n"), singleLine = false) { v ->
                        update { it.copy(cashuMints = v.lines().map(String::trim).filter(String::isNotEmpty)) }
                        graph.refreshCashu()
                    }
                }
            }

            SectionCard("NFC tap to pay") {
                SwitchRow(
                    "Enable NFC tap to pay",
                    s.nfcEnabled,
                    { v -> update { it.copy(nfcEnabled = v) } },
                    detail = "Let customers tap phones or Bolt Cards on the terminal",
                )
                if (s.nfcEnabled) {
                    NfcRecordMode.entries.forEach { mode ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { update { it.copy(nfcRecordMode = mode) } },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = s.nfcRecordMode == mode, onClick = { update { it.copy(nfcRecordMode = mode) } })
                            Text(mode.label)
                        }
                    }
                    Text(
                        "URI records open the customer's wallet app; Text records suit Numo-compatible ecash wallets.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            SectionCard("Wallet") {
                ValueRow("Network", graph.network.name)
                ValueRow("Ark server", graph.network.arkServer.removePrefix("https://"))
                ValueRow("Esplora", graph.network.esplora.removePrefix("https://"))
                OutlinedButton(onClick = { confirmReveal = true }) { Text("Show recovery phrase") }
            }

            SectionCard("About") {
                ValueRow("Version", BuildConfig.VERSION_NAME)
                ValueRow("Bark SDK", BuildConfig.BARK_VERSION)
                ValueRow("Cashu CDK", BuildConfig.CDK_VERSION)
            }
        }
    }

    if (confirmReveal) {
        AlertDialog(
            onDismissRequest = { confirmReveal = false },
            title = { Text("Show recovery phrase?") },
            text = { Text("Anyone who sees these words can take the funds. Make sure nobody is watching the screen.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmReveal = false
                    revealed = graph.revealMnemonic()
                }) { Text("Show") }
            },
            dismissButton = { TextButton(onClick = { confirmReveal = false }) { Text("Cancel") } },
        )
    }
    revealed?.let { words ->
        AlertDialog(
            onDismissRequest = { revealed = null },
            title = { Text("Recovery phrase") },
            text = { SeedWords(words) },
            confirmButton = { TextButton(onClick = { revealed = null }) { Text("Done") } },
        )
    }
}

@Composable
private fun TextSetting(
    label: String,
    initial: String,
    singleLine: Boolean = true,
    keyboardType: KeyboardType = KeyboardType.Text,
    onSave: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    OutlinedTextField(
        value = text,
        onValueChange = {
            text = it
            onSave(it)
        },
        label = { Text(label) },
        singleLine = singleLine,
        minLines = if (singleLine) 1 else 2,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        modifier = Modifier.fillMaxWidth(),
    )
}
