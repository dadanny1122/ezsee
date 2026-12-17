package io.github.dadanny1122.ezsee

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.widget.RemoteViews
import java.util.Locale
import kotlin.math.abs

class GlowWidget : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (appWidgetId in appWidgetIds) {
            updateAppWidget(context, appWidgetManager, appWidgetId)
        }
    }
}

internal fun updateAppWidget(
    context: Context,
    appWidgetManager: AppWidgetManager,
    appWidgetId: Int
) {
    val batteryStatus = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val level = batteryStatus?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = batteryStatus?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
    val batteryPct = if (level >= 0 && scale > 0) (level * 100 / scale) else 0

    val tempRaw = batteryStatus?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
    val tempC = tempRaw / 10f

    val status = batteryStatus?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
    val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

    // 讀取即時電流 (微安 µA) 與電壓 (毫伏 mV) 計算功率 (W)
    val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    val currentUa = batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
    val voltageMv = batteryStatus?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0

    val powerText = if (currentUa != Int.MIN_VALUE && voltageMv > 0) {
        val watts = (abs(currentUa.toDouble()) / 1_000_000.0) * (voltageMv.toDouble() / 1_000.0)
        if (isCharging) String.format(Locale.US, " · +%.1fW", watts)
        else String.format(Locale.US, " · -%.1fW", watts)
    } else {
        ""
    }

    val statusText = if (isCharging) "⚡ CHARGING" else "● PIXEL 11 PRO"

    val views = RemoteViews(context.packageName, R.layout.glow_widget)
    views.setTextViewText(R.id.tv_battery_pct, "${batteryPct}%")
    views.setTextViewText(R.id.tv_battery_temp, String.format(Locale.US, "%.1f°C%s", tempC, powerText))
    views.setTextViewText(R.id.tv_status, statusText)

    val intent = Intent(context, GlowWidget::class.java).apply {
        action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
        putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, intArrayOf(appWidgetId))
    }
    val pendingIntent = PendingIntent.getBroadcast(
        context,
        appWidgetId,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
    views.setOnClickPendingIntent(R.id.widget_root, pendingIntent)

    appWidgetManager.updateAppWidget(appWidgetId, views)
}