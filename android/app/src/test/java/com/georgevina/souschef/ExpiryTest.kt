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

    private fun enable(): NotificationManager {
        val manager = app.getSystemService(NotificationManager::class.java)!!
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(manager).setNotificationsEnabled(true)
        PantrySettings(app).notifications(true)
        return manager
    }

    @Test fun successiveAlarmsMatchIosDaysAndUseTheFirstValidMinuteAcrossClockChanges() {
        val london = ZoneId.of("Europe/London")
        val start = LocalDate.of(2026, 3, 10)
        val stock = listOf(milk.copy(expires = start.plusDays(2)), Food(name = "Eggs", expires = start.plusDays(9)))
        var now = start.atTime(7, 0).atZone(london)
        val days = mutableListOf<Int>()
        repeat(14) {
            val next = nextExpiry(stock, 3, nine, now, null) ?: return@repeat
            assertEquals(nine, next.toLocalTime())
            assertNotNull(expiryNotice(stock, next.toLocalDate(), 3))
            days.add(next.dayOfMonth)
            now = next
        }
        assertEquals(listOf(10, 11, 12, 13, 16, 17, 18, 19, 20), days)
        assertNull(nextExpiry(stock, 3, nine, now, null))
        val jump = today.plusDays(1)
        assertEquals(jump.atTime(3, 0).atZone(zone),
            nextExpiry(listOf(milk), 3, LocalTime.of(2, 30), jump.atStartOfDay(zone), null))
        val fall = LocalDate.of(2026, 11, 1)
        val overlap = LocalTime.of(1, 30)
        val first = fall.atTime(overlap).atZone(zone).withEarlierOffsetAtOverlap()
        assertEquals(first, nextExpiry(listOf(milk.copy(expires = fall)), 3, overlap, fall.atStartOfDay(zone), null))
        assertEquals(first.plusDays(1), nextExpiry(listOf(milk.copy(expires = fall)), 3, overlap, first, null))
    }

    @Test fun resumeBeforeDelayedBroadcastHonorsOnlyAnArmedReminderAndRechecksTheStock() {
        val manager = enable()
        val now = today.atTime(nine).atZone(zone)
        val alarm = shadowOf(app.getSystemService(AlarmManager::class.java)!!)
        KitchenStore(app).use { it.save(milk) }
        ExpiryAlerts.refresh(app, false, now.minusHours(1))
        // Remove the pending alarm without dispatching it, as on a restart.
        val tick = alarm.scheduledAlarms.single()
        assertTrue(tick.isAllowWhileIdle)
        assertEquals(now.toInstant().toEpochMilli(), tick.triggerAtMs)
        app.getSystemService(AlarmManager::class.java)!!.cancelAll()
        assertTrue(alarm.scheduledAlarms.isEmpty())
        KitchenStore(app).use { it.save(milk.copy(name = "Cream")) }
        ExpiryAlerts.refresh(app, false, now.plusMinutes(2))
        val notice = manager.activeNotifications.single().notification
        assertEquals("Cream expires today.", notice.extras.getString(Notification.EXTRA_TEXT))
        assertEquals(Duration.ofHours(14).plusMinutes(58).toMillis(), notice.timeoutAfter)
        assertEquals(Notification.VISIBILITY_PRIVATE, notice.visibility)
        assertEquals(ExpiryAlerts.CHANNEL, notice.channelId)
        assertEquals(Notification.CATEGORY_REMINDER, notice.category)
        assertEquals("Show in Pantry", notice.actions.single().title)
        val open = shadowOf(notice.contentIntent).savedIntent
        val pantry = shadowOf(notice.actions.single().actionIntent).savedIntent
        assertEquals(MainActivity::class.java.name, open.component?.className)
        assertEquals(KitchenRequest(KitchenLink.UseItUp, kitchen = "local"), KitchenRequest.from(open))
        assertEquals(KitchenRequest(KitchenLink.UseSoon, kitchen = "local"), KitchenRequest.from(pantry))
        assertEquals(KitchenLink.UseSoon, KitchenRequest.from(android.content.Intent(ExpiryAlerts.OPEN))?.destination)
        assertEquals(now.plusDays(1).toInstant().toEpochMilli(), alarm.scheduledAlarms.single().triggerAtMs)
        ExpiryAlerts.refresh(app, true, now.plusMinutes(3))
        assertEquals(1, manager.activeNotifications.size)
        KitchenStore(app).use { it.save(milk.copy(name = "Rice")) }
        ExpiryAlerts.refresh(app, false, now.plusMinutes(4))
        assertTrue(manager.activeNotifications.isEmpty())
        ExpiryAlerts.refresh(app, true, now.plusMinutes(5))
        assertTrue(manager.activeNotifications.isEmpty())
    }

    @Test fun changingTimeOrHouseholdCannotInheritAnOverdueAlarm() {
        val manager = enable()
        val now = today.atTime(nine).atZone(zone)
        KitchenStore(app).use { it.save(milk) }
        ExpiryAlerts.refresh(app, false, now.minusHours(1))
        PantrySettings(app).at(510)
        ExpiryAlerts.refresh(app, false, now.plusMinutes(1))
        ExpiryAlerts.refresh(app, true, now.plusMinutes(2))
        assertTrue(manager.activeNotifications.isEmpty())
        val guest = HouseholdKey("guest", "owner", TEST_ZONE, true, "development")
        KitchenStore(app, guest).use { it.save(milk.copy(name = "Butter")) }
        KitchenSelection(app).select(guest)
        ExpiryAlerts.refresh(app, true, now.plusDays(1))
        assertTrue(manager.activeNotifications.isEmpty())
        ExpiryAlerts.refresh(app, false, now.plusDays(1).minusHours(1))
        ExpiryAlerts.refresh(app, true, now.plusDays(1))
        val notice = manager.activeNotifications.single().notification
        assertEquals("Butter expired yesterday.", notice.extras.getString(Notification.EXTRA_TEXT))
        assertEquals(guest.database, KitchenRequest.from(shadowOf(notice.contentIntent).savedIntent)?.kitchen)
        KitchenSelection(app).select(null)
        assertTrue(manager.activeNotifications.isEmpty())
    }

    @Test fun disableThenEnableAfterTheDeadlineDoesNotReplayTheOldTick() {
        val manager = enable()
        val now = today.atTime(nine).atZone(zone)
        KitchenStore(app).use { it.save(milk) }
        ExpiryAlerts.refresh(app, false, now.minusHours(1))
        PantrySettings(app).notifications(false)
        ExpiryAlerts.refresh(app, false, now.minusMinutes(1))
        assertTrue(shadowOf(app.getSystemService(AlarmManager::class.java)!!).scheduledAlarms.isEmpty())
        PantrySettings(app).notifications(true)
        ExpiryAlerts.refresh(app, true, now.plusMinutes(1))
        assertTrue(manager.activeNotifications.isEmpty())
        ExpiryAlerts.refresh(app, true, now.plusDays(1))
        assertEquals(1, manager.activeNotifications.size)
    }

    @Test fun backgroundExpiryReadNeverCreatesOrUpgradesAKitchen() {
        val manager = enable()
        val now = today.atTime(nine).atZone(zone)
        val file = app.getDatabasePath("kitchen.db")
        ExpiryAlerts.refresh(app, false, now.minusHours(1))
        assertFalse(file.exists())
        app.openOrCreateDatabase("kitchen.db", 0, null).use {
            it.execSQL("CREATE TABLE original(item TEXT)")
            it.execSQL("INSERT INTO original VALUES ('kept')")
            it.version = 1
        }
        ExpiryAlerts.refresh(app, true, now)
        assertTrue(manager.activeNotifications.isEmpty())
        app.openOrCreateDatabase("kitchen.db", 0, null).use { db ->
            assertEquals(1, db.version)
            db.rawQuery("SELECT item FROM original", null).use {
                assertTrue(it.moveToFirst())
                assertEquals("kept", it.getString(0))
            }
        }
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
