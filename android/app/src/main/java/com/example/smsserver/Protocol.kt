package com.example.smsserver

import android.content.Context
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * Protokol mantigi. HTTP katmani (ServerService) sadece bunlari cagirir.
 *
 * Eslestirme (tek sefer): QR = "SMSRX1|A_dh|A_sig|token"
 *   iPhone -> POST /pair { idDh, idSig, proof = HMAC(token, idDh||idSig) }
 *   Android -> { ack = ECDSA_A_sig("smsrx-ack"||idDh||idSig) }   (iPhone dogrular)
 *
 * Her sorgu (15 sn'de bir), yeni gecici anahtarlarla:
 *   iPhone -> POST /sync { blob = e_i.pub || GCM(k1, {ts,since,n}), sig = ECDSA_I(blob) }
 *   k1 = HKDF(ECDH(e_i, A_dh))
 *   Android -> { blob = e_a.pub || GCM(k2, {n, serverTime, messages}), sig = ECDSA_A(blob) }
 *   k2 = HKDF(ECDH(e_a, I_dh))
 */
object Protocol {
    private const val REQ_INFO = "smsrx/req/v1"
    private const val RESP_INFO = "smsrx/resp/v1"
    private const val REQ_AAD = "smsrx-req"
    private const val RESP_AAD = "smsrx-resp"
    private const val ACK_PREFIX = "smsrx-ack"
    private const val MAX_SKEW_SEC = 60L

    /** Tekrar saldirisina karsi: gorulen nonce'lar (son ~2 dk). */
    private val seenNonces = ConcurrentHashMap<String, Long>()

    class HttpResult(val code: Int, val body: String)

    private fun err(msg: String) = JSONObject().put("error", msg).toString()

    fun pairingPayload(ctx: Context, token: ByteArray): String {
        val me = SecureKeys.identity(ctx)
        return "SMSRX1|${Crypto.b64(me.dhPub)}|${Crypto.b64(me.sigPub)}|${Crypto.b64(token)}"
    }

    /** Parmak izi. Sadece kimlik bilgisi; gizli veri icermez. */
    fun id(ctx: Context): HttpResult {
        val me = SecureKeys.identity(ctx)
        val fp = Crypto.fingerprint(me.dhPub, me.sigPub)
        return HttpResult(200, JSONObject().put("fp", fp).toString())
    }

    @Synchronized
    fun pair(ctx: Context, body: String): HttpResult {
        val token = SecureKeys.pendingToken(ctx)
            ?: return HttpResult(403, err("no-pairing-open"))
        val j = JSONObject(body)
        val idDh = Crypto.unb64(j.getString("idDh"))
        val idSig = Crypto.unb64(j.getString("idSig"))
        val proof = Crypto.unb64(j.getString("proof"))

        if (!MessageDigest.isEqual(Crypto.hmac(token, idDh + idSig), proof)) {
            return HttpResult(403, err("bad-proof"))
        }
        // Gelen acik anahtarlar gecerli P-256 noktasi mi?
        Crypto.parsePublic(idDh)
        Crypto.parsePublic(idSig)

        SecureKeys.setPaired(ctx, idDh, idSig)
        SecureKeys.clearPendingToken(ctx) // belirtec tek kullanimlik

        val me = SecureKeys.identity(ctx)
        val ack = Crypto.ecSign(me.sigPriv, ACK_PREFIX.toByteArray(Charsets.UTF_8) + idDh + idSig)
        return HttpResult(200, JSONObject().put("ack", Crypto.b64(ack)).toString())
    }

    fun sync(ctx: Context, body: String): HttpResult {
        val paired = SecureKeys.paired(ctx) ?: return HttpResult(403, err("not-paired"))
        val me = SecureKeys.identity(ctx)

        val j = JSONObject(body)
        val blob = Crypto.unb64(j.getString("blob"))
        val sig = Crypto.unb64(j.getString("sig"))
        if (blob.size < 65 + 28) return HttpResult(400, err("short-blob"))

        // 1) Istegi eslestirilmis iPhone mu imzalamis?
        val iPhoneSigPub = Crypto.parsePublic(paired.sigPub)
        if (!Crypto.ecVerify(iPhoneSigPub, blob, sig)) return HttpResult(403, err("bad-signature"))

        // 2) Istegi coz (ECDH(A_dh, e_i) -> k1)
        val ephPub = Crypto.parsePublic(blob.copyOfRange(0, 65))
        val k1 = Crypto.hkdf(Crypto.ecdh(me.dhPriv, ephPub), REQ_INFO)
        val req = JSONObject(String(Crypto.open(k1, blob.copyOfRange(65, blob.size), REQ_AAD), Charsets.UTF_8))
        val ts = req.getLong("ts")
        val since = req.getLong("since")
        val n = req.getString("n")

        // 3) Tazelik ve tekrar kontrolu
        val now = System.currentTimeMillis() / 1000
        if (abs(now - ts) > MAX_SKEW_SEC) return HttpResult(400, err("stale"))
        if (!checkNonce(n, now)) return HttpResult(400, err("replay"))

        // 4) Yanit: her seferinde yeni gecici anahtar (ileri gizlilik)
        val eph = Crypto.newKeyPair()
        val iPhoneDhPub = Crypto.parsePublic(paired.dhPub)
        val k2 = Crypto.hkdf(Crypto.ecdh(eph.private, iPhoneDhPub), RESP_INFO)
        val plain = JSONObject()
            .put("n", n)
            .put("serverTime", now)
            .put("messages", MessageStore.since(ctx, since))
            .toString()
            .toByteArray(Charsets.UTF_8)
        val respBlob = Crypto.x963(eph.public) + Crypto.seal(k2, plain, RESP_AAD)
        val respSig = Crypto.ecSign(me.sigPriv, respBlob)

        return HttpResult(
            200,
            JSONObject()
                .put("blob", Crypto.b64(respBlob))
                .put("sig", Crypto.b64(respSig))
                .toString()
        )
    }

    private fun checkNonce(n: String, now: Long): Boolean {
        seenNonces.entries.removeIf { now - it.value > 2 * MAX_SKEW_SEC }
        return seenNonces.putIfAbsent(n, now) == null
    }
}
