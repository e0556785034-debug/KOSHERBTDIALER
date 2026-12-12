package com.kosher.btdialer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** הפעלה אוטומטית עם הדלקת הנגן / הרכב */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        runCatching { HfpService.start(context) }
    }
}
