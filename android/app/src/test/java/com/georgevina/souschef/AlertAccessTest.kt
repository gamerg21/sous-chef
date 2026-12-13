package com.georgevina.souschef

import android.Manifest
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ContextWrapper
import android.content.Intent
import android.provider.Settings
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AlertAccessTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val manager get() = app.getSystemService(NotificationManager::class.java)!!

    private fun allow() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(manager).setNotificationsEnabled(true)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
    }

    @Test fun inspectionCreatesNoChannelsAndDoesNotEnableReminders() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val denied = app.alertAccess()
        assertTrue(denied.needsPermission)
        assertFalse(denied.canFinish || denied.canCountDown || denied.canRemind)
        assertEquals(AlertDestination.App, denied.destination(AlertDestination.Finish))
        assertEquals("Notifications are off", denied.warning(false))
        allow()
        val access = app.alertAccess()
        assertTrue(access.canFinish && access.canCountDown && access.canRemind)
        assertEquals(ChannelState.Default, access.countdown)
        assertEquals(AlertDestination.App, access.destination(AlertDestination.Countdown))
        assertNull(access.warning(true))
        assertTrue(manager.notificationChannels.isEmpty())
        assertFalse(PantrySettings(app).remind)
        shadowOf(manager).setNotificationsEnabled(false)
        assertFalse(app.alertAccess().notifications)
    }

    @Test fun expiryChannelIsIndependentOfTimerAccessAndOptIn() {
        allow()
        manager.createNotificationChannel(NotificationChannel(ExpiryAlerts.CHANNEL, "Expiry", NotificationManager.IMPORTANCE_NONE))
        val access = app.alertAccess()
        assertFalse(ExpiryAlerts.available(app))
        assertTrue(access.canFinish && access.canCountDown)
        assertNull(access.warning(false))
        assertEquals("Expiry reminders are blocked", access.warning(true))
        assertEquals(AlertDestination.Expiry, access.destination(AlertDestination.Expiry))
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        assertEquals("Timer alerts may be late", app.alertAccess().warning(false))
        assertFalse(PantrySettings(app).remind)
    }

    @Test fun silentAndLowImportanceChannelsReportSoundOffButStillAllowVisualAlerts() {
        allow()
        manager.createNotificationChannel(NotificationChannel(TimerAlerts.DONE, "Finish", NotificationManager.IMPORTANCE_HIGH)
            .apply { setSound(null, null) })
        manager.createNotificationChannel(NotificationChannel(TimerAlerts.RUNNING, "Countdown", NotificationManager.IMPORTANCE_LOW))
        val access = app.alertAccess()
        assertEquals("Timer sound is off", access.warning(false))
        assertEquals(ChannelState.Silent, access.finished)
        assertEquals(ChannelState.On, access.countdown)
        assertTrue(access.canFinish)
        assertEquals(AlertDestination.Finish, access.destination(AlertDestination.Finish))
    }

    @Test fun reducedImportanceSilencesEvenAConfiguredTimerSound() {
        allow()
        manager.createNotificationChannel(NotificationChannel(TimerAlerts.DONE, "Finish", NotificationManager.IMPORTANCE_LOW)
            .apply { setSound(Settings.System.DEFAULT_ALARM_ALERT_URI, null) })
        assertEquals(ChannelState.Silent, app.alertAccess().finished)
    }

    @Test fun missingSettingsScreensFallBackToAppDetailsAndRestrictedDevicesFailGracefully() {
        val attempts = mutableListOf<Intent>()
        val context = object : ContextWrapper(app) {
            var restricted = false
            override fun startActivity(intent: Intent) {
                attempts.add(intent)
                if (restricted) throw SecurityException()
                if (intent.action != Settings.ACTION_APPLICATION_DETAILS_SETTINGS) throw ActivityNotFoundException()
            }
        }
        assertTrue(AlertDestination.Countdown.open(context))
        assertEquals(listOf(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, Settings.ACTION_APPLICATION_DETAILS_SETTINGS),
            attempts.map { it.action })
        assertEquals(app.packageName, attempts.first().getStringExtra(Settings.EXTRA_APP_PACKAGE))
        assertEquals(TimerAlerts.RUNNING, attempts.first().getStringExtra(Settings.EXTRA_CHANNEL_ID))
        assertEquals("package:${app.packageName}", attempts.last().dataString)
        context.restricted = true
        assertFalse(AlertDestination.Exact.open(context))
        assertEquals(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, attempts[2].action)
        assertEquals("package:${app.packageName}", attempts[2].dataString)
    }
}
