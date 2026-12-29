package uk.co.jacksonsoftware.dosh

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.media.AudioManager
import android.nfc.NdefMessage
import android.nfc.NfcAdapter
import android.nfc.Tag
import android.nfc.cardemulation.CardEmulation
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import uk.co.jacksonsoftware.dosh.nfc.Ndef
import uk.co.jacksonsoftware.dosh.nfc.NdefTagService
import uk.co.jacksonsoftware.dosh.nfc.NfcBridge
import uk.co.jacksonsoftware.dosh.ui.DoshRoot
import android.nfc.tech.Ndef as NdefTech

class MainActivity : ComponentActivity() {
    private var nfcAdapter: NfcAdapter? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Volume keys adjust the payment sound rather than the ringer.
        volumeControlStream = AudioManager.STREAM_MUSIC
        nfcAdapter = NfcAdapter.getDefaultAdapter(this)
        setContent { DoshRoot(appGraph) }
        handleTagIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch { appGraph.bark.wakeDaemon() }
        val adapter = nfcAdapter ?: return
        if (!appGraph.settings.current.nfcEnabled) {
            runCatching { adapter.disableForegroundDispatch(this) }
            runCatching { CardEmulation.getInstance(adapter).unsetPreferredService(this) }
            return
        }
        // Read cards (e.g. Bolt Card) while HCE keeps serving phones: foreground dispatch
        // leaves card emulation enabled, unlike reader mode.
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val pending = PendingIntent.getActivity(
            this, 0, Intent(this, javaClass).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), flags,
        )
        runCatching { adapter.enableForegroundDispatch(this, pending, null, null) }
            .onFailure { Log.w(TAG, "Foreground dispatch unavailable: ${it.message}") }
        // Win the NDEF AID over other installed tag emulators (e.g. Numo) while we are in front.
        runCatching {
            CardEmulation.getInstance(adapter)
                .setPreferredService(this, ComponentName(this, NdefTagService::class.java))
        }.onFailure { Log.w(TAG, "HCE preferred service unavailable: ${it.message}") }
    }

    override fun onPause() {
        super.onPause()
        val adapter = nfcAdapter ?: return
        runCatching { adapter.disableForegroundDispatch(this) }
        runCatching { CardEmulation.getInstance(adapter).unsetPreferredService(this) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleTagIntent(intent)
    }

    private fun handleTagIntent(intent: Intent?) {
        if (!appGraph.settings.current.nfcEnabled) return
        val action = intent?.action ?: return
        if (action != NfcAdapter.ACTION_NDEF_DISCOVERED &&
            action != NfcAdapter.ACTION_TECH_DISCOVERED &&
            action != NfcAdapter.ACTION_TAG_DISCOVERED
        ) return

        val messages = IntentCompat.getParcelableArrayExtra(intent, NfcAdapter.EXTRA_NDEF_MESSAGES, NdefMessage::class.java)
            ?.filterIsInstance<NdefMessage>().orEmpty()
        if (messages.isNotEmpty()) {
            NfcBridge.onTagRead(messages.flatMap { parse(it) })
            return
        }
        val tag = IntentCompat.getParcelableExtra(intent, NfcAdapter.EXTRA_TAG, Tag::class.java) ?: return
        lifecycleScope.launch(Dispatchers.IO) {
            val ndef = NdefTech.get(tag) ?: return@launch
            runCatching {
                ndef.connect()
                ndef.use { it.ndefMessage }
            }.onSuccess { message ->
                if (message != null) NfcBridge.onTagRead(parse(message))
            }.onFailure { Log.d(TAG, "Tag read failed: ${it.message}") }
        }
    }

    private fun parse(message: NdefMessage): List<Ndef.Record> =
        runCatching { Ndef.parse(message.toByteArray()) }.getOrDefault(emptyList())

    private companion object {
        const val TAG = "MainActivity"
    }
}
