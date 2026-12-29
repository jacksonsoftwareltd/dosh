package uk.co.jacksonsoftware.dosh.core

import java.io.ByteArrayOutputStream

/** BIP-173/350 decoding without the 90-character limit (needed for LNURL). */
object Bech32 {
    private const val CHARSET = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"
    private const val BECH32M_CONST = 0x2bc830a3
    private val GENERATOR = intArrayOf(0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3)

    /** Returns the human-readable part and the payload converted to 8-bit bytes. */
    fun decode(input: String): Pair<String, ByteArray> {
        require(input == input.lowercase() || input == input.uppercase()) { "Mixed-case bech32" }
        val s = input.lowercase()
        val separator = s.lastIndexOf('1')
        require(separator >= 1 && separator + 7 <= s.length) { "Invalid bech32 separator" }
        val hrp = s.substring(0, separator)
        val data = IntArray(s.length - separator - 1) { i ->
            CHARSET.indexOf(s[separator + 1 + i]).also { require(it >= 0) { "Invalid bech32 character" } }
        }
        val check = polymod(expandHrp(hrp) + data)
        require(check == 1 || check == BECH32M_CONST) { "Invalid bech32 checksum" }
        return hrp to convertBits(data.copyOfRange(0, data.size - 6), 5, 8)
    }

    private fun polymod(values: IntArray): Int {
        var chk = 1
        for (v in values) {
            val top = chk ushr 25
            chk = ((chk and 0x1ffffff) shl 5) xor v
            for (i in 0 until 5) if ((top ushr i) and 1 == 1) chk = chk xor GENERATOR[i]
        }
        return chk
    }

    private fun expandHrp(hrp: String): IntArray {
        val out = IntArray(hrp.length * 2 + 1)
        hrp.forEachIndexed { i, c ->
            out[i] = c.code ushr 5
            out[i + hrp.length + 1] = c.code and 31
        }
        return out
    }

    private fun convertBits(data: IntArray, from: Int, to: Int): ByteArray {
        var acc = 0
        var bits = 0
        val maxValue = (1 shl to) - 1
        val maxAcc = (1 shl (from + to - 1)) - 1
        val out = ByteArrayOutputStream()
        for (value in data) {
            acc = ((acc shl from) or value) and maxAcc
            bits += from
            while (bits >= to) {
                bits -= to
                out.write((acc ushr bits) and maxValue)
            }
        }
        require(bits < from && ((acc shl (to - bits)) and maxValue) == 0) { "Invalid bech32 padding" }
        return out.toByteArray()
    }
}
