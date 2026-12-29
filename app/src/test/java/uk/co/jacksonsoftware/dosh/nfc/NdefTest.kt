package uk.co.jacksonsoftware.dosh.nfc

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NdefTest {
    @Test
    fun `text record round trips`() {
        val records = Ndef.parse(Ndef.encode(listOf(Ndef.Record.Text("creqA123"))))
        assertEquals(listOf(Ndef.Record.Text("creqA123", "en")), records)
    }

    @Test
    fun `text record matches the Numo layout`() {
        // D1 01 len 'T' 02 'e' 'n' text
        val bytes = Ndef.encode(listOf(Ndef.Record.Text("ab")))
        assertArrayEquals(byteArrayOf(0xD1.toByte(), 0x01, 0x05, 0x54, 0x02, 0x65, 0x6E, 0x61, 0x62), bytes)
    }

    @Test
    fun `uri record uses the abbreviation table`() {
        val bytes = Ndef.encode(listOf(Ndef.Record.Uri("https://example.com")))
        assertEquals(0x04, bytes[4].toInt())
        assertEquals(listOf(Ndef.Record.Uri("https://example.com")), Ndef.parse(bytes))
    }

    @Test
    fun `bitcoin uri is stored unabbreviated`() {
        val uri = "bitcoin:?lightning=lntbs1abc&ark=tark1xyz"
        val bytes = Ndef.encode(listOf(Ndef.Record.Uri(uri)))
        assertEquals(0x00, bytes[4].toInt())
        assertEquals(listOf(Ndef.Record.Uri(uri)), Ndef.parse(bytes))
    }

    @Test
    fun `multi record message sets begin and end flags`() {
        val payload = "bitcoin:?lightning=" + "q".repeat(400)
        val bytes = Ndef.encode(listOf(Ndef.Record.Uri(payload), Ndef.Record.Text(payload)))
        assertTrue(bytes[0].toInt() and 0x80 != 0)
        assertTrue(bytes[0].toInt() and 0x40 == 0)
        assertTrue(bytes[0].toInt() and 0x10 == 0) // long record
        val parsed = Ndef.parse(bytes)
        assertEquals(listOf(payload, payload), Ndef.texts(parsed))
    }

    @Test
    fun `mime records keep binary payloads`() {
        val payload = byteArrayOf(1, 2, 3)
        val parsed = Ndef.parse(Ndef.encode(listOf(Ndef.Record.Mime("application/octet-stream", payload)))).single()
        assertTrue(parsed is Ndef.Record.Mime)
        assertArrayEquals(payload, (parsed as Ndef.Record.Mime).payload)
    }
}
