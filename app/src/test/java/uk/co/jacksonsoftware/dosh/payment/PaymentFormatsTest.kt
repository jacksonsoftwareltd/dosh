package uk.co.jacksonsoftware.dosh.payment

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Base64

class PaymentFormatsTest {
    @Test
    fun `unified uri bundles every rail with a decimal BTC amount`() {
        val uri = Bip321.build("bc1qaddr", 12_345, "lnbc1inv", "ark1addr", "creqb1req")
        assertEquals("bitcoin:bc1qaddr?amount=0.00012345&lightning=lnbc1inv&ark=ark1addr&creq=creqb1req", uri)
    }

    @Test
    fun `test network addresses move to the tb parameter`() {
        val uri = Bip321.build("tb1paddr", 1_000, "lntbs1inv", "tark1ark", mainnet = false)
        assertEquals("bitcoin:?amount=0.00001&lightning=lntbs1inv&ark=tark1ark&tb=tb1paddr", uri)
        assertEquals("bitcoin:tb1paddr?amount=0.00001", Bip321.legacyOnchain("tb1paddr", 1_000))
    }

    @Test
    fun `unified uri without on-chain address keeps an empty path`() {
        assertEquals("bitcoin:?amount=1&lightning=lnbc1", Bip321.build(null, 100_000_000, "lnbc1"))
        assertEquals("bitcoin:bc1q", Bip321.build("bc1q"))
    }

    @Test
    fun `scanned unified uri prefers ark, then lightning, then on-chain`() {
        val all = "bitcoin:bc1qaddr?amount=0.00012345&lightning=lnbc1inv&ark=ark1addr"
        assertEquals(ScannedDestination("ark1addr", 12_345), Bip321.parseScan(all))
        assertEquals(ScannedDestination("lnbc1inv", null), Bip321.parseScan(all.replace("&ark=ark1addr", "")))
        assertEquals(ScannedDestination("bc1qaddr", 12_345), Bip321.parseScan("BITCOIN:BC1QADDR?AMOUNT=0.00012345&label=Shop"))
        assertEquals(ScannedDestination("tb1paddr", 1_000), Bip321.parseScan("bitcoin:?amount=0.00001&tb=tb1paddr"))
        assertEquals(ScannedDestination("bc1qaddr", null), Bip321.parseScan("bitcoin:bc1qaddr?amount=0.000000001"))
    }

    @Test
    fun `scanned plain codes drop the lightning prefix and keep base58 case`() {
        val invoice = Bip321.parseScan("LIGHTNING:LNBC1INV")
        assertEquals(ScannedDestination("lnbc1inv", null), invoice)
        assertTrue(invoice.isInvoice)
        assertEquals("shop@example.com", Bip321.parseScan("lightning:shop@example.com").destination)
        assertEquals("1BoatSLRHtKNngkdXEeobR76b53LETtpyT", Bip321.parseScan(" 1BoatSLRHtKNngkdXEeobR76b53LETtpyT\n").destination)
        assertFalse(Bip321.parseScan("ark1addr").isInvoice)
    }

    @Test
    fun `nut18 request encodes the expected CBOR map`() {
        val encoded = Nut18.encode("ab", 100_000, listOf("https://m"), null)
        val expected = ByteArrayOutputStream().apply {
            write(0xA5)
            write(byteArrayOf(0x61, 0x69, 0x62, 0x61, 0x62)) // "i": "ab"
            write(byteArrayOf(0x61, 0x61, 0x1A, 0x00, 0x01, 0x86.toByte(), 0xA0.toByte())) // "a": 100000
            write(byteArrayOf(0x61, 0x75, 0x63, 0x73, 0x61, 0x74)) // "u": "sat"
            write(byteArrayOf(0x61, 0x73, 0xF5.toByte())) // "s": true
            write(byteArrayOf(0x61, 0x6D, 0x81.toByte(), 0x69)) // "m": ["https://m"]
            write("https://m".toByteArray())
        }.toByteArray()
        assertEquals("creqA" + Base64.getUrlEncoder().withoutPadding().encodeToString(expected), encoded)
    }

    @Test
    fun `cashu token is extracted from raw text and wallet links`() {
        assertEquals("cashuBo2Fte", CashuTokens.extract("cashuBo2Fte"))
        assertEquals("cashuBo2Fte", CashuTokens.extract("cashu:cashuBo2Fte"))
        assertEquals("cashuBo2Fte", CashuTokens.extract("https://wallet.cashu.me/#token=cashuBo2Fte"))
        assertEquals("cashuAeyJ0b2", CashuTokens.extract("https://x.y/?token=cashuAeyJ0b2&foo=1"))
        assertNull(CashuTokens.extract("bitcoin:?lightning=lnbc1"))
    }

    @Test
    fun `lnurlw scheme resolves to https and onion to http`() {
        assertEquals("https://card.example/ln?p=AB&c=CD", Lnurl.toServiceUrl("lnurlw://card.example/ln?p=AB&c=CD"))
        assertEquals("http://abc.onion/w", Lnurl.toServiceUrl("lnurlw://abc.onion/w"))
        assertNull(Lnurl.toServiceUrl("https://example.com"))
    }

    @Test
    fun `bech32 lnurl decodes to the service url`() {
        val lnurl = "LNURL1DP68GURN8GHJ7UM9WFMXJCM99E3K7MF0V9CXJ0M385EKVCENXC6R2C35XVUKXEFCV5MKVV34X5EKZD3EV56NYD3HXQURZEPEXEJXXEPNXSCRVWFNV9NXZCN9XQ6XYEFHVGCXXCMYXYMNSERXFQ5FNS"
        assertEquals(
            "https://service.com/api?q=3fc3645b439ce8e7f2553a69e5267081d96dcd340693afabe04be7b0ccd178df",
            Lnurl.toServiceUrl("lightning:$lnurl"),
        )
    }

    @Test
    fun `withdraw request parses and builds the callback`() {
        val json = org.json.JSONObject(
            """{"tag":"withdrawRequest","callback":"https://c.example/cb?id=1","k1":"k 1",
               "minWithdrawable":1000,"maxWithdrawable":500000,"defaultDescription":"Card"}""",
        )
        val request = Lnurl.parseWithdrawRequest(json)
        assertEquals(500_000, request.maxWithdrawableMsat)
        assertEquals("https://c.example/cb?id=1&k1=k+1&pr=lnbc1", Lnurl.callbackUrl(request, "lnbc1"))
    }

    @Test(expected = LnurlException::class)
    fun `withdraw error status is surfaced`() {
        Lnurl.parseWithdrawRequest(org.json.JSONObject("""{"status":"ERROR","reason":"Card disabled"}"""))
    }

    @Test
    fun `esplora funding sums outputs to the watched address`() {
        val json = """[
          {"txid":"t1","status":{"confirmed":false},
           "vin":[{"sequence":4294967293}],
           "vout":[{"scriptpubkey_address":"tb1qme","value":1500},{"scriptpubkey_address":"tb1qother","value":99},
                   {"scriptpubkey_address":"tb1qme","value":500}]},
          {"txid":"t2","status":{"confirmed":true},"vin":[{"sequence":4294967295}],
           "vout":[{"scriptpubkey_address":"tb1qother","value":7}]}
        ]"""
        val funding = EsploraClient.parseFunding(json, "tb1qme")
        assertEquals(listOf(EsploraClient.Funding("t1", 2000, confirmed = false, signalsRbf = true)), funding)
    }
}
