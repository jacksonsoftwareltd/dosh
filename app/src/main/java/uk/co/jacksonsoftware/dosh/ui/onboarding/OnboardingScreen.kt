package uk.co.jacksonsoftware.dosh.ui.onboarding

import android.nfc.NfcAdapter
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import uk.co.jacksonsoftware.dosh.ui.LocalGraph
import uk.co.jacksonsoftware.dosh.ui.components.CurrencySelector
import uk.co.jacksonsoftware.dosh.ui.components.NetworkBadge
import uk.co.jacksonsoftware.dosh.ui.components.PinSetupContent
import uk.co.jacksonsoftware.dosh.ui.components.SectionCard
import uk.co.jacksonsoftware.dosh.ui.components.SuccessHeader
import uk.co.jacksonsoftware.dosh.ui.components.SwitchRow
import uk.co.jacksonsoftware.dosh.ui.theme.BitcoinOrange
import uk.co.jacksonsoftware.dosh.ui.theme.WarningAmber

private sealed interface Step {
    data object Welcome : Step
    data class Backup(val words: String) : Step
    data object Restore : Step
    data object ShopAndCurrency : Step
    data object Payments : Step
    data object Pin : Step
}

@Composable
fun OnboardingScreen(walletAlreadyCreated: Boolean = false) {
    val graph = LocalGraph.current
    val settings by graph.settings.state.collectAsStateWithLifecycle()
    val printerAvailable by graph.printer.available.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val nfcHardware = remember(context) { NfcAdapter.getDefaultAdapter(context) != null }
    val scope = rememberCoroutineScope()
    var step by remember(walletAlreadyCreated) {
        mutableStateOf<Step>(if (walletAlreadyCreated) Step.ShopAndCurrency else Step.Welcome)
    }

    fun finishSetup() {
        graph.settings.update { it.copy(awaitingTillOpen = true) }
    }

    Scaffold { padding ->
        if (walletAlreadyCreated && settings.awaitingTillOpen) {
            SetupComplete(Modifier.padding(padding)) {
                graph.settings.update { it.copy(setupComplete = true, awaitingTillOpen = false) }
            }
            return@Scaffold
        }
        Column(
            Modifier
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding()
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            when (val current = step) {
                Step.Welcome -> {
                    Spacer(Modifier.height(48.dp))
                    Icon(Icons.Filled.Bolt, contentDescription = null, tint = BitcoinOrange, modifier = Modifier.size(96.dp))
                    Text("Dosh", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                    NetworkBadge(graph.network)
                    Text(
                        "Accept Lightning, Ark, on-chain and tap-to-pay Bitcoin payments into a wallet only you control.",
                        textAlign = TextAlign.Center,
                    )
                    if (graph.network.isTestnet) {
                        Text(
                            "This build uses ${graph.network.name}. Coins have no value.",
                            color = WarningAmber,
                            textAlign = TextAlign.Center,
                        )
                    }
                    Spacer(Modifier.height(24.dp))
                    Button(onClick = { step = Step.Backup(graph.generateMnemonic()) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Create new wallet")
                    }
                    OutlinedButton(onClick = { step = Step.Restore }, modifier = Modifier.fillMaxWidth()) {
                        Text("Restore from recovery phrase")
                    }
                }
                is Step.Backup -> {
                    var saved by remember { mutableStateOf(false) }
                    Text("Recovery phrase", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(
                        "Write these words down and keep them offline. They restore your Bark and Cashu funds.",
                        textAlign = TextAlign.Center,
                    )
                    SeedWords(current.words)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = saved, onCheckedChange = { saved = it })
                        Text("I have written down my recovery phrase")
                    }
                    Button(
                        enabled = saved,
                        onClick = {
                            graph.initialiseWallet(current.words, restore = false)
                            step = Step.ShopAndCurrency
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Continue") }
                    TextButton(onClick = { step = Step.Welcome }) { Text("Back") }
                }
                Step.Restore -> {
                    var words by remember { mutableStateOf("") }
                    var error by remember { mutableStateOf<String?>(null) }
                    Text("Restore wallet", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = words,
                        onValueChange = {
                            words = it
                            error = null
                        },
                        label = { Text("Recovery phrase (12 or 24 words)") },
                        minLines = 3,
                        isError = error != null,
                        supportingText = { error?.let { Text(it) } },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = {
                            if (graph.isValidMnemonic(words)) {
                                graph.initialiseWallet(words, restore = true)
                                step = Step.ShopAndCurrency
                            } else {
                                error = "That is not a valid recovery phrase"
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Restore") }
                    TextButton(onClick = { step = Step.Welcome }) { Text("Back") }
                }
                Step.ShopAndCurrency -> {
                    var name by remember { mutableStateOf(settings.merchantName) }
                    SetupProgress(step = 1, total = 3)
                    Text("Quick setup", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(
                        "You can change any of these later in Settings.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    SectionCard("Business") {
                        OutlinedTextField(
                            value = name,
                            onValueChange = {
                                name = it
                                graph.settings.update { s -> s.copy(merchantName = it) }
                            },
                            label = { Text("Business name") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    SectionCard("Currencies on the till") {
                        Text(
                            "Choose one or more fiat currencies, or leave none selected for sats only.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        CurrencySelector(settings.fiatCurrencies) { next ->
                            graph.settings.update {
                                it.copy(
                                    fiatCurrencies = next,
                                    enterInFiat = if (next.isEmpty()) false else it.enterInFiat,
                                )
                            }
                        }
                        if (settings.fiatCurrencies.isNotEmpty()) {
                            SwitchRow(
                                label = "Enter amounts in ${settings.fiatCurrency} by default",
                                checked = settings.enterInFiat,
                                onChange = { v -> graph.settings.update { it.copy(enterInFiat = v) } },
                            )
                        }
                    }
                    Button(
                        onClick = {
                            if (name.isBlank()) graph.settings.update { it.copy(merchantName = "My Shop") }
                            step = Step.Payments
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Next") }
                }
                Step.Payments -> {
                    SetupProgress(step = 2, total = 3)
                    Text("Payments", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(
                        "Lightning and Ark are ready out of the box.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    SectionCard("Options") {
                        if (nfcHardware) {
                            SwitchRow(
                                label = "Enable NFC tap to pay",
                                checked = settings.nfcEnabled,
                                onChange = { v -> graph.settings.update { it.copy(nfcEnabled = v) } },
                                detail = "Let customers tap phones or Bolt Cards on the terminal",
                            )
                        }
                        SwitchRow(
                            label = "Accept Cashu ecash fallback",
                            checked = settings.cashuEnabled,
                            onChange = { v ->
                                graph.settings.update { it.copy(cashuEnabled = v) }
                                graph.refreshCashu()
                            },
                            detail = "Custodial until swept to Bark; also provides Lightning fallback if Ark is down",
                        )
                        SwitchRow(
                            label = "Accept on-chain Bitcoin",
                            checked = settings.acceptOnchain,
                            onChange = { v -> graph.settings.update { it.copy(acceptOnchain = v) } },
                            detail = "Include a Bitcoin address in the checkout QR",
                        )
                        if (printerAvailable) {
                            SwitchRow(
                                label = "Print receipts automatically",
                                checked = settings.autoPrint,
                                onChange = { v -> graph.settings.update { it.copy(autoPrint = v) } },
                            )
                        }
                    }
                    Button(onClick = { step = Step.Pin }, modifier = Modifier.fillMaxWidth()) { Text("Next") }
                    TextButton(onClick = { step = Step.ShopAndCurrency }) { Text("Back") }
                }
                Step.Pin -> {
                    var saving by remember { mutableStateOf(false) }
                    SetupProgress(step = 3, total = 3)
                    PinSetupContent(
                        title = "Set Manager PIN",
                        subtitle = "Locks Wallet withdrawals, Settings, and your recovery phrase while staff use the till.",
                        busy = saving,
                        onConfirmed = { pin ->
                            saving = true
                            scope.launch {
                                graph.pins.setPin(pin)
                                finishSetup()
                            }
                        },
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(enabled = !saving, onClick = { step = Step.Payments }) { Text("Back") }
                        TextButton(enabled = !saving, onClick = ::finishSetup) { Text("Skip for now") }
                    }
                }
            }
        }
    }
}

@Composable
private fun SetupComplete(modifier: Modifier, onOpenTill: () -> Unit) {
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.weight(1f))
        SuccessHeader("Setup complete!")
        Spacer(Modifier.weight(1f))
        Spacer(Modifier.height(24.dp))
        Button(onClick = onOpenTill, modifier = Modifier.fillMaxWidth()) {
            Text("Open till", modifier = Modifier.padding(vertical = 6.dp))
        }
    }
}

@Composable
private fun SetupProgress(step: Int, total: Int) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            "Step $step of $total",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LinearProgressIndicator(
            progress = { step.toFloat() / total.toFloat() },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
fun SeedWords(mnemonic: String) {
    val window = LocalActivity.current?.window
    DisposableEffect(window) {
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
    val words = mnemonic.split(" ")
    val half = (words.size + 1) / 2
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        listOf(words.take(half) to 0, words.drop(half) to half).forEach { (column, offset) ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                column.forEachIndexed { i, word ->
                    Text("${offset + i + 1}. $word", fontFamily = FontFamily.Monospace, modifier = Modifier.padding(2.dp))
                }
            }
        }
    }
}
