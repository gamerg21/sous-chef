package com.georgevina.souschef

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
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

// These columns have existed since the first Android kitchen. A package
// update can wake the receiver before the app has upgraded the database.
// Read only the stock needed here. Ignore a malformed lot without hiding
// valid items or rewriting a single row.
private fun SQLiteDatabase.reminderStock(): List<Food> = rawQuery(
    "SELECT id,name,quantity,expires FROM food WHERE shopping=0 AND expires IS NOT NULL ORDER BY id", null
).use { cursor ->
    buildList {
        while (cursor.moveToNext()) {
            val quantity = cursor.getString(2)?.toBigDecimalOrNull() ?: continue
            if (quantity.signum() <= 0) continue
            val expires = try { LocalDate.parse(cursor.getString(3)) }
                catch (_: java.time.format.DateTimeParseException) { continue }
            add(Food(id = cursor.getString(0), name = cursor.getString(1), quantity = quantity, expires = expires))
        }
    }
}

internal object ExpiryAlerts {
    const val TICK = "com.georgevina.souschef.EXPIRY"
    const val OPEN = "com.georgevina.souschef.USE_SOON"
    const val CHANNEL = "pantry-expiry"
    private const val ID = 301
    private const val RETRY_AT = "expiryRetryAt"
    private const val RETRY_MINUTES = "expiryRetryMinutes"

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

    // A delivered one-shot alarm has already been consumed. On a failed
    // read, retry without advancing the stored kitchen/day/minute. App
    // resumes must not keep pushing out a pending retry. Back off persistent
    // failures and never move a near-term reminder past its chosen minute.
    private fun retryRead(prefs: SharedPreferences, alarm: AlarmManager, tick: PendingIntent,
                          now: ZonedDateTime, time: LocalTime) {
        val current = now.toInstant().toEpochMilli()
        val previous = prefs.getLong(RETRY_AT, 0L)
        val waiting = previous > current && previous <= current + Duration.ofHours(6).toMillis()
        val minutes = prefs.getInt(RETRY_MINUTES, 15).coerceIn(15, 360)
        val retry = if (waiting) previous else now.plusMinutes(minutes.toLong()).toInstant().toEpochMilli()
        val today = now.toLocalDate()
        val target = today.fireAt(time, now.zone).takeIf { it > now } ?: today.plusDays(1).fireAt(time, now.zone)
        val at = minOf(retry, target.toInstant().toEpochMilli())
        alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, tick)
        prefs.edit {
            putLong(RETRY_AT, at)
            if (!waiting && at == retry) putInt(RETRY_MINUTES, (minutes * 4).coerceAtMost(360))
            // A retry cannot stand in for a legacy delivery with no scope.
            if (!prefs.contains("scheduled")) putString("scheduled", "")
        }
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
            if (prefs.contains("scheduled") || prefs.contains(RETRY_AT)) prefs.edit {
                putString("scheduled", "")
                remove(RETRY_AT)
                remove(RETRY_MINUTES)
            }
            return
        }
        val minute = prefs.getInt("minute", 540)
        val time = LocalTime.ofSecondOfDay(minute * 60L)
        // A broadcast may not create, migrate or repair a kitchen.
        val key: KitchenSource?
        val stock: List<Food>
        try {
            key = KitchenSelection(context).current()
            val path = context.getDatabasePath(key?.database ?: "kitchen.db")
            stock = if (!path.isFile) {
                // A new kitchen may not have a file yet. Only retry a
                // missing file if this very kitchen had an armed reminder.
                check(prefs.getString("scheduled", null)?.startsWith(path.name + "/") != true)
                emptyList()
            } else SQLiteDatabase.openDatabase(path.path, null, SQLiteDatabase.OPEN_READONLY) { }.use {
                it.reminderStock()
            }
        } catch (_: Exception) {
            manager.cancel(ID)
            retryRead(prefs, alarm, tick, now, time)
            return
        }
        val file = key?.database ?: "kitchen.db"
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
        prefs.edit {
            putString("scheduled", next?.let { slot(it.toLocalDate()) }.orEmpty())
            remove(RETRY_AT)
            remove(RETRY_MINUTES)
        }
    }
}
