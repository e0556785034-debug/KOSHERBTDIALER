package com.kosher.btdialer

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import android.widget.Toast

object Widgets {
    fun updateAll(ctx: Context) {
        runCatching { StatusWidget.update(ctx) }
        runCatching { FavoritesWidget.update(ctx) }
        runCatching { QuickWidget.update(ctx) }
    }

    fun ids(ctx: Context, cls: Class<*>): IntArray =
        AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, cls))

    fun openApp(ctx: Context, tab: Int = 0): PendingIntent = PendingIntent.getActivity(
        ctx, 100 + tab,
        Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, tab)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    fun dialAction(ctx: Context, code: Int, number: String?, redial: Boolean = false): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, code,
            Intent(ctx, ActionReceiver::class.java)
                .setAction(if (redial) ActionReceiver.ACTION_REDIAL else ActionReceiver.ACTION_DIAL)
                .putExtra(ActionReceiver.EXTRA_NUMBER, number),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}

/** ווידג'ט מצב: טלפון מחובר, קליטה, סוללה, מפעיל */
class StatusWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) = update(ctx)

    companion object {
        fun update(ctx: Context) {
            val ids = Widgets.ids(ctx, StatusWidget::class.java)
            if (ids.isEmpty()) return
            val rv = RemoteViews(ctx.packageName, R.layout.widget_status)
            rv.setTextViewText(R.id.w_device,
                if (CallStore.connected) CallStore.deviceName ?: "טלפון מחובר" else "לא מחובר")
            rv.setTextViewText(R.id.w_operator, CallStore.operator ?: "חייגן בלוטות'")
            rv.setImageViewBitmap(R.id.w_signal, Gauges.signalBitmap(ctx, if (CallStore.connected) CallStore.signal else -1))
            rv.setImageViewBitmap(R.id.w_battery, Gauges.batteryBitmap(ctx, if (CallStore.connected) CallStore.battery else -1))
            rv.setTextViewText(R.id.w_battery_text,
                if (CallStore.connected) Gauges.batteryText(CallStore.battery) else "")
            rv.setOnClickPendingIntent(R.id.w_root, Widgets.openApp(ctx))
            AppWidgetManager.getInstance(ctx).updateAppWidget(ids, rv)
        }
    }
}

/** ווידג'ט מועדפים: 4 אנשי קשר עם תמונה – לחיצה מחייגת */
class FavoritesWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) = update(ctx)

    companion object {
        private val slots = listOf(
            Triple(R.id.fav0, R.id.fav0_photo, R.id.fav0_name),
            Triple(R.id.fav1, R.id.fav1_photo, R.id.fav1_name),
            Triple(R.id.fav2, R.id.fav2_photo, R.id.fav2_name),
            Triple(R.id.fav3, R.id.fav3_photo, R.id.fav3_name))

        fun update(ctx: Context) {
            val ids = Widgets.ids(ctx, FavoritesWidget::class.java)
            if (ids.isEmpty()) return
            val rv = RemoteViews(ctx.packageName, R.layout.widget_favorites)
            val favs = Contacts.favorites(ctx).take(4)
            val size = (56 * ctx.resources.displayMetrics.density).toInt()
            slots.forEachIndexed { i, (box, photo, name) ->
                val c = favs.getOrNull(i)
                if (c == null) {
                    rv.setViewVisibility(box, View.GONE)
                } else {
                    rv.setViewVisibility(box, View.VISIBLE)
                    rv.setImageViewBitmap(photo, Contacts.avatar(ctx, c, c.name, size))
                    rv.setTextViewText(name, c.name)
                    rv.setOnClickPendingIntent(box, Widgets.dialAction(ctx, 200 + i, c.number))
                }
            }
            rv.setViewVisibility(R.id.fav_empty, if (favs.isEmpty()) View.VISIBLE else View.GONE)
            rv.setOnClickPendingIntent(R.id.fav_empty, Widgets.openApp(ctx, 1))
            AppWidgetManager.getInstance(ctx).updateAppWidget(ids, rv)
        }
    }
}

/** ווידג'ט מהיר: פתיחת החייגן וחיוג חוזר */
class QuickWidget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) = update(ctx)

    companion object {
        fun update(ctx: Context) {
            val ids = Widgets.ids(ctx, QuickWidget::class.java)
            if (ids.isEmpty()) return
            val rv = RemoteViews(ctx.packageName, R.layout.widget_quick)
            val last = CallLog.all(ctx).firstOrNull { it.type == CallLog.OUT }
            val lastName = last?.let { Contacts.findByNumber(ctx, it.number)?.name ?: it.number }
            rv.setTextViewText(R.id.q_last, lastName ?: "—")
            rv.setOnClickPendingIntent(R.id.q_dial, Widgets.openApp(ctx, 0))
            rv.setOnClickPendingIntent(R.id.q_redial, Widgets.dialAction(ctx, 300, null, redial = true))
            AppWidgetManager.getInstance(ctx).updateAppWidget(ids, rv)
        }
    }
}

/** חיוג מתוך ווידג'ט */
class ActionReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_DIAL = "com.kosher.btdialer.DIAL"
        const val ACTION_REDIAL = "com.kosher.btdialer.REDIAL"
        const val EXTRA_NUMBER = "number"
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        val number = when (intent.action) {
            ACTION_DIAL -> intent.getStringExtra(EXTRA_NUMBER)
            ACTION_REDIAL -> CallLog.all(ctx).firstOrNull { it.type == CallLog.OUT }?.number
            else -> null
        }
        if (number.isNullOrBlank()) {
            Toast.makeText(ctx, "אין מספר לחיוג", Toast.LENGTH_SHORT).show(); return
        }
        val c = CallStore.controller
        if (c == null || !CallStore.connected) {
            runCatching { HfpService.start(ctx) }
            Toast.makeText(ctx, "אין טלפון מחובר", Toast.LENGTH_SHORT).show()
            return
        }
        if (!c.dial(number)) Toast.makeText(ctx, "החיוג נכשל", Toast.LENGTH_SHORT).show()
    }
}
