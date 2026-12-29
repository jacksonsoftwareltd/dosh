package uk.co.jacksonsoftware.dosh.payment

import java.net.URLDecoder

/** Finds a Cashu token in text written back by a payer (raw token, `cashu:` URI or wallet link). */
object CashuTokens {
    private val PREFIXES = listOf("cashuA", "cashuB", "crawB")
    private val TERMINATORS = charArrayOf(' ', '\n', '\r', '\t', '"', '\'', '<', '>', '&', '#')

    fun extract(text: String): String? {
        val start = PREFIXES.map { text.indexOf(it) }.filter { it >= 0 }.minOrNull() ?: return null
        val end = text.indexOfAny(TERMINATORS, start).let { if (it < 0) text.length else it }
        val token = text.substring(start, end)
        return if (token.contains('%')) URLDecoder.decode(token, "UTF-8") else token
    }
}
