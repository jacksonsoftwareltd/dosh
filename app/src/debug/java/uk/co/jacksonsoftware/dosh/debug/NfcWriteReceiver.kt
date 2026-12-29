package uk.co.jacksonsoftware.dosh.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import uk.co.jacksonsoftware.dosh.nfc.Ndef
import uk.co.jacksonsoftware.dosh.nfc.NfcBridge

/**
 * Debug builds only: writes a payload to the emulated NFC tag the way a payer's phone does, so
 * ecash payments can be tested without NFC hardware:
 * `adb shell am broadcast -n <app id>/uk.co.jacksonsoftware.dosh.debug.NfcWriteReceiver --es payload cashuB...`
 * With `--es card <lnurl>` instead, it simulates the terminal reading a card such as a Bolt Card.
 */
class NfcWriteReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        intent.getStringExtra("card")?.let { card ->
            NfcBridge.onTagRead(listOf(Ndef.Record.Uri(card.trim())))
            Log.i(TAG, "Simulated a card tap")
            return
        }
        val payload = intent.getStringExtra("payload")
        if (payload.isNullOrBlank()) {
            Log.w(TAG, "No payload extra")
            return
        }
        val message = Ndef.encode(listOf(Ndef.Record.Text(payload.trim())))
        val steps = buildList {
            add(apdu(0xA4, 0x04, 0x00, NDEF_AID))
            add(apdu(0xA4, 0x00, 0x0C, NDEF_FILE_ID))
            add(apdu(0xD6, 0x00, 0x00, byteArrayOf(0, 0)))
            message.toList().chunked(MAX_WRITE).forEachIndexed { i, chunk ->
                val offset = 2 + i * MAX_WRITE
                add(apdu(0xD6, offset ushr 8, offset and 0xff, chunk.toByteArray()))
            }
            add(apdu(0xD6, 0x00, 0x00, byteArrayOf((message.size ushr 8).toByte(), message.size.toByte())))
        }
        val failed = steps.indexOfFirst { !NfcBridge.processApdu(it).isOk() }
        NfcBridge.onDeactivated()
        if (failed >= 0) {
            Log.w(TAG, "Tag rejected step $failed; is a charge open?")
        } else {
            Log.i(TAG, "Wrote ${message.size}-byte NDEF message (${payload.length} chars)")
        }
    }

    private fun apdu(ins: Int, p1: Int, p2: Int, data: ByteArray) =
        byteArrayOf(0x00, ins.toByte(), p1.toByte(), p2.toByte(), data.size.toByte()) + data

    private fun ByteArray.isOk() = size >= 2 && this[size - 2] == 0x90.toByte() && this[size - 1] == 0x00.toByte()

    private companion object {
        const val TAG = "NfcWriteReceiver"
        // The tag's advertised MLc (max command data size).
        const val MAX_WRITE = 0x34
        val NDEF_AID = byteArrayOf(0xD2.toByte(), 0x76, 0x00, 0x00, 0x85.toByte(), 0x01, 0x01)
        val NDEF_FILE_ID = byteArrayOf(0xE1.toByte(), 0x04)
    }
}
