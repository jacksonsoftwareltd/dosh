package uk.co.jacksonsoftware.dosh.nfc

/**
 * NFC Forum Type 4 Tag emulation (T4T v2.0) serving one NDEF file that payers can read and,
 * for ecash write-back, overwrite. CC values follow Numo's tested implementation (MIT).
 */
class Type4Tag(private val listener: Listener) {

    interface Listener {
        fun onApplicationSelected()
        fun onNdefWritten(message: ByteArray)
    }

    private enum class SelectedFile { NONE, CC, NDEF }

    private var applicationSelected = false
    private var selected = SelectedFile.NONE
    private var published: ByteArray? = null
    private val file = ByteArray(MAX_FILE_SIZE)
    private var fileLength = 0
    private var pendingLength = -1

    /** Publishes [message] (a raw NDEF message) or hides the NDEF file when null. */
    @Synchronized
    fun setMessage(message: ByteArray?) {
        published = message?.let {
            require(it.size + 2 <= MAX_FILE_SIZE) { "NDEF message too large" }
            byteArrayOf((it.size ushr 8).toByte(), it.size.toByte()) + it
        }
        resetFile()
    }

    @Synchronized
    fun deactivate() {
        applicationSelected = false
        selected = SelectedFile.NONE
        pendingLength = -1
    }

    @Synchronized
    fun process(apdu: ByteArray): ByteArray {
        if (apdu.size < 4) return SW_WRONG_LENGTH
        val p1 = apdu[2].toInt() and 0xff
        val p2 = apdu[3].toInt() and 0xff
        return when (apdu[1].toInt() and 0xff) {
            0xA4 -> select(p1, apdu)
            0xB0 -> readBinary(p1, p2, apdu)
            0xD6 -> updateBinary(p1, p2, apdu)
            else -> SW_INS_NOT_SUPPORTED
        }
    }

    private fun select(p1: Int, apdu: ByteArray): ByteArray {
        if (apdu.size < 5) return SW_WRONG_LENGTH
        val lc = apdu[4].toInt() and 0xff
        if (apdu.size < 5 + lc) return SW_WRONG_LENGTH
        val data = apdu.copyOfRange(5, 5 + lc)
        return when (p1) {
            0x04 -> if (data.contentEquals(NDEF_AID)) {
                applicationSelected = true
                selected = SelectedFile.NONE
                listener.onApplicationSelected()
                SW_OK
            } else {
                SW_NOT_FOUND
            }
            0x00 -> when {
                !applicationSelected -> SW_NOT_FOUND
                data.contentEquals(CC_FILE_ID) -> { selected = SelectedFile.CC; SW_OK }
                data.contentEquals(NDEF_FILE_ID) && published != null -> { selected = SelectedFile.NDEF; SW_OK }
                else -> SW_NOT_FOUND
            }
            else -> SW_NOT_FOUND
        }
    }

    private fun readBinary(p1: Int, p2: Int, apdu: ByteArray): ByteArray {
        val (source, size) = when (selected) {
            SelectedFile.CC -> CC_FILE to CC_FILE.size
            SelectedFile.NDEF -> file to fileLength
            SelectedFile.NONE -> return SW_NOT_ALLOWED
        }
        val offset = (p1 shl 8) or p2
        if (offset > size) return SW_WRONG_P1P2
        val requested = if (apdu.size >= 5) (apdu[4].toInt() and 0xff).let { if (it == 0) 256 else it } else 256
        val count = minOf(requested, size - offset)
        return source.copyOfRange(offset, offset + count) + SW_OK
    }

    private fun updateBinary(p1: Int, p2: Int, apdu: ByteArray): ByteArray {
        if (selected != SelectedFile.NDEF || published == null) return SW_NOT_ALLOWED
        if (apdu.size < 5) return SW_WRONG_LENGTH
        val offset = (p1 shl 8) or p2
        val lc = apdu[4].toInt() and 0xff
        if (apdu.size < 5 + lc) return SW_WRONG_LENGTH
        if (offset + lc > MAX_FILE_SIZE) return SW_WRONG_P1P2
        apdu.copyInto(file, offset, 5, 5 + lc)
        fileLength = maxOf(fileLength, offset + lc)

        // Writers set NLEN=0, write the message from offset 2, then commit NLEN (T4T 2.0 §5.4.6).
        // Also accept a single write of NLEN+message, or NLEN written before the data.
        if (offset == 0 && lc >= 2) {
            val length = ((file[0].toInt() and 0xff) shl 8) or (file[1].toInt() and 0xff)
            when {
                length == 0 -> pendingLength = -1
                lc == 2 || lc >= length + 2 -> complete(length)
                else -> pendingLength = length
            }
        } else if (pendingLength > 0 && offset + lc >= pendingLength + 2) {
            complete(pendingLength)
        }
        return SW_OK
    }

    private fun complete(length: Int) {
        val message = if (length + 2 <= MAX_FILE_SIZE) file.copyOfRange(2, 2 + length) else null
        resetFile()
        if (message != null) listener.onNdefWritten(message)
    }

    private fun resetFile() {
        file.fill(0)
        val content = published
        fileLength = content?.size ?: 0
        content?.copyInto(file)
        pendingLength = -1
    }

    companion object {
        const val MAX_FILE_SIZE = 0x70FF

        val NDEF_AID = byteArrayOf(0xD2.toByte(), 0x76, 0x00, 0x00, 0x85.toByte(), 0x01, 0x01)
        val CC_FILE_ID = byteArrayOf(0xE1.toByte(), 0x03)
        val NDEF_FILE_ID = byteArrayOf(0xE1.toByte(), 0x04)

        val CC_FILE = byteArrayOf(
            0x00, 0x0F, // CCLEN
            0x20, // mapping version 2.0
            0x00, 0x3B, // MLe: max R-APDU data size
            0x00, 0x34, // MLc: max C-APDU data size
            0x04, 0x06, // NDEF File Control TLV
            0xE1.toByte(), 0x04, // NDEF file id
            0x70, 0xFF.toByte(), // max NDEF file size
            0x00, // read access: granted
            0x00, // write access: granted
        )

        val SW_OK = byteArrayOf(0x90.toByte(), 0x00)
        val SW_NOT_FOUND = byteArrayOf(0x6A, 0x82.toByte())
        val SW_NOT_ALLOWED = byteArrayOf(0x69, 0x86.toByte())
        val SW_WRONG_LENGTH = byteArrayOf(0x67, 0x00)
        val SW_WRONG_P1P2 = byteArrayOf(0x6B, 0x00)
        val SW_INS_NOT_SUPPORTED = byteArrayOf(0x6D, 0x00)
    }
}
