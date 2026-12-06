package com.example.smsserver

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.net.Inet4Address
import java.net.NetworkInterface

class MainActivity : Activity() {
    private lateinit var info: TextView
    private lateinit var status: TextView
    private lateinit var qr: ImageView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        info = TextView(this).apply { textSize = 16f }
        status = TextView(this).apply { textSize = 14f }
        qr = ImageView(this).apply { adjustViewBounds = true }

        val makeQr = Button(this).apply { text = "Eşleştirme QR'ı göster (5 dk geçerli)" }
        val start = Button(this).apply { text = "Sunucuyu başlat" }
        val stop = Button(this).apply { text = "Durdur" }
        val reset = Button(this).apply { text = "Eşleşmeyi sıfırla" }

        makeQr.setOnClickListener {
            val token = SecureKeys.newPairingToken(this)
            qr.setImageBitmap(qrBitmap(Protocol.pairingPayload(this, token), 800))
            status.text = "QR'ı iPhone uygulamasında tara. 5 dakika içinde geçerli, tek kullanımlık."
        }

        start.setOnClickListener {
            val perms = mutableListOf(Manifest.permission.RECEIVE_SMS)
            if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
            requestPermissions(perms.toTypedArray(), 1)

            val svc = Intent(this, ServerService::class.java)
            stopService(svc)
            startForegroundService(svc)
            Toast.makeText(this, "Sunucu başlatıldı", Toast.LENGTH_SHORT).show()
        }

        stop.setOnClickListener { stopService(Intent(this, ServerService::class.java)) }

        reset.setOnClickListener {
            SecureKeys.resetAll(this)
            qr.setImageBitmap(null)
            Toast.makeText(this, "Eşleşme ve kimlik sıfırlandı", Toast.LENGTH_SHORT).show()
            refresh()
        }

        root.addView(info)
        root.addView(makeQr)
        root.addView(qr)
        root.addView(status)
        root.addView(start)
        root.addView(stop)
        root.addView(reset)
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val ips = localAddresses()
        val paired = SecureKeys.paired(this) != null
        info.text = "Adresler (iPhone uygulaması bunları kendisi bulur):\n" +
            (if (ips.isEmpty()) "Hotspot/Wi-Fi bağlantısı yok" else ips.joinToString("\n")) +
            "\nPort: ${ServerService.PORT}\n" +
            "Eşleşme: " + (if (paired) "var" else "yok")
    }

    private fun qrBitmap(text: String, size: Int): Bitmap {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR, size, size)
        val px = IntArray(size * size) { i ->
            if (m.get(i % size, i / size)) Color.BLACK else Color.WHITE
        }
        return Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888)
    }

    private fun localAddresses(): List<String> =
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .filterNot { n -> listOf("rmnet", "ccmni", "v4-rmnet", "dummy").any { n.name.startsWith(it) } }
            .flatMap { n ->
                n.inetAddresses.toList()
                    .filter { it is Inet4Address && it.isSiteLocalAddress }
                    .map { "${it.hostAddress}  (${n.name})" }
            }
}
