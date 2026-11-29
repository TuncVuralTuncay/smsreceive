package com.example.smsserver

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Gelen SMS'leri SharedPreferences icinde tutar (son 100 adet). */
object MessageStore {
    private const val MAX = 100

    @Synchronized
    fun add(ctx: Context, from: String, body: String) {
        val p = ctx.getSharedPreferences("sms", Context.MODE_PRIVATE)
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

    @Synchronized
    fun all(ctx: Context): JSONArray {
        val p = ctx.getSharedPreferences("sms", Context.MODE_PRIVATE)
        return JSONArray(p.getString("msgs", "[]"))
    }
}
