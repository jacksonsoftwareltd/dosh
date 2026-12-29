package uk.co.jacksonsoftware.dosh.ui.components

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import uk.co.jacksonsoftware.dosh.security.PinHash
import uk.co.jacksonsoftware.dosh.security.PinStore
import uk.co.jacksonsoftware.dosh.ui.LocalGraph

private const val RELOCK_AFTER_BG_MS = 60_000L

/** Gates a protected screen behind the merchant PIN whenever one is configured. */
@Composable
fun PinGate(
    title: String,
    onCancel: () -> Unit,
    content: @Composable () -> Unit,
) {
    val graph = LocalGraph.current
    val pinSet by graph.pins.isSet.collectAsStateWithLifecycle()
    var unlocked by rememberSaveable { mutableStateOf(!pinSet) }
    var stoppedAt by remember { mutableLongStateOf(0L) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    DisposableEffect(lifecycle, pinSet) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> stoppedAt = SystemClock.elapsedRealtime()
                Lifecycle.Event.ON_START -> {
                    if (pinSet && unlocked && stoppedAt > 0L && SystemClock.elapsedRealtime() - stoppedAt > RELOCK_AFTER_BG_MS) {
                        unlocked = false
                    }
                    stoppedAt = 0L
                }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    if (pinSet && !unlocked) {
        PinUnlockScreen(
            title = title,
            subtitle = "Enter your Manager PIN to continue",
            pinStore = graph.pins,
            onUnlocked = { unlocked = true },
            onCancel = onCancel,
        )
    } else {
        content()
    }
}

@Composable
fun PinUnlockScreen(
    title: String,
    subtitle: String?,
    pinStore: PinStore,
    onUnlocked: () -> Unit,
    onCancel: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var entry by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var lockoutMs by remember { mutableLongStateOf(pinStore.remainingLockoutMs()) }
    var showForgot by remember { mutableStateOf(false) }

    BackHandler(onBack = onCancel)

    LaunchedEffect(lockoutMs) {
        if (lockoutMs <= 0L) return@LaunchedEffect
        delay(1_000)
        lockoutMs = pinStore.remainingLockoutMs()
        if (lockoutMs == 0L) error = null
    }

    fun submit() {
        if (busy || lockoutMs > 0L || !PinHash.isValidFormat(entry)) return
        val candidate = entry
        scope.launch {
            busy = true
            when (val result = pinStore.verify(candidate)) {
                PinStore.VerifyResult.Ok -> onUnlocked()
                is PinStore.VerifyResult.Wrong -> {
                    entry = ""
                    lockoutMs = result.lockoutMs
                    error = if (result.lockoutMs > 0L) {
                        "Too many attempts"
                    } else if (result.attemptsLeftBeforeLockout != null && result.attemptsLeftBeforeLockout <= 2) {
                        "Wrong PIN (${result.attemptsLeftBeforeLockout} left before cooldown)"
                    } else {
                        "Wrong PIN"
                    }
                }
                is PinStore.VerifyResult.Locked -> {
                    entry = ""
                    lockoutMs = result.remainingMs
                    error = "Too many attempts"
                }
            }
            busy = false
        }
    }

    val statusText = when {
        lockoutMs > 0L -> "Try again in ${(lockoutMs + 999L) / 1000L}s"
        error != null -> error
        else -> null
    }

    Scaffold { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(1f))
            Icon(
                Icons.Filled.Lock,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(44.dp),
            )
            Spacer(Modifier.height(12.dp))
            Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            if (subtitle != null) {
                Spacer(Modifier.height(4.dp))
                Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(24.dp))
            PinDots(length = entry.length, isError = statusText != null)
            Spacer(Modifier.height(12.dp))
            Text(
                statusText ?: "4 to 6 digits",
                color = if (statusText != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.weight(1f))
            PinKeypad(
                onDigit = { digit ->
                    if (!busy && lockoutMs == 0L && entry.length < PinHash.MAX_LENGTH) {
                        entry += digit.toString()
                        error = null
                    }
                },
                onBackspace = {
                    if (!busy && entry.isNotEmpty()) entry = entry.dropLast(1)
                },
                onSubmit = ::submit,
                submitEnabled = !busy && lockoutMs == 0L && PinHash.isValidFormat(entry),
                enabled = !busy && lockoutMs == 0L,
            )
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = onCancel) { Text("Cancel") }
                TextButton(onClick = { showForgot = true }) { Text("Forgot PIN?") }
            }
        }
    }

    if (showForgot) {
        AlertDialog(
            onDismissRequest = { showForgot = false },
            title = { Text("Forgot Manager PIN?") },
            text = {
                Text(
                    "For security, the PIN cannot be reset without wiping the app. " +
                        "Make sure you have your 12-word recovery phrase written down, then reinstall or clear app data and choose Restore.",
                )
            },
            confirmButton = { TextButton(onClick = { showForgot = false }) { Text("OK") } },
        )
    }
}

/** Two-step enter + confirm flow for creating a 4–6 digit merchant PIN. */
@Composable
fun PinSetupContent(
    title: String,
    subtitle: String,
    onConfirmed: (String) -> Unit,
    modifier: Modifier = Modifier,
    busy: Boolean = false,
) {
    var first by remember { mutableStateOf<String?>(null) }
    var entry by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    val confirming = first != null

    fun submit() {
        if (busy || !PinHash.isValidFormat(entry)) return
        val initial = first
        if (initial == null) {
            first = entry
            entry = ""
            error = null
        } else if (entry == initial) {
            onConfirmed(entry)
        } else {
            first = null
            entry = ""
            error = "PINs didn't match — enter a new PIN"
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            Icons.Filled.Lock,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(40.dp),
        )
        Spacer(Modifier.height(8.dp))
        Text(
            if (confirming) "Confirm Manager PIN" else title,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            if (confirming) "Enter the same PIN once more" else subtitle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        PinDots(length = entry.length, isError = error != null)
        Spacer(Modifier.height(10.dp))
        Text(
            error ?: "Enter 4 to 6 digits, then tap ✓",
            color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        PinKeypad(
            onDigit = { digit ->
                if (!busy && entry.length < PinHash.MAX_LENGTH) {
                    entry += digit.toString()
                    error = null
                }
            },
            onBackspace = {
                if (!busy && entry.isNotEmpty()) entry = entry.dropLast(1)
            },
            onSubmit = ::submit,
            submitEnabled = !busy && PinHash.isValidFormat(entry),
            enabled = !busy,
        )
    }
}

@Composable
fun PinDots(length: Int, isError: Boolean = false) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(PinHash.MAX_LENGTH) { index ->
            val filled = index < length
            val color = when {
                isError -> MaterialTheme.colorScheme.error
                filled -> MaterialTheme.colorScheme.primary
                else -> Color.Transparent
            }
            val border = when {
                isError -> MaterialTheme.colorScheme.error
                index < PinHash.MIN_LENGTH || filled -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
            }
            Surface(
                shape = CircleShape,
                color = color,
                border = BorderStroke(2.dp, border),
                modifier = Modifier.size(16.dp),
            ) {}
        }
    }
}

@Composable
fun PinKeypad(
    onDigit: (Int) -> Unit,
    onBackspace: () -> Unit,
    onSubmit: () -> Unit,
    submitEnabled: Boolean,
    enabled: Boolean = true,
) {
    val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("⌫", "0", "✓"))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { key ->
                    val isSubmit = key == "✓"
                    val keyEnabled = if (isSubmit) submitEnabled else enabled
                    val container = when {
                        isSubmit && submitEnabled -> MaterialTheme.colorScheme.primary
                        isSubmit -> MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f)
                        else -> MaterialTheme.colorScheme.surfaceContainerHigh
                    }
                    val contentColor = when {
                        isSubmit && submitEnabled -> MaterialTheme.colorScheme.onPrimary
                        !keyEnabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.35f)
                        else -> MaterialTheme.colorScheme.onSurface
                    }
                    Surface(
                        color = container,
                        contentColor = contentColor,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(58.dp)
                            .clickable(enabled = keyEnabled) {
                                when (key) {
                                    "⌫" -> onBackspace()
                                    "✓" -> onSubmit()
                                    else -> onDigit(key.toInt())
                                }
                            },
                    ) {
                        Box(Modifier.fillMaxHeight(), contentAlignment = Alignment.Center) {
                            when (key) {
                                "⌫" -> Icon(Icons.AutoMirrored.Filled.Backspace, contentDescription = "Delete")
                                "✓" -> Icon(Icons.Filled.Check, contentDescription = "Confirm PIN")
                                else -> Text(key, fontSize = 26.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }
        }
    }
}
