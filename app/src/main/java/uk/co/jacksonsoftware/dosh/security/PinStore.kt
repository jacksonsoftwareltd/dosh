package uk.co.jacksonsoftware.dosh.security

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** PBKDF2-HMAC-SHA256 hashing and brute-force backoff rules for the merchant PIN. */
object PinHash {
    const val MIN_LENGTH = 4
    const val MAX_LENGTH = 6
    const val MAX_ATTEMPTS_BEFORE_LOCKOUT = 5
    const val MAX_LOCKOUT_MS = 300_000L

    private const val VERSION = "v1"
    private const val ITERATIONS = 120_000
    private const val SALT_BYTES = 16
    private const val KEY_BITS = 256

    private val random = SecureRandom()

    fun isValidFormat(pin: String): Boolean =
        pin.length in MIN_LENGTH..MAX_LENGTH && pin.all { it in '0'..'9' }

    fun hash(pin: String, salt: ByteArray = ByteArray(SALT_BYTES).also(random::nextBytes)): String {
        require(isValidFormat(pin)) { "PIN must be $MIN_LENGTH to $MAX_LENGTH digits" }
        val digest = derive(pin, salt, ITERATIONS)
        return "$VERSION:$ITERATIONS:${salt.toHex()}:${digest.toHex()}"
    }

    fun verify(pin: String, encoded: String): Boolean {
        if (!isValidFormat(pin)) return false
        val parts = encoded.split(':')
        if (parts.size != 4 || parts[0] != VERSION) return false
        val iterations = parts[1].toIntOrNull()?.takeIf { it > 0 } ?: return false
        val salt = parts[2].hexToBytes() ?: return false
        val expected = parts[3].hexToBytes() ?: return false
        val actual = derive(pin, salt, iterations)
        return MessageDigest.isEqual(actual, expected)
    }

    fun lockoutDelayMs(failedAttempts: Int): Long = when {
        failedAttempts < MAX_ATTEMPTS_BEFORE_LOCKOUT -> 0L
        failedAttempts < 8 -> 30_000L
        failedAttempts < 10 -> 120_000L
        else -> MAX_LOCKOUT_MS
    }

    private fun derive(pin: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun String.hexToBytes(): ByteArray? {
        if (length % 2 != 0 || isEmpty()) return null
        return runCatching {
            ByteArray(length / 2) { i -> substring(i * 2, i * 2 + 2).toInt(16).toByte() }
        }.getOrNull()
    }
}

/** Persists the hashed merchant PIN and rate-limits failed unlock attempts. */
class PinStore(context: Context) {
    sealed interface VerifyResult {
        data object Ok : VerifyResult
        data class Wrong(val attemptsLeftBeforeLockout: Int?, val lockoutMs: Long) : VerifyResult
        data class Locked(val remainingMs: Long) : VerifyResult
    }

    private val prefs = context.getSharedPreferences("merchant_pin", Context.MODE_PRIVATE)
    private val _isSet = MutableStateFlow(prefs.getString(KEY_HASH, null) != null)
    val isSet: StateFlow<Boolean> = _isSet.asStateFlow()

    val hasPin: Boolean get() = _isSet.value

    fun remainingLockoutMs(nowMs: Long = System.currentTimeMillis()): Long {
        val lockedUntil = prefs.getLong(KEY_LOCKED_UNTIL, 0L)
        if (lockedUntil <= nowMs) return 0L
        // Guard against wall-clock jumps backwards by clamping to the maximum delay.
        return minOf(lockedUntil - nowMs, PinHash.MAX_LOCKOUT_MS)
    }

    suspend fun setPin(pin: String) {
        val encoded = withContext(Dispatchers.Default) { PinHash.hash(pin) }
        prefs.edit()
            .putString(KEY_HASH, encoded)
            .remove(KEY_FAILED_ATTEMPTS)
            .remove(KEY_LOCKED_UNTIL)
            .apply()
        _isSet.value = true
    }

    fun clearPin() {
        prefs.edit()
            .remove(KEY_HASH)
            .remove(KEY_FAILED_ATTEMPTS)
            .remove(KEY_LOCKED_UNTIL)
            .apply()
        _isSet.value = false
    }

    suspend fun verify(pin: String, nowMs: Long = System.currentTimeMillis()): VerifyResult {
        val encoded = prefs.getString(KEY_HASH, null) ?: return VerifyResult.Ok
        val remaining = remainingLockoutMs(nowMs)
        if (remaining > 0L) return VerifyResult.Locked(remaining)

        val matched = withContext(Dispatchers.Default) { PinHash.verify(pin, encoded) }
        if (matched) {
            prefs.edit().remove(KEY_FAILED_ATTEMPTS).remove(KEY_LOCKED_UNTIL).apply()
            return VerifyResult.Ok
        }

        val attempts = prefs.getInt(KEY_FAILED_ATTEMPTS, 0) + 1
        val lockoutMs = PinHash.lockoutDelayMs(attempts)
        prefs.edit()
            .putInt(KEY_FAILED_ATTEMPTS, attempts)
            .putLong(KEY_LOCKED_UNTIL, if (lockoutMs > 0L) nowMs + lockoutMs else 0L)
            .apply()
        val left = (PinHash.MAX_ATTEMPTS_BEFORE_LOCKOUT - attempts).takeIf { it > 0 }
        return VerifyResult.Wrong(attemptsLeftBeforeLockout = left, lockoutMs = lockoutMs)
    }

    private companion object {
        const val KEY_HASH = "pinHash"
        const val KEY_FAILED_ATTEMPTS = "failedAttempts"
        const val KEY_LOCKED_UNTIL = "lockedUntil"
    }
}
