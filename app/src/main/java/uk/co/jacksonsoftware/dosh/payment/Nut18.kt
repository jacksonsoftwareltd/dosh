package uk.co.jacksonsoftware.dosh.payment

import okio.ByteString.Companion.toByteString
import java.io.ByteArrayOutputStream

/** Encodes Cashu NUT-18 payment requests (`creqA` + base64url CBOR) without transports (NFC write-back). */
object Nut18 {
    fun encode(id: String, amountSat: Long, mints: List<String>, description: String?): String {
        val fields = linkedMapOf<String, Any>(
            "i" to id,
            "a" to amountSat,
            "u" to "sat",
            "s" to true,
        )
        if (mints.isNotEmpty()) fields["m"] = mints
        if (!description.isNullOrBlank()) fields["d"] = description
        val out = ByteArrayOutputStream()
        Cbor.write(out, fields)
        return "creqA" + out.toByteArray().toByteString().base64Url().trimEnd('=')
    }
}

/** Just enough CBOR (RFC 8949) for NUT-18: unsigned ints, text, booleans, arrays and maps. */
internal object Cbor {
    fun write(out: ByteArrayOutputStream, value: Any) {
        when (value) {
            is String -> {
                val bytes = value.toByteArray(Charsets.UTF_8)
                header(out, 3, bytes.size.toLong())
                out.write(bytes)
            }
            is Int -> write(out, value.toLong())
            is Long -> {
                require(value >= 0) { "Negative integers are not needed for NUT-18" }
                header(out, 0, value)
            }
            is Boolean -> out.write(if (value) 0xF5 else 0xF4)
            is List<*> -> {
                header(out, 4, value.size.toLong())
                value.forEach { write(out, requireNotNull(it)) }
            }
            is Map<*, *> -> {
                header(out, 5, value.size.toLong())
                value.forEach { (k, v) ->
                    write(out, requireNotNull(k))
                    write(out, requireNotNull(v))
                }
            }
            else -> throw IllegalArgumentException("Unsupported CBOR value: ${value::class}")
        }
    }

    private fun header(out: ByteArrayOutputStream, major: Int, length: Long) {
        val type = major shl 5
        when {
            length < 24 -> out.write(type or length.toInt())
            length < 0x100 -> { out.write(type or 24); writeBigEndian(out, length, 1) }
            length < 0x10000 -> { out.write(type or 25); writeBigEndian(out, length, 2) }
            length < 0x100000000L -> { out.write(type or 26); writeBigEndian(out, length, 4) }
            else -> { out.write(type or 27); writeBigEndian(out, length, 8) }
        }
    }

    private fun writeBigEndian(out: ByteArrayOutputStream, value: Long, bytes: Int) {
        for (i in bytes - 1 downTo 0) out.write(((value ushr (8 * i)) and 0xff).toInt())
    }
}
