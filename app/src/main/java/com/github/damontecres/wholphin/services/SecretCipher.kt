package com.github.damontecres.wholphin.services

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import timber.log.Timber
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Encrypts small secrets (such as the Seerr password) with a key held in the Android Keystore, so
 * they are never written to the local database in clear text. The key can't be exported from the
 * device, so the stored values are useless if the database is copied elsewhere.
 *
 * Values stored before this existed are plain text: [decrypt] returns them unchanged and
 * [isEncrypted] lets callers re-save them encrypted.
 */
@Singleton
class SecretCipher
    @Inject
    constructor() {
        fun isEncrypted(value: String?): Boolean = value?.startsWith(PREFIX) == true

        fun encrypt(plain: String): String {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val encrypted = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            val iv = cipher.iv
            val payload = ByteArray(1 + iv.size + encrypted.size)
            payload[0] = iv.size.toByte()
            iv.copyInto(payload, 1)
            encrypted.copyInto(payload, 1 + iv.size)
            return PREFIX + Base64.encodeToString(payload, Base64.NO_WRAP)
        }

        /**
         * @return the clear text, the value itself if it was never encrypted, or null if it can't be
         * decrypted anymore (for example the key was removed when app data was partially restored)
         */
        fun decrypt(value: String?): String? {
            if (value == null || !isEncrypted(value)) return value
            return try {
                val payload = Base64.decode(value.removePrefix(PREFIX), Base64.NO_WRAP)
                val ivSize = payload[0].toInt()
                val iv = payload.copyOfRange(1, 1 + ivSize)
                val encrypted = payload.copyOfRange(1 + ivSize, payload.size)
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(TAG_BITS, iv))
                String(cipher.doFinal(encrypted), Charsets.UTF_8)
            } catch (ex: Exception) {
                Timber.w(ex, "Could not decrypt stored secret")
                null
            }
        }

        private fun getOrCreateKey(): SecretKey {
            val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
            (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
            generator.init(
                KeyGenParameterSpec
                    .Builder(
                        KEY_ALIAS,
                        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                    ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            return generator.generateKey()
        }

        companion object {
            private const val KEYSTORE = "AndroidKeyStore"
            private const val KEY_ALIAS = "wholphin_secrets"
            private const val TRANSFORMATION = "AES/GCM/NoPadding"
            private const val TAG_BITS = 128
            private const val PREFIX = "ks1:"
        }
    }
