package com.georgevina.souschef

import android.app.*
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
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

private fun LocalDate.fireAt(time: LocalTime, zone: ZoneId): ZonedDateTime {
    val local = atTime(time)
    // During a spring gap the first available minute is the next valid
    // reminder time. During an overlap use the first occurrence only.
    val transition = zone.rules.getTransition(local)
    return (if (transition?.isGap == true) transition.dateTimeAfter else local).atZone(zone)
}

// Schedule only the next eligible local day. Re-read the selected database on
// delivery, so a delayed alarm never carries names or a previous kitchen's list.
internal fun nextExpiry(stock: List<Food>, window: Int, time: LocalTime, now: ZonedDateTime,
                        sent: String?): ZonedDateTime? {
    val today = now.toLocalDate()
    val first = if (today.fireAt(time, now.zone) > now && today.toString() != sent)
        today else today.plusDays(1)
    return stock.asSequence().filter { !it.shopping && !it.out }.mapNotNull { it.expires }
        .filter { it >= first.minusDays(1) }
        .minOrNull()?.let { maxOf(first, it.minusDays(window.toLong())).fireAt(time, now.zone) }
}

internal object ExpiryAlerts {
    const val TICK = "com.georgevina.souschef.EXPIRY"
    const val OPEN = "com.georgevina.souschef.USE_SOON"
    const val CHANNEL = "pantry-expiry"
    private const val ID = 301

    fun available(context: Context) = context.alertAccess().canRemind

    fun sync(context: Context, deliver: Boolean = false) {
        try { refresh(context, deliver, ZonedDateTime.now()) }
        catch (_: RuntimeException) { /* Notification or storage access can change in the background. */ }
    }

    internal fun notification(context: Context, scope: String, notice: ExpiryNotice, now: ZonedDateTime,
                              activity: Class<out Activity> = MainActivity::class.java): Notification {
        fun open(link: KitchenLink): PendingIntent {
            val intent = link.intent(context).setClass(context, activity)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(KitchenRequest.SCOPE, scope)
            // The two URI paths distinguish the actions. Retire previous
            // tokens instead of retargeting an old tap to a new household.
            return PendingIntent.getActivity(context, ID, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT)
        }
        val tomorrow = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
        return Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.pantry)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setContentTitle(notice.title).setContentText(notice.body)
            .setStyle(Notification.BigTextStyle().bigText(notice.body))
            .setContentIntent(open(KitchenLink.UseItUp))
            .addAction(Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(context, R.drawable.pantry),
                "Show in Pantry", open(KitchenLink.UseSoon)).build())
            .setAutoCancel(true).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setTimeoutAfter(Duration.between(now, tomorrow).toMillis())
            .build()
    }

    // Selection changes can precede a long browser callback. Remove the
    // previous household's reminder while the selection lock is still held.
    fun selectionChanged(context: Context, source: KitchenSource?) {
        val prefs = context.getSharedPreferences("pantry", Context.MODE_PRIVATE)
        val previous = prefs.getString("noticeKitchen", null) ?: return
        if (previous != (source?.database ?: "kitchen.db")) {
            runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(ID) }
        }
    }

    internal fun refresh(context: Context, deliver: Boolean, now: ZonedDateTime) = synchronized(KitchenWidgets) {
        refreshSelected(context, deliver, now)
    }

    private fun refreshSelected(context: Context, deliver: Boolean, now: ZonedDateTime) {
        val prefs = context.getSharedPreferences("pantry", Context.MODE_PRIVATE)
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val alarm = context.getSystemService(AlarmManager::class.java) ?: return
        val tick = PendingIntent.getBroadcast(context, ID, Intent(context, TimerReceiver::class.java).setAction(TICK),
            PendingIntent.FLAG_IMMUTABLE)
        if (!prefs.getBoolean("remind", false) || !available(context)) {
            alarm.cancel(tick)
            manager.cancel(ID)
            if (prefs.contains("scheduled")) prefs.edit { putString("scheduled", "") }
            return
        }
        // As for widgets, a broadcast must never create, migrate or repair
        // a kitchen. On a failed read clear stale names and leave any
        // existing alarm in place for another chance to read the database.
        val key: KitchenSource?
        val stock: List<Food>
        try {
            key = KitchenSelection(context).current()
            val path = context.getDatabasePath(key?.database ?: "kitchen.db")
            stock = if (!path.isFile) emptyList() else
                SQLiteDatabase.openDatabase(path.path, null, SQLiteDatabase.OPEN_READONLY) { }.use { it.foodRows() }
        } catch (_: Exception) {
            manager.cancel(ID)
            return
        }
        val file = key?.database ?: "kitchen.db"
        val minute = prefs.getInt("minute", 540)
        val time = LocalTime.ofSecondOfDay(minute * 60L)
        val window = prefs.getInt("days", 3)
        val day = now.toLocalDate()
        val notice = expiryNotice(stock, day, window)
        var sent = prefs.getString("sent", null)
        if (notice == null || file != prefs.getString("noticeKitchen", null) || sent != day.toString()) {
            manager.cancel(ID)
        } else {
            // Remove a stale list after edits without reposting a dismissed
            // reminder or retaining another copy of the food names.
            val active = manager.activeNotifications.firstOrNull { it.id == ID }?.notification
            if (active != null && (active.extras.getString(Notification.EXTRA_TEXT) != notice.body ||
                    active.extras.getString(Notification.EXTRA_TITLE) != notice.title)) manager.cancel(ID)
        }
        // An inexact alarm may still be pending when the app resumes or
        // stock changes after the chosen minute. Honor that day's schedule
        // once. Merely enabling reminders late must not send a catch-up.
        fun slot(date: LocalDate) = "$file/$date/$minute"
        val scheduled = prefs.getString("scheduled", null)
        // Only older installs have a pending broadcast without a saved slot.
        val due = scheduled == slot(day) || (deliver && scheduled == null)
        if (due && notice != null && sent != day.toString() && now >= day.fireAt(time, now.zone)) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Expiry reminders",
                NotificationManager.IMPORTANCE_DEFAULT))
            manager.notify(ID, notification(context, key?.database ?: "local", notice, now))
            sent = day.toString()
            prefs.edit { putString("sent", sent); putString("noticeKitchen", file) }
        }
        val next = nextExpiry(stock, window, time, now, sent)
        if (next == null) alarm.cancel(tick)
        else alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.toInstant().toEpochMilli(), tick)
        prefs.edit { putString("scheduled", next?.let { slot(it.toLocalDate()) }.orEmpty()) }
    }
}
