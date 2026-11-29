package com.example.smsserver

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.net.Inet4Address
import java.net.NetworkInterface

class MainActivity : Activity() {
    private lateinit var info: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("cfg", MODE_PRIVATE)
        val pad = (16 * resources.displayMetrics.density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        info = TextView(this).apply { textSize = 16f }
        val pass = EditText(this).apply {
            hint = "Ortak parola (en az 12 karakter)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(prefs.getString("pass", ""))
        }
        val start = Button(this).apply { text = "Sunucuyu başlat / yeniden başlat" }
        val stop = Button(this).apply { text = "Durdur" }

        start.setOnClickListener {
            val p = pass.text.toString()
            if (p.length < 12) {
                Toast.makeText(this, "Parola en az 12 karakter olmalı", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            prefs.edit().putString("pass", p).apply()
            val perms = mutableListOf(Manifest.permission.RECEIVE_SMS)
            if (Build.VERSION.SDK_INT >= 33) perms.add(Manifest.permission.POST_NOTIFICATIONS)
            requestPermissions(perms.toTypedArray(), 1)

            val svc = Intent(this, ServerService::class.java)
            stopService(svc)
            startForegroundService(svc)
            Toast.makeText(this, "Sunucu başlatıldı", Toast.LENGTH_SHORT).show()
        }
        stop.setOnClickListener { stopService(Intent(this, ServerService::class.java)) }

        root.addView(info)
        root.addView(pass)
        root.addView(start)
        root.addView(stop)
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        val ips = localAddresses()
        info.text = "iPhone uygulamasına girilecek adres (hotspot IP):\n" +
            (if (ips.isEmpty()) "Hotspot/Wi-Fi bağlantısı yok" else ips.joinToString("\n")) +
            "\nPort: ${ServerService.PORT}\n"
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
