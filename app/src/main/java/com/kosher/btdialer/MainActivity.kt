package com.kosher.btdialer

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.text.format.DateUtils
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

@SuppressLint("MissingPermission")
class MainActivity : AppCompatActivity() {

    private lateinit var numberView: TextView
    private lateinit var statusView: TextView
    private lateinit var infoView: TextView
    private lateinit var recentList: LinearLayout
    private val listener: () -> Unit = { render() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        applyOrientation()

        numberView = findViewById(R.id.number)
        statusView = findViewById(R.id.status)
        infoView = findViewById(R.id.info)
        recentList = findViewById(R.id.recent_list)

        setupDialpad()
        findViewById<ImageButton>(R.id.btn_backspace).apply {
            setOnClickListener { numberView.text = numberView.text.dropLast(1) }
            setOnLongClickListener { numberView.text = ""; true }
        }
        findViewById<ImageButton>(R.id.btn_call).setOnClickListener { dial(numberView.text.toString()) }
        findViewById<Button>(R.id.btn_device).setOnClickListener { chooseDevice() }
        findViewById<Button>(R.id.btn_clear_log).setOnClickListener { CallLog.clear(this); renderRecents() }

        requestPerms()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyOrientation()
    }

    /** לרוחב (מסך רכב): חייגן מימין ויומן משמאל; לאורך: אחד מעל השני */
    private fun applyOrientation() {
        val root = findViewById<LinearLayout>(R.id.root)
        val land = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        root.orientation = if (land) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        listOf(R.id.panel_dial, R.id.panel_recent).forEach { id ->
            val v = findViewById<View>(id)
            v.layoutParams = LinearLayout.LayoutParams(
                if (land) 0 else LinearLayout.LayoutParams.MATCH_PARENT,
                if (land) LinearLayout.LayoutParams.MATCH_PARENT else 0, 1f)
        }
    }

    override fun onStart() {
        super.onStart()
        CallStore.addListener(listener)
        render()
        if (CallStore.activeCalls().isNotEmpty()) startActivity(Intent(this, InCallActivity::class.java))
    }

    override fun onStop() {
        CallStore.removeListener(listener)
        super.onStop()
    }

    private fun requestPerms() {
        val need = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 31) need += Manifest.permission.BLUETOOTH_CONNECT
        if (Build.VERSION.SDK_INT >= 33) need += Manifest.permission.POST_NOTIFICATIONS
        val missing = need.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) HfpService.start(this)
        else ActivityCompat.requestPermissions(this, missing.toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(rc, p, r)
        HfpService.start(this)
    }

    private fun setupDialpad() {
        val keys = listOf(
            R.id.k1 to '1', R.id.k2 to '2', R.id.k3 to '3',
            R.id.k4 to '4', R.id.k5 to '5', R.id.k6 to '6',
            R.id.k7 to '7', R.id.k8 to '8', R.id.k9 to '9',
            R.id.kstar to '*', R.id.k0 to '0', R.id.khash to '#')
        keys.forEach { (id, ch) ->
            findViewById<Button>(id).setOnClickListener { numberView.append(ch.toString()) }
        }
        findViewById<Button>(R.id.k0).setOnLongClickListener { numberView.append("+"); true }
    }

    private fun dial(number: String) {
        val c = CallStore.controller
        when {
            !CallStore.supported -> toast(getString(R.string.not_supported))
            !CallStore.connected || c == null -> { toast("אין טלפון מחובר"); chooseDevice() }
            number.isBlank() -> {
                // לחיצה על חיוג בלי מספר = המספר האחרון
                CallLog.all(this).firstOrNull()?.let { numberView.text = it.number }
            }
            !c.dial(number) -> toast("החיוג נכשל – ראה הוראות התקנה (הרשאת מערכת)")
            else -> numberView.text = ""
        }
    }

    private fun chooseDevice() {
        val c = CallStore.controller ?: return toast("השירות עדיין עולה…")
        if (!CallStore.supported) return toast(getString(R.string.not_supported))
        val devices = c.bondedDevices()
        if (devices.isEmpty()) {
            toast("אין מכשירים מצומדים. צמד את הטלפון בהגדרות הבלוטות'")
            startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS))
            return
        }
        val names = devices.map { "${it.name ?: "ללא שם"}\n${it.address}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("בחר טלפון להתחברות")
            .setItems(names) { _, i ->
                val d = devices[i]
                Prefs.setLastDevice(this, d.address)
                CallStore.connected.takeIf { it }?.let { c.connectedDevice()?.let(c::disconnect) }
                if (c.connect(d)) toast("מתחבר ל־${d.name}…")
                else toast("החיבור נכשל. ודא שהטלפון מצומד וקרוב")
            }
            .setNeutralButton("הגדרות בלוטות'") { _, _ ->
                startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS))
            }
            .show()
    }

    private fun render() {
        statusView.text = when {
            !CallStore.supported -> getString(R.string.not_supported)
            CallStore.connected -> "מחובר: ${CallStore.deviceName ?: "טלפון"}"
            else -> "לא מחובר לטלפון"
        }
        statusView.setTextColor(getColor(if (CallStore.connected) R.color.green else R.color.red))
        val parts = mutableListOf<String>()
        CallStore.operator?.let { parts += it }
        if (CallStore.signal >= 0) parts += "קליטה ${"▮".repeat(CallStore.signal)}${"▯".repeat(5 - CallStore.signal)}"
        if (CallStore.battery >= 0) parts += "סוללה ${CallStore.battery * 20}%"
        infoView.text = parts.joinToString("   ·   ")
        renderRecents()
    }

    private fun renderRecents() {
        recentList.removeAllViews()
        val items = CallLog.all(this)
        if (items.isEmpty()) {
            recentList.addView(TextView(this).apply {
                text = "אין שיחות אחרונות"; gravity = Gravity.CENTER
                setTextColor(getColor(R.color.text_dim)); setPadding(0, 40, 0, 0)
            })
            return
        }
        val inf = LayoutInflater.from(this)
        items.forEach { e ->
            val row = inf.inflate(R.layout.item_recent, recentList, false)
            row.findViewById<TextView>(R.id.r_number).text = e.number.ifEmpty { "מספר חסוי" }
            row.findViewById<TextView>(R.id.r_time).text =
                DateUtils.getRelativeTimeSpanString(e.time)
            row.findViewById<TextView>(R.id.r_type).apply {
                when (e.type) {
                    CallLog.OUT -> { text = "↗"; setTextColor(getColor(R.color.green)) }
                    CallLog.IN -> { text = "↙"; setTextColor(getColor(R.color.blue)) }
                    else -> { text = "✕"; setTextColor(getColor(R.color.red)) }
                }
            }
            row.setOnClickListener { numberView.text = e.number }
            row.findViewById<ImageButton>(R.id.r_call).setOnClickListener { dial(e.number) }
            recentList.addView(row)
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
