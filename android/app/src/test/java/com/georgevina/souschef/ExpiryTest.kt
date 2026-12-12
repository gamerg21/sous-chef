package com.georgevina.souschef

import android.Manifest
import android.app.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ExpiryTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val today = LocalDate.of(2026, 3, 7)
    private val zone = ZoneId.of("America/New_York")
    private val milk = Food(name = "Milk", expires = today)
    private val nine = LocalTime.of(9, 0)

    @Test fun groupsDatesAndExcludesShoppingEmptyAndLongExpired() {
        val old = milk.copy(expires = today.minusDays(2))
        val excluded = listOf(old, milk.asPurchase().copy(expires = today),
            milk.copy(quantity = java.math.BigDecimal.ZERO), milk.copy(expires = today.plusDays(4)))
        assertNull(expiryNotice(excluded, today, 3))
        val set = excluded + listOf(milk, milk.copy(name = "Butter"), milk.copy(name = "yogurt", expires = today.minusDays(1)),
            milk.copy(name = "Cream", expires = today.plusDays(3)))
        assertEquals(ExpiryNotice("Use up 4 items", "Yogurt expired yesterday; Butter and Milk expire today (+1 more)."),
            expiryNotice(set, today, 3))
        assertEquals("Milk expired yesterday.", expiryNotice(listOf(milk), today.plusDays(1), 3)?.body)
    }

    @Test fun usesLocalDaysAcrossClockChangesAndSkipsEmptyDays() {
        val now = today.atTime(nine).atZone(zone)
        val next = nextExpiry(listOf(milk), 3, nine, now, null)!!
        assertEquals(23L, Duration.between(now, next).toHours())
        assertNull(nextExpiry(listOf(milk), 3, nine, next, null))
        assertEquals(next, nextExpiry(listOf(milk), 3, nine, now.minusHours(1), today.toString()))
        assertEquals(now.plusDays(26), nextExpiry(listOf(milk.copy(expires = today.plusDays(29))), 3, nine, now, null))
    }

    @Test fun alarmRereadsStockOnceAndClearsWhenSwitchingKitchens() {
        val manager = app.getSystemService(NotificationManager::class.java)!!
        val alarm = shadowOf(app.getSystemService(AlarmManager::class.java)!!)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(manager).setNotificationsEnabled(true)
        val now = today.atTime(nine).atZone(zone)
        KitchenStore(app).use { it.save(milk) }
        ExpiryAlerts.refresh(app, false, now.minusHours(1))
        assertTrue(alarm.scheduledAlarms.isEmpty())
        PantrySettings(app).notifications(true)
        ExpiryAlerts.refresh(app, false, now.minusHours(1))
        assertEquals(now.toInstant().toEpochMilli(), alarm.scheduledAlarms.single().triggerAtMs)
        KitchenStore(app).use { it.save(milk.copy(name = "Juice")) }
        ExpiryAlerts.refresh(app, true, now)
        assertEquals("Juice expires today.", manager.activeNotifications.single().notification.extras.getString(Notification.EXTRA_TEXT))
        manager.cancelAll()
        ExpiryAlerts.refresh(app, true, now.plusMinutes(5))
        assertTrue(manager.activeNotifications.isEmpty())
        ExpiryAlerts.refresh(app, true, now.plusDays(1))
        assertEquals(1, manager.activeNotifications.size)
        KitchenSelection(app).select(HouseholdKey("guest", "owner", TEST_ZONE, true, "development"))
        ExpiryAlerts.refresh(app, false, now)
        assertTrue(alarm.scheduledAlarms.isEmpty())
        assertTrue(manager.activeNotifications.isEmpty())
    }

    @Test fun interruptedWelcomeSurvivesDatabaseCreationAndUpgradesSkipIt() {
        assertFalse(FirstLaunch(app).finished)
        KitchenStore(app).use { it.save(milk) }
        assertFalse(FirstLaunch(app).finished)
        FirstLaunch(app).complete()
        assertTrue(FirstLaunch(app).finished)
        app.getSharedPreferences("setup", 0).edit().clear().apply()
        assertTrue(FirstLaunch(app).finished)
        KitchenStore(app).use { assertEquals(milk, it.items().single()) }
    }
}
