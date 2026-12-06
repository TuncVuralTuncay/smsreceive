package com.example.smsserver

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/**
 * Kucuk HTTP sunucusu (sadece yerel ag). Endpointler:
 *   GET  /id     -> kimlik parmak izi (gizli veri yok)
 *   POST /pair   -> tek seferlik eslestirme (QR belirteci gerekir)
 *   POST /sync   -> imzali + sifreli mesaj sorgusu
 * Mantik Protocol.kt'de; burada sadece HTTP tasiyici.
 */
class ServerService : Service() {
    companion object {
        const val PORT = 8765
        private const val CHANNEL = "server"
        private const val MAX_BODY = 16 * 1024
        private const val MAX_LINE = 8 * 1024
    }

    private var serverSocket: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundCompat()
        if (serverSocket == null) startServer()
        return START_STICKY
    }

    private fun startForegroundCompat() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "SMS sunucu", NotificationManager.IMPORTANCE_LOW)
        )
        val n = Notification.Builder(this, CHANNEL)
            .setContentTitle("SMS sunucu çalışıyor")
            .setContentText("Port $PORT • sadece yerel ağ")
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(1, n)
        }
    }

    private fun startServer() {
        SecureKeys.identity(this) // anahtarlar yoksa simdi olustur
        val ss = ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(PORT))
        }
        serverSocket = ss
        thread(name = "sms-http") {
            while (!ss.isClosed) {
                try {
                    val s = ss.accept()
                    pool.execute { handle(s) }
                } catch (e: IOException) {
                    break
                }
            }
        }
    }

    private fun handle(socket: Socket) {
        socket.use { s ->
            try {
                s.soTimeout = 5000
                val remote = s.inetAddress
                // Sadece ozel ag ve link-local istemcilere cevap ver
                if (!(remote.isSiteLocalAddress || remote.isLinkLocalAddress)) return

                val input = BufferedInputStream(s.getInputStream())
                val requestLine = readHeaderLine(input) ?: return
                val parts = requestLine.split(" ")
                if (parts.size < 2) return

                var length = 0
                while (true) {
                    val h = readHeaderLine(input) ?: break
                    if (h.isEmpty()) break
                    if (h.startsWith("content-length:", ignoreCase = true)) {
                        length = h.substringAfter(':').trim().toIntOrNull() ?: 0
                    }
                }

                val res = if (length < 0 || length > MAX_BODY) {
                    Protocol.HttpResult(413, "{\"error\":\"too-large\"}")
                } else {
                    val body = ByteArray(length)
                    readFully(input, body)
                    route(parts[0], parts[1], String(body, Charsets.UTF_8))
                }
                writeResponse(s, res)
            } catch (_: Exception) {
            }
        }
    }

    private fun route(method: String, path: String, body: String): Protocol.HttpResult = try {
        when {
            method == "GET" && path == "/id" -> Protocol.id(this)
            method == "POST" && path == "/pair" -> Protocol.pair(this, body)
            method == "POST" && path == "/sync" -> Protocol.sync(this, body)
            else -> Protocol.HttpResult(404, "{\"error\":\"not-found\"}")
        }
    } catch (e: Exception) {
        // Bozuk istek / dogrulama hatasi: ayrintı sizdirma
        Protocol.HttpResult(400, "{\"error\":\"bad-request\"}")
    }

    private fun writeResponse(s: Socket, res: Protocol.HttpResult) {
        val reason = when (res.code) {
            200 -> "OK"
            400 -> "Bad Request"
            403 -> "Forbidden"
            404 -> "Not Found"
            413 -> "Payload Too Large"
            else -> "Error"
        }
        val bytes = res.body.toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.1 ${res.code} $reason\r\n" +
            "Content-Type: application/json; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Cache-Control: no-store\r\nConnection: close\r\n\r\n"
        s.getOutputStream().apply {
            write(head.toByteArray(Charsets.UTF_8))
            write(bytes)
            flush()
        }
    }

    private fun readHeaderLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val c = input.read()
            if (c == -1) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString()
            if (c != '\r'.code) sb.append(c.toChar())
            if (sb.length > MAX_LINE) throw IOException("line too long")
        }
    }

    private fun readFully(input: InputStream, buf: ByteArray) {
        var off = 0
        while (off < buf.size) {
            val r = input.read(buf, off, buf.size - off)
            if (r < 0) throw IOException("unexpected eof")
            off += r
        }
    }

    override fun onDestroy() {
        try { serverSocket?.close() } catch (_: IOException) {}
        serverSocket = null
        pool.shutdownNow()
        super.onDestroy()
    }
}
