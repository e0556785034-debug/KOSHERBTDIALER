package com.kosher.btdialer

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/** שירות קבוע שמחזיק את החיבור לטלפון ומאזין לשיחות */
@SuppressLint("MissingPermission")
class HfpService : Service() {

    companion object {
        private const val CH_STATUS = "status"
        private const val CH_CALL = "call"
        private const val ID_STATUS = 1
        private const val ID_CALL = 2

        fun start(ctx: Context) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, HfpService::class.java))
        }
    }

    private lateinit var controller: HfpController
    private val main = Handler(Looper.getMainLooper())
    private val answeredIds = mutableSetOf<Int>()
    private val loggedIds = mutableSetOf<Int>()
    private val outgoingIds = mutableSetOf<Int>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannels()
        startFg(statusNotification())

        controller = HfpController(this)
        CallStore.controller = controller
        controller.onReady = {
            main.post {
                CallStore.proxyReady = true
                CallStore.supported = true
                refreshFromProxy()
                autoConnect()
            }
        }
        CallStore.supported = controller.start()
        CallStore.notifyChanged()
        // אם פרופיל הדיבורית לא עלה תוך 8 שניות – המכשיר לא תומך בו
        main.postDelayed({
            if (!CallStore.proxyReady) {
                CallStore.supported = false
                CallStore.notifyChanged()
                updateStatus()
            }
        }, 8000)

        val f = IntentFilter().apply {
            addAction(Hfp.ACTION_CONNECTION_STATE_CHANGED)
            addAction(Hfp.ACTION_AUDIO_STATE_CHANGED)
            addAction(Hfp.ACTION_AG_EVENT)
            addAction(Hfp.ACTION_CALL_CHANGED)
        }
        ContextCompat.registerReceiver(this, receiver, f, ContextCompat.RECEIVER_EXPORTED)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        Ringer.stop(); CallAudio.release(this)
        runCatching { unregisterReceiver(receiver) }
        controller.stop()
        CallStore.controller = null
        super.onDestroy()
    }

    private fun startFg(n: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                startForeground(ID_STATUS, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            else startForeground(ID_STATUS, n)
        } catch (e: Exception) {
            // לרוב: הרשאת בלוטות' לא אושרה עדיין
            android.util.Log.e("HfpService", "startForeground failed", e)
        }
    }

    private fun refreshFromProxy() {
        val d = controller.connectedDevice()
        CallStore.connected = d != null
        CallStore.deviceName = d?.name
        CallStore.calls.clear()
        controller.currentCalls().forEach { CallStore.calls[it.id] = it }
        readAgEvents(controller.agEvents())
        CallStore.notifyChanged()
        updateStatus()
        Widgets.updateAll(this)
    }

    /** חיבור אוטומטי לטלפון האחרון */
    private fun autoConnect() {
        if (controller.connectedDevice() != null) return
        val addr = Prefs.lastDevice(this) ?: return
        controller.bondedDevices().firstOrNull { it.address == addr }?.let { controller.connect(it) }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Hfp.ACTION_CONNECTION_STATE_CHANGED -> {
                    val state = i.getIntExtra(BluetoothProfile.EXTRA_STATE, -1)
                    @Suppress("DEPRECATION")
                    val dev = i.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                    CallStore.connected = state == BluetoothProfile.STATE_CONNECTED
                    CallStore.deviceName = if (CallStore.connected) dev?.name else null
                    if (CallStore.connected) {
                        dev?.address?.let { Prefs.setLastDevice(c, it) }
                        main.postDelayed({ readAgEvents(controller.agEvents()); CallStore.notifyChanged(); Widgets.updateAll(c) }, 1500)
                    } else {
                        CallStore.calls.clear(); cancelCallNotification()
                        CallStore.signal = -1; CallStore.battery = -1; CallStore.operator = null
                        Ringer.stop(); CallAudio.release(c)
                    }
                    updateStatus()
                }
                Hfp.ACTION_AUDIO_STATE_CHANGED -> {
                    CallStore.audioOnCar =
                        i.getIntExtra(BluetoothProfile.EXTRA_STATE, -1) == Hfp.AUDIO_CONNECTED
                }
                Hfp.ACTION_AG_EVENT -> readAgEvents(i.extras)
                Hfp.ACTION_CALL_CHANGED -> {
                    @Suppress("DEPRECATION")
                    HfCall.from(i.extras?.get(Hfp.EXTRA_CALL))?.let { onCall(it) }
                }
            }
            CallStore.notifyChanged()
            Widgets.updateAll(c)
        }
    }

    private fun readAgEvents(b: android.os.Bundle?) {
        b ?: return
        if (b.containsKey(Hfp.EXTRA_SIGNAL)) CallStore.signal = b.getInt(Hfp.EXTRA_SIGNAL, -1)
        if (b.containsKey(Hfp.EXTRA_BATTERY)) CallStore.battery = b.getInt(Hfp.EXTRA_BATTERY, -1)
        b.getString(Hfp.EXTRA_OPERATOR)?.let { CallStore.operator = it }
    }

    private fun onCall(call: HfCall) {
        if (call.state == Hfp.CALL_ACTIVE) answeredIds += call.id

        if (call.id !in loggedIds && call.state != Hfp.CALL_TERMINATED) {
            loggedIds += call.id
            if (call.outgoing || call.state == Hfp.CALL_DIALING || call.state == Hfp.CALL_ALERTING) {
                outgoingIds += call.id
                CallLog.add(this, CallLog.Entry(call.number, CallLog.OUT, System.currentTimeMillis()))
            }
        }

        if (call.state == Hfp.CALL_TERMINATED) {
            if (call.id in loggedIds && call.id !in outgoingIds) {
                val type = if (call.id in answeredIds) CallLog.IN else CallLog.MISSED
                CallLog.add(this, CallLog.Entry(call.number, type, System.currentTimeMillis()))
            }
            CallStore.calls.remove(call.id)
            answeredIds -= call.id
            loggedIds -= call.id
            outgoingIds -= call.id
        } else {
            CallStore.calls[call.id] = call
        }

        // צלצול + עצירת מוזיקה
        val active = CallStore.activeCalls()
        val ringing = active.firstOrNull { it.state == Hfp.CALL_INCOMING }
        if (ringing != null) { if (!Ringer.isRinging) Ringer.start(this, ringing.number) } else Ringer.stop()
        if (active.isNotEmpty()) CallAudio.acquire(this) else CallAudio.release(this)

        if (CallStore.activeCalls().isEmpty()) {
            cancelCallNotification()
        } else {
            val incoming = call.state == Hfp.CALL_INCOMING || call.state == Hfp.CALL_WAITING
            showInCall(incoming, bringToFront = incoming || call.state == Hfp.CALL_DIALING)
        }
    }

    // ---------- התראות ----------

    private fun createChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_STATUS, "חיבור לטלפון", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(
            NotificationChannel(CH_CALL, "שיחות", NotificationManager.IMPORTANCE_HIGH))
    }

    private fun pending(cls: Class<*>, code: Int) = PendingIntent.getActivity(
        this, code, Intent(this, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun statusNotification(): Notification {
        val text = when {
            !CallStore.supported -> "המכשיר אינו תומך בדיבורית בלוטות'"
            CallStore.connected -> "מחובר ל־${CallStore.deviceName ?: "טלפון"}"
            else -> "לא מחובר לטלפון"
        }
        return NotificationCompat.Builder(this, CH_STATUS)
            .setSmallIcon(R.drawable.ic_phone)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(pending(MainActivity::class.java, 10))
            .build()
    }

    private fun updateStatus() {
        getSystemService(NotificationManager::class.java).notify(ID_STATUS, statusNotification())
    }

    private fun showInCall(incoming: Boolean, bringToFront: Boolean) {
        val pi = pending(InCallActivity::class.java, 20)
        val n = NotificationCompat.Builder(this, CH_CALL)
            .setSmallIcon(R.drawable.ic_phone)
            .setContentTitle(if (incoming) "שיחה נכנסת" else "שיחה פעילה")
            .setContentText(CallStore.primaryCall()?.number?.let { n ->
                Contacts.findByNumber(this, n)?.name ?: n.ifEmpty { "מספר חסוי" } })
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .setContentIntent(pi)
            .apply { if (incoming) setFullScreenIntent(pi, true) }
            .build()
        getSystemService(NotificationManager::class.java).notify(ID_CALL, n)
        // במערכות מולטימדיה בדרך כלל מותר לפתוח מסך ישירות
        if (bringToFront) runCatching {
            startActivity(Intent(this, InCallActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        }
    }

    private fun cancelCallNotification() {
        getSystemService(NotificationManager::class.java).cancel(ID_CALL)
    }
}
