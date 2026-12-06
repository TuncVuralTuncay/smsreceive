package com.example.smsserver

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.PrivateKey
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Bu telefonun kimlik anahtarlari (uzun omurlu). */
class Identity(
    val dhPriv: PrivateKey,
    val dhPub: ByteArray,
    val sigPriv: PrivateKey,
    val sigPub: ByteArray,
)

/** Eslesmis iPhone'un acik anahtarlari. */
class PairedPhone(val dhPub: ByteArray, val sigPub: ByteArray)

/**
 * Anahtar saklama. Ozel anahtarlar Android Keystore'daki AES anahtariyla sarilip
 * uygulamaya ozel SharedPreferences'ta tutulur (duz metin olarak yazilmaz).
 */
object SecureKeys {
    private const val PREFS = "smsrx"
    private const val WRAP_ALIAS = "smsrx-wrap"
    private const val TOKEN_TTL_MS = 5 * 60 * 1000L

    @Volatile
    private var cached: Identity? = null

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun wrapKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(WRAP_ALIAS, null) as? SecretKey)?.let { return it }
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        kg.init(
            KeyGenParameterSpec.Builder(
                WRAP_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return kg.generateKey()
    }

    private fun wrap(plain: ByteArray): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, wrapKey())
        return Crypto.b64(c.iv + c.doFinal(plain))
    }

    private fun unwrap(s: String): ByteArray {
        val blob = Crypto.unb64(s)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, wrapKey(), GCMParameterSpec(128, blob.copyOfRange(0, 12)))
        return c.doFinal(blob.copyOfRange(12, blob.size))
    }

    /** Kimlik yoksa olusturur. */
    @Synchronized
    fun identity(ctx: Context): Identity {
        cached?.let { return it }
        val p = prefs(ctx)
        if (!p.contains("dh_priv")) {
            val dh = Crypto.newKeyPair()
            val sig = Crypto.newKeyPair()
            p.edit()
                .putString("dh_priv", wrap(dh.private.encoded))
                .putString("dh_pub", Crypto.b64(Crypto.x963(dh.public)))
                .putString("sig_priv", wrap(sig.private.encoded))
                .putString("sig_pub", Crypto.b64(Crypto.x963(sig.public)))
                .apply()
        }
        val id = Identity(
            dhPriv = Crypto.privateFromPkcs8(unwrap(p.getString("dh_priv", null)!!)),
            dhPub = Crypto.unb64(p.getString("dh_pub", null)!!),
            sigPriv = Crypto.privateFromPkcs8(unwrap(p.getString("sig_priv", null)!!)),
            sigPub = Crypto.unb64(p.getString("sig_pub", null)!!),
        )
        cached = id
        return id
    }

    @Synchronized
    fun paired(ctx: Context): PairedPhone? {
        val p = prefs(ctx)
        val dh = p.getString("paired_dh", null) ?: return null
        val sig = p.getString("paired_sig", null) ?: return null
        return PairedPhone(Crypto.unb64(dh), Crypto.unb64(sig))
    }

    @Synchronized
    fun setPaired(ctx: Context, dhPub: ByteArray, sigPub: ByteArray) {
        prefs(ctx).edit()
            .putString("paired_dh", Crypto.b64(dhPub))
            .putString("paired_sig", Crypto.b64(sigPub))
            .apply()
    }

    /** Yeni tek kullanimlik eslestirme belirteci (5 dk gecerli). */
    @Synchronized
    fun newPairingToken(ctx: Context): ByteArray {
        val t = Crypto.random(32)
        prefs(ctx).edit()
            .putString("tok", Crypto.b64(t))
            .putLong("tok_exp", System.currentTimeMillis() + TOKEN_TTL_MS)
            .apply()
        return t
    }

    @Synchronized
    fun pendingToken(ctx: Context): ByteArray? {
        val p = prefs(ctx)
        if (System.currentTimeMillis() > p.getLong("tok_exp", 0L)) return null
        return p.getString("tok", null)?.let { Crypto.unb64(it) }
    }

    @Synchronized
    fun clearPendingToken(ctx: Context) {
        prefs(ctx).edit().remove("tok").remove("tok_exp").apply()
    }

    /** Eslesmeyi ve kimligi tamamen sifirlar. Sonraki cagrida yeni kimlik uretilir. */
    @Synchronized
    fun resetAll(ctx: Context) {
        prefs(ctx).edit().clear().apply()
        cached = null
    }
}
