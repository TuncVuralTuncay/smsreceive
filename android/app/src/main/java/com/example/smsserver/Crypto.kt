package com.example.smsserver

import android.util.Base64
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-256-GCM. Anahtar, ortak paroladan PBKDF2-HMAC-SHA256 ile turetilir.
 * Cikti: base64( nonce[12] || sifreli_veri || etiket[16] )  -- iOS tarafi ile ayni format.
 */
object Crypto {
    private const val SALT = "smsreceive-v1"
    private const val ITERATIONS = 100_000

    fun deriveKey(passphrase: String): SecretKeySpec {
        val spec = PBEKeySpec(passphrase.toCharArray(), SALT.toByteArray(Charsets.UTF_8), ITERATIONS, 256)
        val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return SecretKeySpec(raw, "AES")
    }

    fun encrypt(key: SecretKeySpec, plain: ByteArray): String {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        return Base64.encodeToString(iv + cipher.doFinal(plain), Base64.NO_WRAP)
    }
}
