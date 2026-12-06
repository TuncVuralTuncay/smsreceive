package com.example.smsserver

import android.util.Base64
import java.math.BigInteger
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECFieldFp
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.security.spec.PKCS8EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Kripto ilkelleri. iOS (CryptoKit) ile bayt-bayt uyumludur:
 *  - P-256 ECDH (ham x koordinati, 32 bayt)
 *  - HKDF-SHA256 (tuz = 32 sifir bayt, CryptoKit'te bos tuz ile ayni HMAC anahtari)
 *  - AES-256-GCM, cikti = nonce(12) || sifreli || etiket(16)
 *  - ECDSA-SHA256, imza DER formatinda
 *  - Acik nokta formati: x963 = 0x04 || X(32) || Y(32)  (65 bayt)
 */
object Crypto {
    private const val CURVE = "secp256r1"
    private val rnd = SecureRandom()

    fun random(n: Int): ByteArray = ByteArray(n).also { rnd.nextBytes(it) }

    fun b64(d: ByteArray): String = Base64.encodeToString(d, Base64.NO_WRAP)
    fun unb64(s: String): ByteArray = Base64.decode(s, Base64.NO_WRAP)

    fun newKeyPair(): KeyPair = KeyPairGenerator.getInstance("EC")
        .apply { initialize(ECGenParameterSpec(CURVE)) }
        .generateKeyPair()

    fun privateFromPkcs8(bytes: ByteArray): PrivateKey =
        KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(bytes))

    fun x963(pub: PublicKey): ByteArray {
        val w = (pub as ECPublicKey).w
        return byteArrayOf(4) + w.affineX.fixed32() + w.affineY.fixed32()
    }

    /** Gelen acik noktayi dogrular (egri uzerinde mi) ve PublicKey'e cevirir. */
    fun parsePublic(x963: ByteArray): PublicKey {
        require(x963.size == 65 && x963[0] == 4.toByte()) { "bad point format" }
        val x = BigInteger(1, x963.copyOfRange(1, 33))
        val y = BigInteger(1, x963.copyOfRange(33, 65))
        val params = AlgorithmParameters.getInstance("EC")
            .apply { init(ECGenParameterSpec(CURVE)) }
            .getParameterSpec(ECParameterSpec::class.java)
        val p = (params.curve.field as ECFieldFp).p
        require(x < p && y < p) { "coordinate out of range" }
        // y^2 = x^3 + a*x + b (mod p): gecersiz nokta saldirilarina karsi
        val lhs = y.multiply(y).mod(p)
        val rhs = x.pow(3).add(params.curve.a.multiply(x)).add(params.curve.b).mod(p)
        require(lhs == rhs) { "point not on curve" }
        return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(ECPoint(x, y), params))
    }

    fun ecdh(priv: PrivateKey, pub: PublicKey): ByteArray =
        KeyAgreement.getInstance("ECDH").run {
            init(priv)
            doPhase(pub, true)
            generateSecret()
        }

    /** HKDF-SHA256 (RFC 5869), tek blok (32 bayt cikti). */
    fun hkdf(ikm: ByteArray, info: String): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(ByteArray(32), "HmacSHA256"))
        val prk = mac.doFinal(ikm)
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        mac.update(info.toByteArray(Charsets.UTF_8))
        mac.update(byteArrayOf(1))
        return mac.doFinal()
    }

    fun seal(key: ByteArray, plain: ByteArray, aad: String): ByteArray {
        val iv = random(12)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        c.updateAAD(aad.toByteArray(Charsets.UTF_8))
        return iv + c.doFinal(plain)
    }

    fun open(key: ByteArray, blob: ByteArray, aad: String): ByteArray {
        require(blob.size >= 28) { "ciphertext too short" }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, blob.copyOfRange(0, 12)))
        c.updateAAD(aad.toByteArray(Charsets.UTF_8))
        return c.doFinal(blob.copyOfRange(12, blob.size))
    }

    fun ecSign(priv: PrivateKey, data: ByteArray): ByteArray =
        Signature.getInstance("SHA256withECDSA").run {
            initSign(priv)
            update(data)
            sign()
        }

    fun ecVerify(pub: PublicKey, data: ByteArray, sig: ByteArray): Boolean = try {
        Signature.getInstance("SHA256withECDSA").run {
            initVerify(pub)
            update(data)
            verify(sig)
        }
    } catch (e: Exception) {
        false
    }

    fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key, "HmacSHA256"))
            doFinal(data)
        }

    /** Kimlik parmak izi: SHA-256(dhPub || sigPub) ilk 8 bayt, hex. QR ile eslesir. */
    fun fingerprint(dhPub: ByteArray, sigPub: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(dhPub + sigPub)
            .take(8).joinToString("") { "%02x".format(it) }

    private fun BigInteger.fixed32(): ByteArray {
        val b = toByteArray()
        val out = ByteArray(32)
        val src = if (b.size > 32) b.copyOfRange(b.size - 32, b.size) else b
        System.arraycopy(src, 0, out, 32 - src.size, src.size)
        return out
    }
}
