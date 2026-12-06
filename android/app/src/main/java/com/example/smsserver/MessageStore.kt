package com.example.smsserver

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Gelen SMS'leri SharedPreferences icinde tutar (son 100 adet). */
object MessageStore {
    private const val MAX = 100

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("sms", Context.MODE_PRIVATE)

    @Synchronized
    fun add(ctx: Context, from: String, body: String) {
        val p = prefs(ctx)
        val list = mutableListOf<JSONObject>()
        val arr = JSONArray(p.getString("msgs", "[]"))
        for (i in 0 until arr.length()) list.add(arr.getJSONObject(i))

        val now = System.currentTimeMillis()
        val id = maxOf(now, p.getLong("last", 0L) + 1)
        list.add(
            JSONObject()
                .put("id", id)
                .put("from", from)
                .put("body", body)
                .put("ts", now / 1000)
        )
        p.edit()
            .putString("msgs", JSONArray(list.takeLast(MAX)).toString())
            .putLong("last", id)
            .apply()
    }

    /** Yalnizca id'si sinceId'den buyuk olan mesajlar (kucuk yanitlar icin). */
    @Synchronized
    fun since(ctx: Context, sinceId: Long): JSONArray {
        val arr = JSONArray(prefs(ctx).getString("msgs", "[]"))
        val out = JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (o.getLong("id") > sinceId) out.put(o)
        }
        return out
    }
}
