package com.georgevina.souschef

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.os.Build
import android.provider.Settings
import androidx.core.content.edit
import kotlin.concurrent.thread

internal object TimerAlerts {
    const val TICK = "com.georgevina.souschef.COOK_TIMER_DUE"
    const val OPEN = "com.georgevina.souschef.OPEN_TIMER"
    const val TIMER_ID = "timer"
    const val DONE = "cook-finished"
    const val RUNNING = "cook-countdown"
    private const val COUNTDOWN_ID = 201
    private const val ALERT_ID = 202

    fun enabled(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            return false
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        return manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(DONE)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun exact(context: Context) = Build.VERSION.SDK_INT < 31 ||
        context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true

    private fun resume(context: Context, timer: CookTimer): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).setAction(OPEN)
            .putExtra(TIMER_ID, timer.id)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(context, timer.id.hashCode(), intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun notice(context: Context, channel: String, timer: CookTimer, recipe: String) =
        Notification.Builder(context, channel).setSmallIcon(R.drawable.timer)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(resume(context, timer)).setWhen(timer.ends).setContentText(recipe)

    // Notifications are a projection of committed data. A delayed broadcast
    // contains no recipe or household data and always checks the active kitchen.
    @Synchronized
    fun refresh(context: Context, now: Long = System.currentTimeMillis()) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val alarm = context.getSystemService(AlarmManager::class.java) ?: return
        val tick = PendingIntent.getBroadcast(context, 0, Intent(context, TimerReceiver::class.java).setAction(TICK),
            PendingIntent.FLAG_IMMUTABLE)
        val prefs = context.getSharedPreferences("cook-notices", Context.MODE_PRIVATE)
        val delivered = prefs.getStringSet("delivered", emptySet()).orEmpty()
        var title = ""
        val timers = try {
            val key = KitchenSelection(context).current()
            val file = context.getDatabasePath(key?.database ?: "kitchen.db")
            if (!file.exists() || !enabled(context)) emptyList() else KitchenStore(context, key).use { db ->
                val session = db.cookSession(now) ?: return@use emptyList()
                if (session.timers.isEmpty()) return@use emptyList()
                title = db.readableDatabase.rawQuery("SELECT data FROM recipes WHERE id=?",
                    arrayOf(session.recipeId)).use { cursor ->
                    if (!cursor.moveToFirst()) null else RecipeCodec.decode(cursor.getString(0)).title
                } ?: return@use emptyList()
                session.timers.ordered(now)
            }
        } catch (_: Exception) {
            emptyList()
        }
        val done = timers.filter { it.ends <= now }
        val ids = done.mapTo(mutableSetOf()) { it.id }
        for (id in delivered - ids) manager.cancel(id, ALERT_ID)
        val next = timers.firstOrNull { it.ends > now }
        if (next == null) {
            alarm.cancel(tick)
            manager.cancel(COUNTDOWN_ID)
        } else {
            // One pending alarm for the nearest deadline. The receiver drains
            // all due timers before scheduling the next one.
            try {
                if (exact(context)) alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.ends, tick)
                else alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.ends, tick)
            } catch (_: SecurityException) {
                alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.ends, tick)
            }
        }
        if (timers.isNotEmpty()) {
            manager.createNotificationChannel(NotificationChannel(RUNNING, "Cooking countdowns",
                NotificationManager.IMPORTANCE_LOW))
            manager.createNotificationChannel(NotificationChannel(DONE, "Finished cooking timers",
                NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true)
                setSound(Settings.System.DEFAULT_ALARM_ALERT_URI,
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
            })
            if (next != null) {
                val others = timers.size - done.size - 1
                val suffix = if (others > 0) " · +$others more" else ""
                val notification = notice(context, RUNNING, next, title)
                    .setContentTitle(next.label + suffix).setUsesChronometer(true).setChronometerCountDown(true)
                    .setOngoing(true).setOnlyAlertOnce(true).setTimeoutAfter(next.ends - now).build()
                manager.notify(COUNTDOWN_ID, notification)
            }
            for (timer in done) {
                // Don't replay hours-old alerts after a reboot or account switch.
                if (timer.id in delivered || now - timer.ends > 600_000L) continue
                val notification = notice(context, DONE, timer, title)
                    .setContentTitle("${timer.label} done").setCategory(Notification.CATEGORY_ALARM)
                    .setAutoCancel(true).setTimeoutAfter(3_600_000L).build()
                manager.notify(timer.id, ALERT_ID, notification)
            }
        }
        if (ids != delivered) prefs.edit { putStringSet("delivered", ids) }
    }

    // Access may have been revoked between checking it and posting a notice.
    // A notification failure must never turn a successful pantry save into an error.
    fun sync(context: Context) {
        try { refresh(context) } catch (_: RuntimeException) { /* In-app deadlines remain authoritative. */ }
    }
}

class TimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            KitchenWidgets.TICK, ExpiryAlerts.TICK, Intent.ACTION_TIMEZONE_CHANGED,
            TimerAlerts.TICK, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED, AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> Unit
            else -> return
        }
        val result = goAsync()
        thread(name = "Cook timer alerts") {
            try {
                if (intent.action != TimerAlerts.TICK && intent.action != ExpiryAlerts.TICK)
                    KitchenWidgets.refresh(context.applicationContext)
                if (intent.action == KitchenWidgets.TICK) return@thread
                if (intent.action != ExpiryAlerts.TICK) TimerAlerts.sync(context.applicationContext)
                if (intent.action != TimerAlerts.TICK)
                    ExpiryAlerts.sync(context.applicationContext, intent.action == ExpiryAlerts.TICK)
            } finally { result.finish() }
        }
    }
}
