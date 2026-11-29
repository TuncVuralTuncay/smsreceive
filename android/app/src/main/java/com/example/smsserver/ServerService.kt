package com.example.smsserver

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import org.json.JSONObject
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.ServerSocket
import java.util.concurrent.Executors
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

/**
 * Kucuk HTTP sunucusu. GET /messages -> AES-256-GCM ile sifrelenmis JSON (base64).
 * Sadece ozel (192.168.x.x, 172.16-31.x.x, 10.x.x.x) ve link-local istemcilere cevap verir;
 * mobil veri / internet uzerinden gelen baglantilar reddedilir.
 */
class ServerService : Service() {
    companion object {
        const val PORT = 8765
        private const val CHANNEL = "server"
    }

    private var serverSocket: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()
    private lateinit var key: SecretKeySpec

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
        val pass = getSharedPreferences("cfg", MODE_PRIVATE).getString("pass", "") ?: ""
        key = Crypto.deriveKey(pass)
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
                if (!(remote.isSiteLocalAddress || remote.isLinkLocalAddress)) return

                val reader = s.getInputStream().bufferedReader()
                val requestLine = reader.readLine() ?: return
                while (true) { // basliklari atla
                    val h = reader.readLine()
                    if (h.isNullOrEmpty()) break
                }

                val found = requestLine.startsWith("GET /messages")
                val body = if (found) payload() else "not found"
                val head = "HTTP/1.1 ${if (found) "200 OK" else "404 Not Found"}\r\n" +
                    "Content-Type: text/plain; charset=utf-8\r\n" +
                    "Content-Length: ${body.toByteArray().size}\r\n" +
                    "Cache-Control: no-store\r\nConnection: close\r\n\r\n"
                s.getOutputStream().apply {
                    write(head.toByteArray())
                    write(body.toByteArray())
                    flush()
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun payload(): String {
        val json = JSONObject()
            .put("serverTime", System.currentTimeMillis() / 1000)
            .put("messages", MessageStore.all(this))
        return Crypto.encrypt(key, json.toString().toByteArray(Charsets.UTF_8))
    }

    override fun onDestroy() {
        try { serverSocket?.close() } catch (_: IOException) {}
        serverSocket = null
        pool.shutdownNow()
        super.onDestroy()
    }
}
