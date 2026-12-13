package com.kosher.btdialer

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent

/** עצירת מוזיקה בזמן שיחה, וחידוש שלה בסיום */
object CallAudio {
    private var request: Any? = null
    private var held = false
    private var pausedByKey = false
    private val main = Handler(Looper.getMainLooper())

    private fun am(ctx: Context) = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    fun acquire(ctx: Context) {
        if (held || !Prefs.pauseMusic(ctx)) return
        val am = am(ctx)
        if (Build.VERSION.SDK_INT >= 26) {
            val r = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .build()
            am.requestAudioFocus(r)
            request = r
        } else {
            @Suppress("DEPRECATION")
            am.requestAudioFocus(null, AudioManager.STREAM_VOICE_CALL, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        }
        held = true
        // נגנים שלא מכבדים את בקשת העצירה – שולחים להם "השהה"
        main.postDelayed({
            if (held && am.isMusicActive) { mediaKey(am, KeyEvent.KEYCODE_MEDIA_PAUSE); pausedByKey = true }
        }, 700)
    }

    fun release(ctx: Context) {
        if (!held) return
        val am = am(ctx)
        if (Build.VERSION.SDK_INT >= 26) {
            (request as? AudioFocusRequest)?.let { am.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            am.abandonAudioFocus(null)
        }
        held = false
        if (pausedByKey) { mediaKey(am, KeyEvent.KEYCODE_MEDIA_PLAY); pausedByKey = false }
    }

    private fun mediaKey(am: AudioManager, code: Int) {
        val t = SystemClock.uptimeMillis()
        am.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        am.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0))
    }
}

/** צלצול בשיחה נכנסת – צליל כללי או צליל אישי למתקשר */
object Ringer {
    private var ringtone: Ringtone? = null
    val isRinging get() = ringtone != null

    fun start(ctx: Context, number: String?) {
        stop()
        val c = Contacts.findByNumber(ctx, number)
        val uri = (c?.ringtone ?: Prefs.ringtone(ctx))?.let { Uri.parse(it) }
            ?: RingtoneManager.getActualDefaultRingtoneUri(ctx, RingtoneManager.TYPE_RINGTONE)
            ?: Settings.System.DEFAULT_RINGTONE_URI
        ringtone = runCatching {
            RingtoneManager.getRingtone(ctx, uri)?.apply {
                audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
                if (Build.VERSION.SDK_INT >= 28) isLooping = true
                play()
            }
        }.getOrNull()
    }

    fun stop() {
        runCatching { ringtone?.stop() }
        ringtone = null
    }

    fun title(ctx: Context, uri: String?): String {
        if (uri == null) return "ברירת המחדל של המכשיר"
        return runCatching { RingtoneManager.getRingtone(ctx, Uri.parse(uri))?.getTitle(ctx) }
            .getOrNull() ?: "צליל מותאם"
    }

    fun pickerIntent(title: String, current: String?): Intent =
        Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
            putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_RINGTONE)
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
            putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, title)
            putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, current?.let { Uri.parse(it) })
        }
}
