package uk.co.jacksonsoftware.dosh.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Stores the wallet mnemonic encrypted with a non-exportable Android Keystore AES key. */
class SeedStore(context: Context) {
    private val file = File(context.noBackupFilesDir, "seed.bin")

    fun exists(): Boolean = file.exists()

    fun save(mnemonic: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val ciphertext = cipher.doFinal(mnemonic.toByteArray(Charsets.UTF_8))
        val tmp = File(file.parentFile, "seed.bin.tmp")
        DataOutputStream(tmp.outputStream()).use {
            it.writeInt(cipher.iv.size)
            it.write(cipher.iv)
            it.write(ciphertext)
        }
        if (!tmp.renameTo(file)) throw IOException("Could not store the wallet seed")
    }

    fun load(): String? {
        if (!file.exists()) return null
        DataInputStream(file.inputStream()).use { input ->
            val iv = ByteArray(input.readInt()).also { input.readFully(it) }
            val ciphertext = input.readBytes()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        }
    }

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "dosh_seed"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
