package com.kosher.btdialer

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.util.Log
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.lang.reflect.Method

/**
 * עטיפה ל־BluetoothHeadsetClient (פרופיל HFP בצד "הדיבורית").
 * זה בדיוק מה שמערכת מולטימדיה ברכב עושה: הנגן הוא ה"דיבורית" והטלפון הוא ה־AG.
 * ה־API מוסתר במערכת, לכן הגישה אליו ברפלקציה.
 */
object Hfp {
    const val PROFILE_HEADSET_CLIENT = 16

    const val ACTION_CONNECTION_STATE_CHANGED =
        "android.bluetooth.headsetclient.profile.action.CONNECTION_STATE_CHANGED"
    const val ACTION_AUDIO_STATE_CHANGED =
        "android.bluetooth.headsetclient.profile.action.AUDIO_STATE_CHANGED"
    const val ACTION_AG_EVENT = "android.bluetooth.headsetclient.profile.action.AG_EVENT"
    const val ACTION_CALL_CHANGED = "android.bluetooth.headsetclient.profile.action.AG_CALL_CHANGED"

    const val EXTRA_CALL = "android.bluetooth.headsetclient.extra.CALL"
    const val EXTRA_SIGNAL = "android.bluetooth.headsetclient.extra.NETWORK_SIGNAL_STRENGTH"
    const val EXTRA_BATTERY = "android.bluetooth.headsetclient.extra.BATTERY_LEVEL"
    const val EXTRA_OPERATOR = "android.bluetooth.headsetclient.extra.OPERATOR_NAME"

    // מצבי שיחה (BluetoothHeadsetClientCall)
    const val CALL_ACTIVE = 0
    const val CALL_HELD = 1
    const val CALL_DIALING = 2
    const val CALL_ALERTING = 3
    const val CALL_INCOMING = 4
    const val CALL_WAITING = 5
    const val CALL_HELD_BY_RESPONSE_AND_HOLD = 6
    const val CALL_TERMINATED = 7

    // ערכי audio state
    const val AUDIO_CONNECTED = 2
}

data class HfCall(
    val id: Int,
    val state: Int,
    val number: String,
    val outgoing: Boolean,
    val raw: Any
) {
    companion object {
        fun from(raw: Any?): HfCall? {
            raw ?: return null
            return try {
                val c = raw.javaClass
                HfCall(
                    id = c.getMethod("getId").invoke(raw) as Int,
                    state = c.getMethod("getState").invoke(raw) as Int,
                    number = (c.getMethod("getNumber").invoke(raw) as? String).orEmpty(),
                    outgoing = runCatching { c.getMethod("isOutgoing").invoke(raw) as Boolean }
                        .getOrDefault(false),
                    raw = raw
                )
            } catch (e: Exception) {
                Log.e("HfCall", "parse failed", e); null
            }
        }
    }
}

@SuppressLint("MissingPermission")
class HfpController(private val context: Context) {

    private val tag = "HfpController"
    private val adapter: BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter

    @Volatile var proxy: BluetoothProfile? = null
        private set

    var onReady: (() -> Unit)? = null

    /** false = המכשיר לא תומך בפרופיל HFP Client */
    fun start(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { HiddenApiBypass.addHiddenApiExemptions("") }
        }
        val a = adapter ?: return false
        return a.getProfileProxy(context, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, p: BluetoothProfile) {
                Log.i(tag, "HFP client proxy connected: ${p.javaClass.name}")
                proxy = p
                onReady?.invoke()
            }
            override fun onServiceDisconnected(profile: Int) { proxy = null }
        }, Hfp.PROFILE_HEADSET_CLIENT)
    }

    fun stop() {
        proxy?.let { adapter?.closeProfileProxy(Hfp.PROFILE_HEADSET_CLIENT, it) }
        proxy = null
    }

    val isAvailable get() = proxy != null

    fun bondedDevices(): List<BluetoothDevice> =
        runCatching { adapter?.bondedDevices?.toList() }.getOrNull().orEmpty()

    fun connectedDevice(): BluetoothDevice? =
        runCatching { proxy?.connectedDevices?.firstOrNull() }.getOrNull()

    fun connect(device: BluetoothDevice): Boolean {
        // באנדרואיד 11+ "connect" הוסתר יותר; מאפשרים מדיניות חיבור ואז מחברים
        call("setConnectionPolicy", device, 100)
        return call("connect", device) as? Boolean ?: false
    }

    fun disconnect(device: BluetoothDevice) { call("disconnect", device) }

    fun dial(number: String): Boolean {
        val d = connectedDevice() ?: return false
        return call("dial", d, number) != null
    }

    fun accept(): Boolean {
        val d = connectedDevice() ?: return false
        return call("acceptCall", d, 0) as? Boolean ?: false   // 0 = CALL_ACCEPT_NONE
    }

    fun reject(): Boolean {
        val d = connectedDevice() ?: return false
        return call("rejectCall", d) as? Boolean ?: false
    }

    fun hangup(c: HfCall?): Boolean {
        val d = connectedDevice() ?: return false
        // גרסאות חדשות: terminateCall(device, call) ; ישנות: terminateCall(device, index)
        val r = if (c != null) call("terminateCall", d, c.raw) ?: call("terminateCall", d, c.id)
                else call("terminateCall", d, null)
        return r as? Boolean ?: false
    }

    fun currentCalls(): List<HfCall> {
        val d = connectedDevice() ?: return emptyList()
        val list = call("getCurrentCalls", d) as? List<*> ?: return emptyList()
        return list.mapNotNull { HfCall.from(it) }
    }

    fun audioToCar(): Boolean {
        val d = connectedDevice() ?: return false
        return call("connectAudio", d) as? Boolean ?: false
    }

    fun audioToPhone(): Boolean {
        val d = connectedDevice() ?: return false
        return call("disconnectAudio", d) as? Boolean ?: false
    }

    /** קליטה, סוללה ומפעיל – מצב נוכחי מהטלפון */
    fun agEvents(): android.os.Bundle? {
        val d = connectedDevice() ?: return null
        return call("getCurrentAgEvents", d) as? android.os.Bundle
    }

    fun sendDtmf(ch: Char) {
        val d = connectedDevice() ?: return
        call("sendDTMF", d, ch.code.toByte())
    }

    // ---------- רפלקציה ----------

    private fun call(name: String, vararg args: Any?): Any? {
        val p = proxy ?: return null
        val m = findMethod(p.javaClass, name, args) ?: run {
            Log.w(tag, "method not found: $name/${args.size}"); return null
        }
        return try {
            m.invoke(p, *args)
        } catch (e: Exception) {
            Log.e(tag, "$name failed: ${e.cause ?: e}")
            null
        }
    }

    private fun findMethod(cls: Class<*>, name: String, args: Array<out Any?>): Method? {
        val candidates = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
                HiddenApiBypass.getDeclaredMethods(cls).filterIsInstance<Method>()
            else cls.declaredMethods.toList()
        }.getOrDefault(cls.declaredMethods.toList()) + cls.methods.toList()

        return candidates.firstOrNull { m ->
            m.name == name && m.parameterTypes.size == args.size &&
                m.parameterTypes.indices.all { i -> fits(m.parameterTypes[i], args[i]) }
        }?.apply { isAccessible = true }
    }

    private fun fits(type: Class<*>, value: Any?): Boolean {
        if (value == null) return !type.isPrimitive
        return when (type) {
            Int::class.javaPrimitiveType -> value is Int
            Byte::class.javaPrimitiveType -> value is Byte
            Boolean::class.javaPrimitiveType -> value is Boolean
            Long::class.javaPrimitiveType -> value is Long
            else -> type.isInstance(value)
        }
    }
}
