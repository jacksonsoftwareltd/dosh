package uk.co.jacksonsoftware.dosh.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PinStoreTest {
    @Test
    fun `validates 4 to 6 digit pins only`() {
        assertTrue(PinHash.isValidFormat("1234"))
        assertTrue(PinHash.isValidFormat("00000"))
        assertTrue(PinHash.isValidFormat("987654"))
        assertFalse(PinHash.isValidFormat(""))
        assertFalse(PinHash.isValidFormat("123"))
        assertFalse(PinHash.isValidFormat("1234567"))
        assertFalse(PinHash.isValidFormat("12a4"))
    }

    @Test
    fun `hashes with random salt and verifies matching pin`() {
        val hashA = PinHash.hash("2580")
        val hashB = PinHash.hash("2580")
        assertNotEquals(hashA, hashB)
        assertTrue(PinHash.verify("2580", hashA))
        assertTrue(PinHash.verify("2580", hashB))
        assertFalse(PinHash.verify("2581", hashA))
        assertFalse(PinHash.verify("25800", hashA))
        assertFalse(PinHash.verify("2580", "corrupted"))
    }

    @Test
    fun `applies progressive lockout after 5 failed attempts`() {
        assertEquals(0L, PinHash.lockoutDelayMs(1))
        assertEquals(0L, PinHash.lockoutDelayMs(4))
        assertEquals(30_000L, PinHash.lockoutDelayMs(5))
        assertEquals(30_000L, PinHash.lockoutDelayMs(7))
        assertEquals(120_000L, PinHash.lockoutDelayMs(8))
        assertEquals(300_000L, PinHash.lockoutDelayMs(10))
    }
}
