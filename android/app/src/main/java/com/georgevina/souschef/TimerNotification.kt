package com.georgevina.souschef

import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.text.format.DateFormat
import android.view.View
import android.widget.RemoteViews
import java.util.Date

// Public Notification.EXTRA_REQUEST_PROMOTED_ONGOING key. The base
// API 36 SDK exposes the capability check but lacks the constant.
internal const val REQUEST_LIVE = "android.requestPromotedOngoing"

internal fun canPromoteCountdown(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < 36) return false
    val manager = context.getSystemService(NotificationManager::class.java) ?: return false
    return try {
        manager.canPostPromotedNotifications() &&
            (manager.getNotificationChannel(TimerAlerts.RUNNING)?.importance
                ?: NotificationManager.IMPORTANCE_LOW) >= NotificationManager.IMPORTANCE_LOW
    } catch (_: SecurityException) {
        false
    }
}

internal fun timerFinishTime(context: Context, deadline: Long): String =
    context.getString(R.string.timer_when, DateFormat.getTimeFormat(context).format(Date(deadline)))

// Android drives these clocks in the notification host. Translate each
// persisted wall-clock deadline to elapsed time again on every refresh.
internal fun timerBoard(context: Context, recipe: String, ordered: List<CookTimer>, now: Long,
                        elapsed: Long, compactTitle: String? = null): RemoteViews {
    val next = ordered.first()
    require(next.ends > now)
    fun RemoteViews.start(id: Int, timer: CookTimer) {
        setChronometerCountDown(id, true)
        setChronometer(id, elapsed + (timer.ends - now), null, true)
    }

    if (compactTitle != null) return RemoteViews(context.packageName, R.layout.cook_countdown_compact).apply {
        setTextViewText(R.id.countdown_name, compactTitle.take(120))
        setTextViewText(R.id.countdown_recipe, recipe.take(160))
        setViewVisibility(R.id.countdown_recipe, if (context.resources.configuration.fontScale > 1.15f) View.GONE else View.VISIBLE)
        start(R.id.countdown_clock, next)
    }

    // Reserve the final line for the overflow count, including finished
    // timers. At large type, leave space for the primary clock and title.
    val lines = if (context.resources.configuration.fontScale > 1.35f) 1 else 2
    val others = ordered.size - 1
    val shown = if (others > lines) lines - 1 else others
    val hidden = others - shown
    return RemoteViews(context.packageName, R.layout.cook_countdown).apply {
        setTextViewText(R.id.countdown_recipe, recipe.take(160))
        setTextViewText(R.id.countdown_name, next.label.take(120))
        setTextViewText(R.id.countdown_when, timerFinishTime(context, next.ends))
        start(R.id.countdown_clock, next)
        // The system can reapply this view over an earlier kitchen.
        removeAllViews(R.id.countdown_others)
        for (timer in ordered.subList(1, 1 + shown)) {
            val running = timer.ends > now
            val row = RemoteViews(context.packageName, R.layout.cook_countdown_row).apply {
                setTextViewText(R.id.countdown_other_name, timer.label.take(120))
                setViewVisibility(R.id.countdown_other_clock, if (running) View.VISIBLE else View.GONE)
                setViewVisibility(R.id.countdown_done, if (running) View.GONE else View.VISIBLE)
                if (running) start(R.id.countdown_other_clock, timer)
            }
            addView(R.id.countdown_others, row)
        }
        setViewVisibility(R.id.countdown_more, if (hidden > 0) View.VISIBLE else View.GONE)
        setTextViewText(R.id.countdown_more, if (hidden > 0) context.resources.getQuantityString(R.plurals.timer_more, hidden, hidden) else "")
    }
}
