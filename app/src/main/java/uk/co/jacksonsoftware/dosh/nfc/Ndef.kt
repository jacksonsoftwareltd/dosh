package uk.co.jacksonsoftware.dosh.nfc

import java.io.ByteArrayOutputStream

/** Minimal NDEF message encoder/decoder (NFC Forum NDEF 1.0, Text and URI RTDs). */
object Ndef {
    sealed class Record {
        data class Text(val text: String, val language: String = "en") : Record()
        data class Uri(val uri: String) : Record()
        class Mime(val type: String, val payload: ByteArray) : Record()
        class Unknown(val tnf: Int, val type: ByteArray, val payload: ByteArray) : Record()
    }

    private const val TNF_WELL_KNOWN = 0x01
    private const val TNF_MIME = 0x02
    private const val TNF_ABSOLUTE_URI = 0x03
    private val TYPE_TEXT = byteArrayOf(0x54)
    private val TYPE_URI = byteArrayOf(0x55)

    // NFC Forum URI RTD abbreviation table; index is the identifier code.
    private val URI_PREFIXES = arrayOf(
        "", "http://www.", "https://www.", "http://", "https://", "tel:", "mailto:",
        "ftp://anonymous:anonymous@", "ftp://ftp.", "ftps://", "sftp://", "smb://", "nfs://",
        "ftp://", "dav://", "news:", "telnet://", "imap:", "rtsp://", "urn:", "pop:", "sip:",
        "sips:", "tftp:", "btspp://", "btl2cap://", "btgoep://", "tcpobex://", "irdaobex://",
        "file://", "urn:epc:id:", "urn:epc:tag:", "urn:epc:pat:", "urn:epc:raw:", "urn:epc:",
        "urn:nfc:",
    )

    fun encode(records: List<Record>): ByteArray {
        require(records.isNotEmpty()) { "Empty NDEF message" }
        val out = ByteArrayOutputStream()
        records.forEachIndexed { index, record ->
            val (tnf, type, payload) = when (record) {
                is Record.Text -> Triple(TNF_WELL_KNOWN, TYPE_TEXT, textPayload(record))
                is Record.Uri -> Triple(TNF_WELL_KNOWN, TYPE_URI, uriPayload(record.uri))
                is Record.Mime -> Triple(TNF_MIME, record.type.toByteArray(Charsets.US_ASCII), record.payload)
                is Record.Unknown -> Triple(record.tnf, record.type, record.payload)
            }
            val shortRecord = payload.size <= 255
            var header = tnf
            if (index == 0) header = header or 0x80
            if (index == records.lastIndex) header = header or 0x40
            if (shortRecord) header = header or 0x10
            out.write(header)
            out.write(type.size)
            if (shortRecord) {
                out.write(payload.size)
            } else {
                out.write(payload.size ushr 24)
                out.write((payload.size ushr 16) and 0xff)
                out.write((payload.size ushr 8) and 0xff)
                out.write(payload.size and 0xff)
            }
            out.write(type)
            out.write(payload)
        }
        return out.toByteArray()
    }

    fun parse(bytes: ByteArray): List<Record> {
        val records = mutableListOf<Record>()
        var i = 0
        fun next(): Int {
            require(i < bytes.size) { "Truncated NDEF record" }
            return bytes[i++].toInt() and 0xff
        }
        while (i < bytes.size) {
            val header = next()
            require(header and 0x20 == 0) { "Chunked NDEF records are not supported" }
            val tnf = header and 0x07
            val typeLength = next()
            val payloadLength = if (header and 0x10 != 0) {
                next()
            } else {
                (next() shl 24) or (next() shl 16) or (next() shl 8) or next()
            }
            val idLength = if (header and 0x08 != 0) next() else 0
            require(payloadLength >= 0 && i + typeLength + idLength + payloadLength <= bytes.size) {
                "Truncated NDEF record"
            }
            val type = bytes.copyOfRange(i, i + typeLength)
            i += typeLength + idLength
            val payload = bytes.copyOfRange(i, i + payloadLength)
            i += payloadLength
            records += decodeRecord(tnf, type, payload)
            if (header and 0x40 != 0) break
        }
        return records
    }

    /** All text carried by Text, URI and absolute-URI records, in order. */
    fun texts(records: List<Record>): List<String> = records.mapNotNull {
        when (it) {
            is Record.Text -> it.text
            is Record.Uri -> it.uri
            else -> null
        }
    }

    private fun decodeRecord(tnf: Int, type: ByteArray, payload: ByteArray): Record = when {
        tnf == TNF_WELL_KNOWN && type.contentEquals(TYPE_TEXT) && payload.isNotEmpty() -> {
            val status = payload[0].toInt()
            val languageLength = status and 0x3f
            val charset = if (status and 0x80 != 0) Charsets.UTF_16 else Charsets.UTF_8
            require(1 + languageLength <= payload.size) { "Invalid text record" }
            Record.Text(
                text = String(payload, 1 + languageLength, payload.size - 1 - languageLength, charset),
                language = String(payload, 1, languageLength, Charsets.US_ASCII),
            )
        }
        tnf == TNF_WELL_KNOWN && type.contentEquals(TYPE_URI) && payload.isNotEmpty() -> {
            val prefix = URI_PREFIXES.getOrElse(payload[0].toInt() and 0xff) { "" }
            Record.Uri(prefix + String(payload, 1, payload.size - 1, Charsets.UTF_8))
        }
        tnf == TNF_ABSOLUTE_URI -> Record.Uri(String(type, Charsets.UTF_8))
        tnf == TNF_MIME -> Record.Mime(String(type, Charsets.US_ASCII), payload)
        else -> Record.Unknown(tnf, type, payload)
    }

    private fun textPayload(record: Record.Text): ByteArray {
        val language = record.language.toByteArray(Charsets.US_ASCII)
        return byteArrayOf(language.size.toByte()) + language + record.text.toByteArray(Charsets.UTF_8)
    }

    private fun uriPayload(uri: String): ByteArray {
        val code = (1 until URI_PREFIXES.size)
            .filter { uri.startsWith(URI_PREFIXES[it]) }
            .maxByOrNull { URI_PREFIXES[it].length } ?: 0
        return byteArrayOf(code.toByte()) + uri.substring(URI_PREFIXES[code].length).toByteArray(Charsets.UTF_8)
    }
}
