package com.kosher.btdialer

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged

@SuppressLint("MissingPermission")
class MainActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_TAB = "tab"
        const val TAB_DIAL = 0
        const val TAB_CONTACTS = 1
        const val TAB_RECENT = 2
        const val TAB_SETTINGS = 3
    }

    private lateinit var numberView: TextView
    private lateinit var matchView: TextView
    private lateinit var statusView: TextView
    private lateinit var operatorView: TextView
    private lateinit var signalView: SignalView
    private lateinit var batteryView: BatteryView
    private lateinit var batteryText: TextView
    private lateinit var contactsList: LinearLayout
    private lateinit var recentList: LinearLayout
    private lateinit var searchBox: EditText
    private lateinit var pages: List<View>
    private lateinit var tabs: List<Triple<View, ImageView, TextView>>
    private var currentTab = TAB_DIAL
    private val listener: () -> Unit = { render() }

    private val ringtonePicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == RESULT_OK) {
            @Suppress("DEPRECATION")
            val uri = r.data?.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            Prefs.setRingtone(this, uri?.toString())
            renderSettings()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        numberView = findViewById(R.id.number)
        matchView = findViewById(R.id.match_name)
        statusView = findViewById(R.id.status)
        operatorView = findViewById(R.id.operator)
        signalView = findViewById(R.id.signal)
        batteryView = findViewById(R.id.battery)
        batteryText = findViewById(R.id.battery_text)
        contactsList = findViewById(R.id.contacts_list)
        recentList = findViewById(R.id.recent_list)
        searchBox = findViewById(R.id.search)

        pages = listOf(R.id.page_dial, R.id.page_contacts, R.id.page_recent, R.id.page_settings)
            .map { findViewById(it) }
        tabs = listOf(
            Triple(R.id.tab_dial, R.id.tab_dial_icon, R.id.tab_dial_label),
            Triple(R.id.tab_contacts, R.id.tab_contacts_icon, R.id.tab_contacts_label),
            Triple(R.id.tab_recent, R.id.tab_recent_icon, R.id.tab_recent_label),
            Triple(R.id.tab_settings, R.id.tab_settings_icon, R.id.tab_settings_label)
        ).map { (a, b, c) -> Triple(findViewById<View>(a), findViewById<ImageView>(b), findViewById<TextView>(c)) }
        tabs.forEachIndexed { i, t -> t.first.setOnClickListener { selectTab(i) } }

        setupDialpad()
        findViewById<ImageButton>(R.id.btn_backspace).apply {
            setOnClickListener { setNumber(numberView.text.dropLast(1).toString()) }
            setOnLongClickListener { setNumber(""); true }
        }
        findViewById<ImageButton>(R.id.btn_call).setOnClickListener { dial(numberView.text.toString()) }
        findViewById<Button>(R.id.btn_device).setOnClickListener { chooseDevice() }
        findViewById<Button>(R.id.btn_clear_log).setOnClickListener {
            AlertDialog.Builder(this).setTitle("לנקות את יומן השיחות?")
                .setPositiveButton("נקה") { _, _ -> CallLog.clear(this); renderRecents(); Widgets.updateAll(this) }
                .setNegativeButton("ביטול", null).show()
        }
        findViewById<ImageButton>(R.id.btn_add_contact).setOnClickListener {
            startActivity(Intent(this, ContactEditActivity::class.java))
        }
        searchBox.doAfterTextChanged { renderContacts() }
        setupSettings()

        selectTab(intent.getIntExtra(EXTRA_TAB, TAB_DIAL))
        requestPerms()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasExtra(EXTRA_TAB)) selectTab(intent.getIntExtra(EXTRA_TAB, TAB_DIAL))
    }

    override fun onStart() {
        super.onStart()
        CallStore.addListener(listener)
        render()
        renderContacts()
        if (CallStore.activeCalls().isNotEmpty()) startActivity(Intent(this, InCallActivity::class.java))
    }

    override fun onStop() {
        CallStore.removeListener(listener)
        super.onStop()
    }

    // ---------- לשוניות ----------

    private fun selectTab(i: Int) {
        currentTab = i.coerceIn(0, 3)
        pages.forEachIndexed { idx, v -> v.visibility = if (idx == currentTab) View.VISIBLE else View.GONE }
        val on = getColor(R.color.accent)
        val off = getColor(R.color.text_dim)
        tabs.forEachIndexed { idx, (box, icon, label) ->
            val sel = idx == currentTab
            icon.setColorFilter(if (sel) on else off)
            label.setTextColor(if (sel) on else off)
            box.isSelected = sel
        }
        when (currentTab) {
            TAB_CONTACTS -> renderContacts()
            TAB_RECENT -> renderRecents()
            TAB_SETTINGS -> renderSettings()
        }
    }

    // ---------- הרשאות ----------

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

    // ---------- חייגן ----------

    private fun setupDialpad() {
        val keys = listOf(
            R.id.k1 to '1', R.id.k2 to '2', R.id.k3 to '3',
            R.id.k4 to '4', R.id.k5 to '5', R.id.k6 to '6',
            R.id.k7 to '7', R.id.k8 to '8', R.id.k9 to '9',
            R.id.kstar to '*', R.id.k0 to '0', R.id.khash to '#')
        keys.forEach { (id, ch) ->
            findViewById<Button>(id).setOnClickListener { setNumber(numberView.text.toString() + ch) }
        }
        findViewById<Button>(R.id.k0).setOnLongClickListener { setNumber(numberView.text.toString() + "+"); true }
    }

    private fun setNumber(s: String) {
        numberView.text = s
        val c = Contacts.findByNumber(this, s)
        matchView.text = c?.name ?: ""
    }

    private fun dial(number: String) {
        val c = CallStore.controller
        when {
            !CallStore.supported -> toast(getString(R.string.not_supported))
            !CallStore.connected || c == null -> { toast("אין טלפון מחובר"); chooseDevice() }
            number.isBlank() -> {
                CallLog.all(this).firstOrNull { it.type == CallLog.OUT }?.let {
                    selectTab(TAB_DIAL); setNumber(it.number)
                }
            }
            !c.dial(number) -> toast("החיוג נכשל")
            else -> setNumber("")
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
                if (CallStore.connected) c.connectedDevice()?.let(c::disconnect)
                if (c.connect(d)) toast("מתחבר ל־${d.name}…")
                else toast("החיבור נכשל. ודא שהטלפון מצומד וקרוב")
            }
            .setNeutralButton("הגדרות בלוטות'") { _, _ ->
                startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS))
            }
            .show()
    }

    // ---------- תצוגה ----------

    private fun render() {
        statusView.text = when {
            !CallStore.supported -> getString(R.string.not_supported)
            !CallStore.proxyReady -> "בודק תמיכה בדיבורית…"
            CallStore.connected -> CallStore.deviceName ?: "טלפון מחובר"
            else -> "לא מחובר לטלפון"
        }
        statusView.setTextColor(getColor(if (CallStore.connected) R.color.text else R.color.red))
        operatorView.text = if (CallStore.connected) CallStore.operator ?: "" else ""
        signalView.level = if (CallStore.connected) CallStore.signal else -1
        batteryView.level = if (CallStore.connected) CallStore.battery else -1
        batteryText.text = if (CallStore.connected) Gauges.batteryText(CallStore.battery) else ""
        if (currentTab == TAB_RECENT) renderRecents()
        if (currentTab == TAB_SETTINGS) renderSettings()
    }

    private fun avatarSize() = (44 * resources.displayMetrics.density).toInt()

    private fun renderContacts() {
        contactsList.removeAllViews()
        val q = searchBox.text.toString().trim()
        val items = Contacts.all(this).filter {
            q.isEmpty() || it.name.contains(q, true) || it.number.contains(q)
        }
        if (items.isEmpty()) {
            contactsList.addView(emptyText(if (q.isEmpty()) "אין אנשי קשר עדיין.\nלחץ + כדי להוסיף" else "לא נמצאו תוצאות"))
            return
        }
        val inf = LayoutInflater.from(this)
        val size = avatarSize()
        items.forEach { c ->
            val row = inf.inflate(R.layout.item_contact, contactsList, false)
            row.findViewById<ImageView>(R.id.c_photo).setImageBitmap(Contacts.avatar(this, c, c.name, size))
            row.findViewById<TextView>(R.id.c_name).text = c.name
            row.findViewById<TextView>(R.id.c_number).text = c.number
            row.findViewById<View>(R.id.c_star).visibility = if (c.favorite) View.VISIBLE else View.GONE
            row.setOnClickListener {
                startActivity(Intent(this, ContactEditActivity::class.java).putExtra(ContactEditActivity.EXTRA_ID, c.id))
            }
            row.findViewById<ImageButton>(R.id.c_call).setOnClickListener { dial(c.number) }
            contactsList.addView(row)
        }
    }

    private fun renderRecents() {
        recentList.removeAllViews()
        val items = CallLog.all(this)
        if (items.isEmpty()) { recentList.addView(emptyText("אין שיחות אחרונות")); return }
        val inf = LayoutInflater.from(this)
        val size = avatarSize()
        items.forEach { e ->
            val contact = Contacts.findByNumber(this, e.number)
            val display = contact?.name ?: e.number.ifEmpty { "מספר חסוי" }
            val row = inf.inflate(R.layout.item_recent, recentList, false)
            row.findViewById<ImageView>(R.id.r_photo).setImageBitmap(Contacts.avatar(this, contact, display, size))
            row.findViewById<TextView>(R.id.r_number).text = display
            val time = DateUtils.getRelativeTimeSpanString(e.time)
            row.findViewById<TextView>(R.id.r_time).text =
                if (contact != null) "${e.number} · $time" else time
            row.findViewById<TextView>(R.id.r_type).apply {
                when (e.type) {
                    CallLog.OUT -> { text = "↗"; setTextColor(getColor(R.color.green)) }
                    CallLog.IN -> { text = "↙"; setTextColor(getColor(R.color.blue)) }
                    else -> { text = "✕"; setTextColor(getColor(R.color.red)) }
                }
            }
            row.setOnClickListener { selectTab(TAB_DIAL); setNumber(e.number) }
            row.setOnLongClickListener {
                if (contact == null && e.number.isNotEmpty()) {
                    startActivity(Intent(this, ContactEditActivity::class.java)
                        .putExtra(ContactEditActivity.EXTRA_NUMBER, e.number))
                } else contact?.let {
                    startActivity(Intent(this, ContactEditActivity::class.java)
                        .putExtra(ContactEditActivity.EXTRA_ID, it.id))
                }
                true
            }
            row.findViewById<ImageButton>(R.id.r_call).setOnClickListener { dial(e.number) }
            recentList.addView(row)
        }
    }

    // ---------- הגדרות ----------

    private fun setupSettings() {
        findViewById<View>(R.id.set_ringtone).setOnClickListener {
            runCatching { ringtonePicker.launch(Ringer.pickerIntent("צליל צלצול", Prefs.ringtone(this))) }
                .onFailure { toast("בחירת צלצול לא זמינה במכשיר") }
        }
        findViewById<CompoundButton>(R.id.set_pause).setOnCheckedChangeListener { _, v ->
            Prefs.setPauseMusic(this, v)
        }
        findViewById<View>(R.id.set_connect).setOnClickListener { chooseDevice() }
        findViewById<View>(R.id.set_disconnect).setOnClickListener {
            CallStore.controller?.connectedDevice()?.let { CallStore.controller?.disconnect(it) }
                ?: toast("אין טלפון מחובר")
        }
        findViewById<View>(R.id.set_bt).setOnClickListener {
            startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS))
        }
    }

    private fun renderSettings() {
        findViewById<TextView>(R.id.set_ringtone_value).text = Ringer.title(this, Prefs.ringtone(this))
        findViewById<CompoundButton>(R.id.set_pause).isChecked = Prefs.pauseMusic(this)
        findViewById<TextView>(R.id.set_info).text = when {
            !CallStore.supported -> "המכשיר הזה אינו תומך בתפקיד דיבורית (HFP Client)."
            !CallStore.proxyReady -> "בודק תמיכה…"
            CallStore.connected -> "מחובר ל־${CallStore.deviceName ?: "טלפון"}"
            else -> "הדיבורית זמינה. בחר טלפון כדי להתחבר."
        }
    }

    private fun emptyText(s: String) = TextView(this).apply {
        text = s
        gravity = android.view.Gravity.CENTER
        setTextColor(getColor(R.color.text_dim))
        textSize = 15f
        setPadding(0, 60, 0, 0)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
