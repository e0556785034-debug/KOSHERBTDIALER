package com.kosher.btdialer

import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.Chronometer
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class InCallActivity : AppCompatActivity() {

    private lateinit var nameView: TextView
    private lateinit var subView: TextView
    private lateinit var photoView: android.widget.ImageView
    private var shownNumber: String? = null
    private lateinit var stateView: TextView
    private lateinit var timer: Chronometer
    private lateinit var btnAnswer: Button
    private lateinit var btnHangup: Button
    private lateinit var btnMute: Button
    private lateinit var btnAudio: Button
    private lateinit var btnKeypad: Button
    private lateinit var keypad: View
    private lateinit var dtmfView: TextView

    private var timerCallId = -1
    private val audio by lazy { getSystemService(AUDIO_SERVICE) as AudioManager }
    private val listener: () -> Unit = { render() }
    private val ctrl get() = CallStore.controller

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true); setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_in_call)

        nameView = findViewById(R.id.call_name)
        subView = findViewById(R.id.call_number)
        photoView = findViewById(R.id.call_photo)
        stateView = findViewById(R.id.call_state)
        timer = findViewById(R.id.call_timer)
        btnAnswer = findViewById(R.id.btn_answer)
        btnHangup = findViewById(R.id.btn_hangup)
        btnMute = findViewById(R.id.btn_mute)
        btnAudio = findViewById(R.id.btn_audio)
        btnKeypad = findViewById(R.id.btn_keypad)
        keypad = findViewById(R.id.dtmf_pad)
        dtmfView = findViewById(R.id.dtmf_digits)

        btnAnswer.setOnClickListener { Ringer.stop(); ctrl?.accept() }
        btnHangup.setOnClickListener {
            val c = CallStore.primaryCall()
            Ringer.stop()
            if (c?.state == Hfp.CALL_INCOMING) ctrl?.reject() else ctrl?.hangup(c)
        }
        btnMute.setOnClickListener {
            audio.isMicrophoneMute = !audio.isMicrophoneMute
            render()
        }
        btnAudio.setOnClickListener {
            if (CallStore.audioOnCar) ctrl?.audioToPhone() else ctrl?.audioToCar()
        }
        btnKeypad.setOnClickListener {
            keypad.visibility = if (keypad.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        mapOf(R.id.d1 to '1', R.id.d2 to '2', R.id.d3 to '3', R.id.d4 to '4', R.id.d5 to '5',
            R.id.d6 to '6', R.id.d7 to '7', R.id.d8 to '8', R.id.d9 to '9', R.id.dstar to '*',
            R.id.d0 to '0', R.id.dhash to '#').forEach { (id, ch) ->
            findViewById<Button>(id).setOnClickListener {
                ctrl?.sendDtmf(ch); dtmfView.append(ch.toString())
            }
        }
    }

    override fun onStart() {
        super.onStart()
        CallStore.addListener(listener)
        render()
    }

    override fun onStop() {
        CallStore.removeListener(listener)
        super.onStop()
    }

    private fun render() {
        val call = CallStore.primaryCall()
        if (call == null) {
            audio.isMicrophoneMute = false
            finish(); return
        }
        val contact = Contacts.findByNumber(this, call.number)
        val display = contact?.name ?: call.number.ifEmpty { "מספר חסוי" }
        nameView.text = display
        subView.text = if (contact != null) call.number else ""
        if (shownNumber != call.number) {
            shownNumber = call.number
            val size = (130 * resources.displayMetrics.density).toInt()
            photoView.setImageBitmap(Contacts.avatar(this, contact, display, size))
        }
        stateView.text = when (call.state) {
            Hfp.CALL_INCOMING -> "שיחה נכנסת"
            Hfp.CALL_WAITING -> "שיחה ממתינה"
            Hfp.CALL_DIALING -> "מחייג…"
            Hfp.CALL_ALERTING -> "מצלצל…"
            Hfp.CALL_ACTIVE -> "בשיחה"
            Hfp.CALL_HELD -> "בהמתנה"
            else -> ""
        }
        val incoming = call.state == Hfp.CALL_INCOMING || call.state == Hfp.CALL_WAITING
        btnAnswer.visibility = if (incoming) View.VISIBLE else View.GONE
        btnHangup.text = if (call.state == Hfp.CALL_INCOMING) "דחה" else "נתק"
        val inCall = call.state == Hfp.CALL_ACTIVE || call.state == Hfp.CALL_HELD
        listOf(btnMute, btnAudio, btnKeypad).forEach { it.isEnabled = inCall }

        if (call.state == Hfp.CALL_ACTIVE) {
            if (timerCallId != call.id) {
                timerCallId = call.id
                timer.base = SystemClock.elapsedRealtime(); timer.start()
            }
            timer.visibility = View.VISIBLE
        } else if (timerCallId != call.id) {
            timer.stop(); timer.visibility = View.GONE
        }

        btnMute.text = if (audio.isMicrophoneMute) "בטל השתקה" else "השתק"
        btnAudio.text = if (CallStore.audioOnCar) "העבר לטלפון" else "העבר לנגן"
    }
}
