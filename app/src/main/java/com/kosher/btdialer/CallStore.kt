package com.kosher.btdialer

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject

/** מצב משותף בין השירות למסכים (Main thread בלבד) */
object CallStore {
    var controller: HfpController? = null
    var supported: Boolean = true
    var proxyReady: Boolean = false
    var deviceName: String? = null
    var connected: Boolean = false
    var audioOnCar: Boolean = false
    var signal: Int = -1      // 0..5
    var battery: Int = -1     // 0..5
    var operator: String? = null
    val calls = LinkedHashMap<Int, HfCall>()

    private val listeners = mutableSetOf<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    fun addListener(l: () -> Unit) { listeners += l }
    fun removeListener(l: () -> Unit) { listeners -= l }
    fun notifyChanged() = main.post { listeners.toList().forEach { it() } }

    fun activeCalls() = calls.values.filter { it.state != Hfp.CALL_TERMINATED }
    fun primaryCall(): HfCall? =
        activeCalls().firstOrNull { it.state == Hfp.CALL_INCOMING }
            ?: activeCalls().firstOrNull { it.state == Hfp.CALL_ACTIVE }
            ?: activeCalls().firstOrNull()
}

/** יומן שיחות מקומי (נשמר בנגן) */
object CallLog {
    const val OUT = 0; const val IN = 1; const val MISSED = 2
    data class Entry(val number: String, val type: Int, val time: Long)

    private const val PREF = "call_log"
    private const val MAX = 100

    fun add(ctx: Context, e: Entry) {
        val arr = JSONArray()
        arr.put(JSONObject().put("n", e.number).put("t", e.type).put("ts", e.time))
        all(ctx).take(MAX - 1).forEach {
            arr.put(JSONObject().put("n", it.number).put("t", it.type).put("ts", it.time))
        }
        ctx.getSharedPreferences(PREF, 0).edit().putString("list", arr.toString()).apply()
    }

    fun all(ctx: Context): List<Entry> {
        val s = ctx.getSharedPreferences(PREF, 0).getString("list", null) ?: return emptyList()
        return runCatching {
            val a = JSONArray(s)
            (0 until a.length()).map {
                val o = a.getJSONObject(it)
                Entry(o.getString("n"), o.getInt("t"), o.getLong("ts"))
            }
        }.getOrDefault(emptyList())
    }

    fun clear(ctx: Context) = ctx.getSharedPreferences(PREF, 0).edit().clear().apply()
}

object Prefs {
    private fun sp(ctx: Context) = ctx.getSharedPreferences("settings", 0)
    fun ringtone(ctx: Context): String? = sp(ctx).getString("ringtone", null)
    fun setRingtone(ctx: Context, uri: String?) = sp(ctx).edit().putString("ringtone", uri).apply()
    fun pauseMusic(ctx: Context): Boolean = sp(ctx).getBoolean("pause_music", true)
    fun setPauseMusic(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean("pause_music", v).apply()

    fun lastDevice(ctx: Context): String? =
        ctx.getSharedPreferences("settings", 0).getString("last_device", null)
    fun setLastDevice(ctx: Context, addr: String) =
        ctx.getSharedPreferences("settings", 0).edit().putString("last_device", addr).apply()
}
