package uk.co.jacksonsoftware.dosh.nfc

import android.nfc.cardemulation.HostApduService
import android.os.Bundle

/** Emulates the payment NDEF tag that customers' phones read (and Cashu wallets write back to). */
class NdefTagService : HostApduService() {
    override fun processCommandApdu(commandApdu: ByteArray, extras: Bundle?): ByteArray =
        NfcBridge.processApdu(commandApdu)

    override fun onDeactivated(reason: Int) = NfcBridge.onDeactivated()
}
