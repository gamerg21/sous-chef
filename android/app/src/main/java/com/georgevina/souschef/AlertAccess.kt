package com.georgevina.souschef

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.net.toUri

// Android creates each channel only on first use. Reading settings must
// neither create a channel nor attempt to override a cook's preferences.
internal enum class ChannelState { Default, On, Silent, Off }

internal data class AlertAccess(
    val needsPermission: Boolean,
    val notifications: Boolean,
    val finished: ChannelState,
    val countdown: ChannelState,
    val expiry: ChannelState,
    val exact: Boolean,
) {
    val canFinish get() = notifications && finished != ChannelState.Off
    val canCountDown get() = notifications && countdown != ChannelState.Off
    val canRemind get() = notifications && expiry != ChannelState.Off

    fun warning(remind: Boolean) = when {
        !notifications -> "Notifications are off"
        !canFinish -> "Finished timer alerts are off"
        finished == ChannelState.Silent -> "Timer sound is off"
        remind && !canRemind -> "Expiry reminders are blocked"
        !exact -> "Timer alerts may be late"
        !canCountDown -> "Live countdowns are off"
        else -> null
    }

    fun destination(channel: AlertDestination) = when {
        channel == AlertDestination.Exact -> channel
        !notifications -> AlertDestination.App
        channel == AlertDestination.Finish && finished == ChannelState.Default -> AlertDestination.App
        channel == AlertDestination.Countdown && countdown == ChannelState.Default -> AlertDestination.App
        channel == AlertDestination.Expiry && expiry == ChannelState.Default -> AlertDestination.App
        else -> channel
    }
}

internal fun Context.needsNotificationPermission() = Build.VERSION.SDK_INT >= 33 &&
    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

private fun NotificationChannel?.state(checkSound: Boolean = false) = when {
    this == null -> ChannelState.Default
    importance == NotificationManager.IMPORTANCE_NONE -> ChannelState.Off
    checkSound && (sound == null || importance < NotificationManager.IMPORTANCE_DEFAULT) -> ChannelState.Silent
    else -> ChannelState.On
}

internal fun Context.alertAccess(): AlertAccess {
    val manager = getSystemService(NotificationManager::class.java)
    val missing = needsNotificationPermission()
    return AlertAccess(missing, !missing && manager?.areNotificationsEnabled() == true,
        manager?.getNotificationChannel(TimerAlerts.DONE).state(checkSound = true),
        manager?.getNotificationChannel(TimerAlerts.RUNNING).state(),
        manager?.getNotificationChannel(ExpiryAlerts.CHANNEL).state(),
        TimerAlerts.exact(this))
}

internal enum class AlertDestination(private val channel: String? = null) {
    App, Finish(TimerAlerts.DONE), Countdown(TimerAlerts.RUNNING), Expiry(ExpiryAlerts.CHANNEL), Exact;

    fun intent(context: Context): Intent = when {
        this == Exact && Build.VERSION.SDK_INT >= 31 ->
            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, "package:${context.packageName}".toUri())
        channel != null -> Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .putExtra(Settings.EXTRA_CHANNEL_ID, channel)
        else -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    }

    fun open(context: Context): Boolean {
        val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri())
        for (target in listOf(intent(context), fallback)) {
            try {
                context.startActivity(target)
                return true
            } catch (_: ActivityNotFoundException) {
                // Some Android versions omit the dedicated settings screen.
            } catch (_: SecurityException) {
                // A managed phone may also restrict app settings.
            }
        }
        return false
    }
}
