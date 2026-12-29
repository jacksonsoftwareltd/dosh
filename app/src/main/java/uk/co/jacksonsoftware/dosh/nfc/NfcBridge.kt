package uk.co.jacksonsoftware.dosh.nfc

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** Connects the HCE service and the activity's tag reader to the active payment session. */
object NfcBridge {
    sealed interface Event {
        /** A payer selected our tag application (phone held to the terminal). */
        data object PayerConnected : Event
        data object PayerDisconnected : Event
        /** A payer wrote an NDEF message back to our tag (Cashu ecash write-back). */
        data class MessageWritten(val records: List<Ndef.Record>) : Event
        /** The terminal read a physical/emulated tag, e.g. a Bolt Card. */
        data class TagRead(val records: List<Ndef.Record>) : Event
    }

    private val _events = MutableSharedFlow<Event>(
        extraBufferCapacity = 32,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val events: SharedFlow<Event> = _events.asSharedFlow()

    private val tag = Type4Tag(object : Type4Tag.Listener {
        override fun onApplicationSelected() {
            _events.tryEmit(Event.PayerConnected)
        }

        override fun onNdefWritten(message: ByteArray) {
            val records = runCatching { Ndef.parse(message) }.getOrDefault(emptyList())
            _events.tryEmit(Event.MessageWritten(records))
        }
    })

    fun publish(records: List<Ndef.Record>?) = tag.setMessage(records?.let(Ndef::encode))

    fun processApdu(apdu: ByteArray): ByteArray = tag.process(apdu)

    fun onDeactivated() {
        tag.deactivate()
        _events.tryEmit(Event.PayerDisconnected)
    }

    fun onTagRead(records: List<Ndef.Record>) {
        _events.tryEmit(Event.TagRead(records))
    }
}
