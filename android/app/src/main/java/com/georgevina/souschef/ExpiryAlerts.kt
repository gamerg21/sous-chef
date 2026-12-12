package com.georgevina.souschef

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.edit
import java.time.*
import java.time.temporal.ChronoUnit

internal data class ExpiryNotice(val title: String, val body: String)

internal fun expiryNotice(stock: List<Food>, day: LocalDate, window: Int): ExpiryNotice? {
    val items = stock.filter { it.useSoon(day, window) && it.expires!! >= day.minusDays(1) }
        .sortedWith(compareBy({ it.expires }, { it.name.lowercase() }))
    if (items.isEmpty()) return null
    val text = items.take(3).groupBy { ChronoUnit.DAYS.between(day, it.expires) }
        .entries.joinToString("; ") { (days, group) ->
            val names = group.map { it.name }
            val list = when (names.size) {
                1 -> names.first()
                2 -> names.joinToString(" and ")
                else -> names.dropLast(1).joinToString() + ", and " + names.last()
            }
            val verb = if (names.size > 1) "expire" else "expires"
            list + when (days) {
                -1L -> " expired yesterday"
                0L -> " $verb today"
                1L -> " $verb tomorrow"
                else -> " $verb in $days days"
            }
        }.replaceFirstChar { it.uppercase() }
    return ExpiryNotice(if (items.size == 1) "Use it up" else "Use up ${items.size} items",
        text + if (items.size > 3) " (+${items.size - 3} more)." else ".")
}

// Schedule only the next eligible local day. Re-read the selected database on
// delivery, so a delayed alarm never carries names or a previous kitchen's list.
internal fun nextExpiry(stock: List<Food>, window: Int, time: LocalTime, now: ZonedDateTime,
                        sent: String?): ZonedDateTime? {
    val today = now.toLocalDate()
    val first = if (today.atTime(time).atZone(now.zone) > now && today.toString() != sent)
        today else today.plusDays(1)
    return stock.asSequence().filter { !it.shopping && !it.out }.mapNotNull { it.expires }
        .filter { it >= first.minusDays(1) }
        .minOrNull()?.let { maxOf(first, it.minusDays(window.toLong())).atTime(time).atZone(now.zone) }
}

internal object ExpiryAlerts {
    const val TICK = "com.georgevina.souschef.EXPIRY"
    const val OPEN = "com.georgevina.souschef.USE_SOON"
    const val CHANNEL = "pantry-expiry"
    private const val ID = 301

    fun available(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED) return false
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        return manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun sync(context: Context, deliver: Boolean = false) {
        try { refresh(context, deliver, ZonedDateTime.now()) }
        catch (_: RuntimeException) { /* Notification or storage access can change in the background. */ }
    }

    @Synchronized
    internal fun refresh(context: Context, deliver: Boolean, now: ZonedDateTime) {
        val prefs = context.getSharedPreferences("pantry", Context.MODE_PRIVATE)
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val alarm = context.getSystemService(AlarmManager::class.java) ?: return
        val tick = PendingIntent.getBroadcast(context, ID, Intent(context, TimerReceiver::class.java).setAction(TICK),
            PendingIntent.FLAG_IMMUTABLE)
        alarm.cancel(tick)
        if (!prefs.getBoolean("remind", false) || !available(context)) {
            manager.cancel(ID)
            return
        }
        val key = KitchenSelection(context).current()
        val file = key?.database ?: "kitchen.db"
        val stock = if (context.getDatabasePath(file).exists())
            KitchenStore(context, key).use { it.items() } else emptyList()
        val time = LocalTime.ofSecondOfDay(prefs.getInt("minute", 540) * 60L)
        val window = prefs.getInt("days", 3)
        val day = now.toLocalDate()
        val notice = expiryNotice(stock, day, window)
        var sent = prefs.getString("sent", null)
        if (notice == null || file != prefs.getString("noticeKitchen", null)) manager.cancel(ID)
        if (deliver && notice != null && sent != day.toString() && now >= day.atTime(time).atZone(now.zone)) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Expiry reminders",
                NotificationManager.IMPORTANCE_DEFAULT))
            val open = PendingIntent.getActivity(context, ID, Intent(context, MainActivity::class.java).setAction(OPEN),
                PendingIntent.FLAG_IMMUTABLE)
            val notification = Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.pantry)
                .setContentTitle(notice.title).setContentText(notice.body)
                .setStyle(Notification.BigTextStyle().bigText(notice.body)).setContentIntent(open)
                .setAutoCancel(true).setVisibility(Notification.VISIBILITY_PRIVATE)
                .setTimeoutAfter(Duration.between(now, day.plusDays(1).atStartOfDay(now.zone)).toMillis())
                .build()
            manager.notify(ID, notification)
            sent = day.toString()
            prefs.edit { putString("sent", sent); putString("noticeKitchen", file) }
        }
        nextExpiry(stock, window, time, now, sent)?.let {
            alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, it.toInstant().toEpochMilli(), tick)
        }
    }
}
