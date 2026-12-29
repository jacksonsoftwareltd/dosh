package uk.co.jacksonsoftware.dosh.nfc

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class Type4TagTest {
    private val written = mutableListOf<ByteArray>()
    private var selections = 0
    private lateinit var tag: Type4Tag

    private val ok = byteArrayOf(0x90.toByte(), 0x00)
    private val selectAid = hex("00A4040007D276000085010100")
    private val selectCc = hex("00A4000C02E103")
    private val selectNdef = hex("00A4000C02E104")

    @Before
    fun setUp() {
        tag = Type4Tag(object : Type4Tag.Listener {
            override fun onApplicationSelected() {
                selections++
            }

            override fun onNdefWritten(message: ByteArray) {
                written += message
            }
        })
    }

    @Test
    fun `reader can select the application and read the capability container`() {
        assertArrayEquals(ok, tag.process(selectAid))
        assertEquals(1, selections)
        assertArrayEquals(ok, tag.process(selectCc))
        val cc = tag.process(hex("00B000000F"))
        assertArrayEquals(Type4Tag.CC_FILE + ok, cc)
    }

    @Test
    fun `ndef file is hidden until a payment request is published`() {
        tag.process(selectAid)
        assertArrayEquals(Type4Tag.SW_NOT_FOUND, tag.process(selectNdef))
        tag.setMessage(Ndef.encode(listOf(Ndef.Record.Text("hi"))))
        assertArrayEquals(ok, tag.process(selectNdef))
    }

    @Test
    fun `files cannot be selected before the application`() {
        assertArrayEquals(Type4Tag.SW_NOT_FOUND, tag.process(selectCc))
    }

    @Test
    fun `reader reads back the published message in chunks`() {
        val message = Ndef.encode(listOf(Ndef.Record.Uri("bitcoin:?lightning=lntbs1" + "x".repeat(300))))
        tag.setMessage(message)
        tag.process(selectAid)
        tag.process(selectNdef)

        val nlen = tag.process(hex("00B0000002"))
        val length = ((nlen[0].toInt() and 0xff) shl 8) or (nlen[1].toInt() and 0xff)
        assertEquals(message.size, length)

        val read = java.io.ByteArrayOutputStream()
        var offset = 2
        while (offset < length + 2) {
            val count = minOf(0x3B, length + 2 - offset)
            val response = tag.process(byteArrayOf(0x00, 0xB0.toByte(), (offset ushr 8).toByte(), offset.toByte(), count.toByte()))
            assertArrayEquals(ok, response.copyOfRange(response.size - 2, response.size))
            read.write(response, 0, response.size - 2)
            offset += count
        }
        assertArrayEquals(message, read.toByteArray())
    }

    @Test
    fun `standard NFC Forum write procedure delivers the written message once`() {
        tag.setMessage(Ndef.encode(listOf(Ndef.Record.Text("request"))))
        tag.process(selectAid)
        tag.process(selectNdef)
        val reply = Ndef.encode(listOf(Ndef.Record.Text("cashuB" + "a".repeat(120))))

        assertArrayEquals(ok, tag.process(update(0, byteArrayOf(0, 0))))
        var offset = 0
        while (offset < reply.size) {
            val chunk = reply.copyOfRange(offset, minOf(reply.size, offset + 0x34))
            assertArrayEquals(ok, tag.process(update(2 + offset, chunk)))
            offset += chunk.size
        }
        assertTrue(written.isEmpty())
        tag.process(update(0, byteArrayOf((reply.size ushr 8).toByte(), reply.size.toByte())))

        assertEquals(1, written.size)
        assertArrayEquals(reply, written.single())
    }

    @Test
    fun `single write of length and message is accepted`() {
        tag.setMessage(Ndef.encode(listOf(Ndef.Record.Text("request"))))
        tag.process(selectAid)
        tag.process(selectNdef)
        val reply = Ndef.encode(listOf(Ndef.Record.Text("cashuBxyz")))
        tag.process(update(0, byteArrayOf(0, reply.size.toByte()) + reply))
        assertArrayEquals(reply, written.single())
    }

    @Test
    fun `published message is restored after a write`() {
        val request = Ndef.encode(listOf(Ndef.Record.Text("request")))
        tag.setMessage(request)
        tag.process(selectAid)
        tag.process(selectNdef)
        val reply = Ndef.encode(listOf(Ndef.Record.Text("cashuBxyz")))
        tag.process(update(0, byteArrayOf(0, reply.size.toByte()) + reply))

        val response = tag.process(byteArrayOf(0x00, 0xB0.toByte(), 0x00, 0x02, request.size.toByte()))
        assertArrayEquals(request + ok, response)
    }

    @Test
    fun `writes are refused when no payment request is published`() {
        tag.process(selectAid)
        assertArrayEquals(Type4Tag.SW_NOT_ALLOWED, tag.process(update(0, byteArrayOf(0, 0))))
        assertNull(written.firstOrNull())
    }

    private fun update(offset: Int, data: ByteArray) =
        byteArrayOf(0x00, 0xD6.toByte(), (offset ushr 8).toByte(), offset.toByte(), data.size.toByte()) + data

    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
