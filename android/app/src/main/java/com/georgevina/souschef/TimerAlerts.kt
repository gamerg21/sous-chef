package com.georgevina.souschef

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.edit
import androidx.core.net.toUri
import java.util.UUID
import kotlin.concurrent.thread

// One immutable identity for the lifetime of a deadline. The notification
// host needs no recipe name or household identifier in a pending intent.
internal data class TimerTarget(val id: String, val address: Uri?) {
    fun matches(scope: String, session: CookSession): Boolean {
        val timer = session.timers.singleOrNull { it.id == id } ?: return false
        // Older installed countdowns only supplied the randomly generated ID.
        return address == null || address == forTimer(scope, session.recipeId, timer).address
    }

    companion object {
        fun forTimer(scope: String, recipe: String, timer: CookTimer): TimerTarget {
            val key = UUID.nameUUIDFromBytes("$scope/$recipe/${timer.id}/${timer.ends}".toByteArray())
            return TimerTarget(timer.id, "souschef-timer://deadline/$key".toUri())
        }
    }
}

internal object TimerAlerts {
    const val TICK = "com.georgevina.souschef.COOK_TIMER_DUE"
    const val STOP = "com.georgevina.souschef.STOP_COOK_ALERT"
    const val OPEN = "com.georgevina.souschef.OPEN_TIMER"
    const val TIMER_ID = "timer"
    const val DONE = "cook-finished"
    const val RUNNING = "cook-countdown"
    private const val COUNTDOWN_ID = 201
    private const val ALERT_ID = 202

    fun exact(context: Context) = Build.VERSION.SDK_INT < 31 ||
        context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true

    private const val WINDOW = 600_000L
    private const val REPEAT = "repeat-sound"
    private const val LIVE = "live-countdown"
    private const val CLOCK = "lock-screen-clock"
    private const val ARMED = "armed"
    private const val KITCHEN = "kitchen"
    private const val MUTED = "muted"

    private fun preferences(context: Context) =
        context.getSharedPreferences("cook-notices", Context.MODE_PRIVATE)

    fun liveCountdown(context: Context) = preferences(context).getBoolean(LIVE, false)

    fun showLiveCountdown(context: Context, enabled: Boolean) {
        preferences(context).edit { putBoolean(LIVE, enabled) }
    }

    fun lockScreenClock(context: Context) = preferences(context).getBoolean(CLOCK, false)

    @Synchronized
    fun showLockScreenClock(context: Context, enabled: Boolean) {
        preferences(context).edit { putBoolean(CLOCK, enabled) }
        // Withdraw the old public clock before the asynchronous refresh.
        // Keep the finished alerts and scheduled deadlines intact.
        if (!enabled) runCatching {
            context.getSystemService(NotificationManager::class.java)?.cancel(COUNTDOWN_ID)
        }
    }

    fun repeating(context: Context) = preferences(context).getBoolean(REPEAT, false)

    @Synchronized
    fun repeatSound(context: Context, enabled: Boolean) {
        preferences(context).edit { putBoolean(REPEAT, enabled) }
        if (!enabled) runCatching {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return@runCatching
            for (active in manager.activeNotifications) {
                if (active.id == ALERT_ID && active.notification.channelId == DONE &&
                    active.notification.flags and Notification.FLAG_INSISTENT != 0)
                    manager.cancel(active.tag, ALERT_ID)
            }
        }
    }

    private fun resume(context: Context, target: TimerTarget): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).setAction(OPEN).setData(target.address)
            .putExtra(TIMER_ID, target.id)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
    }

    private fun stop(context: Context, target: TimerTarget): PendingIntent {
        val intent = Intent(context, TimerReceiver::class.java).setAction(STOP).setData(target.address)
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
    }

    // Stop only silences the alert, leaving the timer marked Done in Cook.
    // A stale notification cannot address a different timer or deadline.
    fun silence(context: Context, address: Uri?) {
        if (address == null) return
        runCatching {
            context.getSystemService(NotificationManager::class.java)?.cancel(address.toString(), ALERT_ID)
        }
    }

    private fun notice(context: Context, channel: String, timer: CookTimer, recipe: String, target: TimerTarget) =
        Notification.Builder(context, channel).setSmallIcon(R.drawable.timer)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(resume(context, target)).setWhen(timer.ends).setContentText(recipe)

    // Build the redacted version from a deadline alone. Never clone the
    // private countdown with its recipe, custom labels, views or actions.
    private fun publicClock(context: Context, deadline: Long, now: Long): Notification =
        Notification.Builder(context, RUNNING)
            .setSmallIcon(R.drawable.timer)
            .setContentTitle(context.getString(R.string.timer_running))
            .setContentText(timerFinishTime(context, deadline))
            .setWhen(deadline).setShowWhen(true)
            .setUsesChronometer(true).setChronometerCountDown(true)
            .setLocalOnly(true).setOngoing(true).setOnlyAlertOnce(true)
            .setTimeoutAfter(deadline - now).build()

    internal fun countdownNotice(context: Context, recipe: String, timers: List<CookTimer>,
                                 target: TimerTarget, now: Long, elapsed: Long): Notification {
        val next = timers.first()
        val others = timers.size - 1
        val suffix = if (others > 0) " · " + context.resources.getQuantityString(R.plurals.timer_more, others, others) else ""
        val title = next.label + suffix
        if (liveCountdown(context) && canPromoteCountdown(context)) {
            return liveNotice(context, recipe, timers, target, now, title)
        }
        // Give each view a single live clock. A system header chronometer
        // alongside a custom clock can disagree after a wall-clock change.
        return notice(context, RUNNING, next, recipe, target)
            .apply { if (lockScreenClock(context)) setPublicVersion(publicClock(context, next.ends, now)) }
            .setContentTitle(title).setShowWhen(false)
            .setStyle(Notification.DecoratedCustomViewStyle())
            .setCustomContentView(timerBoard(context, recipe, timers, now, elapsed, title))
            .setCustomBigContentView(timerBoard(context, recipe, timers, now, elapsed))
            .setOngoing(true).setOnlyAlertOnce(true).setTimeoutAfter(next.ends - now).build()
    }

    // Live Updates require a standard template. Android owns the running
    // clock, even after process exit. Give secondary timers fixed finish
    // times so the chip and expanded text never disagree about seconds.
    internal fun liveNotice(context: Context, recipe: String, timers: List<CookTimer>,
                            target: TimerTarget, now: Long, title: String): Notification {
        val next = timers.first()
        val details = buildString {
            append(recipe.take(160)).append(" · ").append(timerFinishTime(context, next.ends))
            val shown = if (timers.size > 3) 2 else timers.size
            for (timer in timers.subList(1, shown)) {
                append('\n').append(timer.label.take(120)).append(" · ")
                append(if (timer.ends > now) timerFinishTime(context, timer.ends) else context.getString(R.string.timer_done))
            }
            val hidden = timers.size - shown
            if (hidden > 0) append('\n').append(context.resources.getQuantityString(R.plurals.timer_more, hidden, hidden))
        }
        return notice(context, RUNNING, next, recipe, target)
            .apply { if (lockScreenClock(context)) setPublicVersion(publicClock(context, next.ends, now)) }
            .setContentTitle(title).setOngoing(true).setOnlyAlertOnce(true)
            .setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
            .setStyle(Notification.BigTextStyle().bigText(details))
            .addExtras(android.os.Bundle().apply { putBoolean(REQUEST_LIVE, true) })
            .setTimeoutAfter(next.ends - now).build()
    }

    internal fun finishedNotice(context: Context, timer: CookTimer, recipe: String,
                                target: TimerTarget, now: Long): Notification {
        // Late delivery after a reboot must not start a repeating alarm.
        val repeat = repeating(context) && now - timer.ends in 0L..60_000L
        val icon = Icon.createWithResource(context, R.drawable.timer)
        return notice(context, DONE, timer, recipe, target)
            .setContentTitle("${timer.label} done").setCategory(Notification.CATEGORY_ALARM)
            .setSubText(timerFinishTime(context, timer.ends)).setShowWhen(false)
            .addAction(Notification.Action.Builder(icon, context.getString(R.string.timer_stop), stop(context, target)).build())
            .addAction(Notification.Action.Builder(icon, context.getString(R.string.timer_open), resume(context, target)).build())
            .setAutoCancel(true).setTimeoutAfter(if (repeat) 300_000L else 3_600_000L).build().apply {
                if (repeat) flags = flags or Notification.FLAG_INSISTENT
            }
    }

    private data class Schedule(val scope: String, val recipe: String, val title: String, val timers: List<CookTimer>) {
        fun target(timer: CookTimer) = TimerTarget.forTimer(scope, recipe, timer)
    }

    // A broadcast may arrive before the first app launch after an update.
    // Read both rows in one snapshot, without migrating, creating or
    // repairing the kitchen. Schema 6 was the first to have timers.
    private fun SQLiteDatabase.schedule(scope: String, now: Long): Schedule? {
        if (version < 6) return null
        return rawQuery("""SELECT c.recipeId, c.timers, r.data FROM cook c
            JOIN recipes r ON r.id = c.recipeId""", null).use { row ->
            if (!row.moveToFirst()) return@use null
            val timers = CookTimer.decode(row.getString(1))
            if (timers.isEmpty()) return@use null
            val labels = timers.displayLabels()
            val display = timers.map { it.copy(label = labels.getValue(it.id)) }
            Schedule(scope, row.getString(0), org.json.JSONObject(row.getString(2)).getString("title"), display.ordered(now))
        }
    }

    // Called under the selection lock. A browser or server callback may
    // never return after the switch. Replace the old kitchen's notifications
    // here, including pre-upgrade finished alerts with no stored scope.
    fun selectionChanged(context: Context, source: KitchenSource?) {
        val prefs = preferences(context)
        val previous = prefs.getString(KITCHEN, null)
        if (previous != (source?.database ?: "local") &&
            (previous != null || !prefs.getStringSet("delivered", null).isNullOrEmpty())) sync(context)
    }

    // Synchronize with the selection write so a late receiver cannot
    // publish another household's cooking session after a switch.
    fun refresh(context: Context, now: Long = System.currentTimeMillis()) = synchronized(KitchenWidgets) {
        refreshSelected(context, now)
    }

    @Synchronized
    private fun refreshSelected(context: Context, now: Long) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val access = context.alertAccess()
        val elapsed = android.os.SystemClock.elapsedRealtime()
        val alarm = context.getSystemService(AlarmManager::class.java) ?: return
        fun tick(code: Int) = PendingIntent.getBroadcast(context, code,
            Intent(context, TimerReceiver::class.java).setAction(TICK), PendingIntent.FLAG_IMMUTABLE)
        val primary = tick(0)
        val backup = if (Build.VERSION.SDK_INT >= 31) tick(1) else null
        val prefs = preferences(context)
        val delivered = prefs.getStringSet("delivered", emptySet()).orEmpty()
        val recent = prefs.getStringSet("recent", emptySet()).orEmpty()
        // Remember delivery through a kitchen switch or temporary loss of
        // notification permission. Only opaque deadlines live in preferences.
        val seen = recent.filterTo(mutableSetOf()) {
            val deadline = it.substringBefore('|').toLongOrNull()
            deadline != null && deadline >= now - WINDOW
        }
        // While alerts are blocked no receiver may run at the deadline.
        // On resuming, retire only those exact deadlines which elapsed.
        // A replacement timer or a different kitchen can share the same time.
        val previouslyMuted = prefs.getStringSet(MUTED, emptySet()).orEmpty()
        val muted = mutableSetOf<String>()
        for (token in previouslyMuted) {
            val end = token.substringBefore('|').toLongOrNull() ?: continue
            if (end in (now - WINDOW)..now) seen.add(token)
            if (end > now && !access.canFinish) muted.add(token)
        }
        val armed = prefs.getStringSet(ARMED, emptySet()).orEmpty()
        val previous = prefs.getString(KITCHEN, null)
        var scope: String? = null
        var failed = false
        val enabled = access.canFinish || access.canCountDown
        val saved = try {
            val key = KitchenSelection(context).current()
            val current = key?.database ?: "local"
            scope = current
            val file = context.getDatabasePath(key?.database ?: "kitchen.db")
            if (file.isFile) {
                SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY) { }.use { it.schedule(current, now) }
            } else {
                failed = scope == previous && armed.isNotEmpty()
                null
            }
        } catch (_: Exception) {
            failed = true
            null
        }
        if (!access.canFinish && saved != null) {
            for (timer in saved.timers) {
                if (timer.ends < now - WINDOW) continue
                val token = "${timer.ends}|${saved.target(timer).address}"
                if (timer.ends > now) muted.add(token) else seen.add(token)
            }
        }
        val schedule = saved.takeIf { enabled }
        // Never reuse the names from an unreadable kitchen. Retry consumed
        // deadlines only during the existing late delivery window, without
        // losing the next timer or posting anything from preferences.
        val retry = if (enabled && failed && (scope == null || scope == previous)) {
            armed.mapNotNull { it.toLongOrNull() }.mapNotNull { deadline ->
                when {
                    deadline > now -> deadline
                    deadline + WINDOW > now -> minOf(now + 30_000L, deadline + WINDOW)
                    else -> null
                }
            }.minOrNull()
        } else null
        val timers = schedule?.timers.orEmpty()
        val finished = schedule?.let { timers.filter { timer -> timer.ends <= now }.associateWith(it::target) }.orEmpty()
        val ids = if (access.canFinish) finished.values.mapTo(mutableSetOf()) { it.address.toString() }
            else emptySet()
        for (id in delivered - ids) manager.cancel(id, ALERT_ID)
        val next = timers.firstOrNull { it.ends > now }
        if (next == null || !access.canCountDown) manager.cancel(COUNTDOWN_ID)
        val wake = next?.ends ?: retry
        if (wake == null) {
            alarm.cancel(primary)
            if (backup != null) alarm.cancel(backup)
        } else {
            // Revoking exact access stops our process and drops pending exact
            // alarms without a callback. Keep a separate inexact wake-up on
            // those releases. Give normal delivery time to cancel or replace
            // it. Both broadcasts drain the same persisted deadlines once.
            if (access.exact && backup != null) {
                alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, wake + 15_000L, backup)
            }
            val precise = access.exact && try {
                alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, wake, primary)
                true
            } catch (_: SecurityException) { false }
            if (!precise) {
                alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, wake, primary)
                if (backup != null) alarm.cancel(backup)
            }
        }
        if (schedule != null) {
            val title = schedule.title
            if (access.countdown == ChannelState.Default) {
                manager.createNotificationChannel(NotificationChannel(RUNNING, "Cooking countdowns",
                    NotificationManager.IMPORTANCE_LOW))
            }
            if (access.finished == ChannelState.Default) {
                manager.createNotificationChannel(NotificationChannel(DONE, "Finished cooking timers",
                    NotificationManager.IMPORTANCE_HIGH).apply {
                    enableVibration(true)
                    setSound(Settings.System.DEFAULT_ALARM_ALERT_URI,
                        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
                })
            }
            if (next != null && access.canCountDown) {
                val notification = countdownNotice(context, title, timers, schedule.target(next), now, elapsed)
                manager.notify(COUNTDOWN_ID, notification)
            }
            for ((timer, target) in finished) {
                val tag = target.address.toString()
                if (now - timer.ends > WINDOW || !seen.add("${timer.ends}|$tag")) continue
                // A disabled finish channel must not ring retroactively
                // when re-enabled after a countdown reached its deadline.
                if (!access.canFinish) continue
                // Migrate the previous version's timer-ID-only delivery records.
                if (tag in delivered || timer.id in delivered) continue
                manager.notify(tag, ALERT_ID, finishedNotice(context, timer, title, target, now))
            }
        }
        val deadlines = if (retry != null) armed else timers.filter { it.ends > now }.mapTo(mutableSetOf()) { it.ends.toString() }
        val kitchen = if (retry != null) previous else schedule?.scope?.takeIf { deadlines.isNotEmpty() || ids.isNotEmpty() }
        if (ids != delivered || seen != recent || deadlines != armed || kitchen != previous || muted != previouslyMuted) prefs.edit {
            putStringSet(MUTED, muted)
            putStringSet(ARMED, deadlines)
            putString(KITCHEN, kitchen)
            putStringSet("delivered", ids)
            putStringSet("recent", seen)
        }
    }

    // Access may have been revoked between checking it and posting a notice.
    // A notification failure must never turn a successful pantry save into an error.
    fun sync(context: Context) {
        try { refresh(context) } catch (_: RuntimeException) { /* In-app deadlines remain authoritative. */ }
    }
}

class TimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == TimerAlerts.STOP) {
            TimerAlerts.silence(context, intent.data)
            return
        }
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
