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

    @Test fun originalSchemaCanRemindBeforeTheFirstLaunchWithoutUpgradingOrEditingIt() {
        val manager = enable()
        val now = today.atTime(nine).atZone(zone)
        app.openOrCreateDatabase("kitchen.db", 0, null).use { db ->
            db.execSQL("""CREATE TABLE food (id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, quantity TEXT NOT NULL,
                unit TEXT NOT NULL, place TEXT NOT NULL, expires TEXT, shopping INTEGER NOT NULL, checked INTEGER NOT NULL)""")
            for ((id, value) in listOf("0.25", "0", "invalid", "1", "2").withIndex()) {
                db.execSQL("INSERT INTO food VALUES (?,?,?,'L','Fridge',?,?,0)",
                    arrayOf<Any>(id.toString(), if (id == 0) "Milk" else "Ignore", value,
                        if (id == 3) "bad-date" else today.toString(), if (id == 4) 1 else 0))
            }
            db.version = 1
        }
        ExpiryAlerts.refresh(app, false, now.minusMinutes(6))
        ExpiryAlerts.refresh(app, true, now)
        assertEquals("Milk expires today.", manager.activeNotifications.single().notification.extras.getString(Notification.EXTRA_TEXT))
        app.openOrCreateDatabase("kitchen.db", 0, null).use { db ->
            assertEquals(1, db.version)
            db.rawQuery("SELECT COUNT(*) FROM food", null).use {
                assertTrue(it.moveToFirst())
                assertEquals(5, it.getInt(0))
            }
        }
    }

    @Test fun consumedAlarmRetriesTheSameSlotBacksOffAndDeliversFreshStockOnlyOnce() {
        val manager = enable()
        val alarm = app.getSystemService(AlarmManager::class.java)!!
        val now = today.atTime(nine).atZone(zone)
        val prefs = app.getSharedPreferences("pantry", android.content.Context.MODE_PRIVATE)
        val source = HouseholdKey("guest", "owner", TEST_ZONE, true, "development")
        KitchenStore(app, source).use { it.save(milk) }
        KitchenSelection(app).select(source)
        ExpiryAlerts.refresh(app, false, now.minusHours(1))
        val slot = prefs.getString("scheduled", null)
        val file = app.getDatabasePath(source.database)
        val held = java.io.File(file.parentFile, "temporarily-offline")
        assertTrue(file.renameTo(held))
        fun retry(at: ZonedDateTime, expected: ZonedDateTime, deliver: Boolean = true) {
            if (deliver) alarm.cancelAll()
            ExpiryAlerts.refresh(app, deliver, at)
            val next = shadowOf(alarm).scheduledAlarms.single()
            assertTrue(next.isAllowWhileIdle)
            assertEquals(expected.toInstant().toEpochMilli(), next.triggerAtMs)
            assertEquals(slot, prefs.getString("scheduled", null))
            assertTrue(manager.activeNotifications.isEmpty())
            assertFalse(file.exists())
        }
        retry(now.minusMinutes(4), now, deliver = false)
        retry(now, now.plusMinutes(15))
        retry(now.plusMinutes(1), now.plusMinutes(15), deliver = false)
        val second = now.plusMinutes(75)
        retry(now.plusMinutes(15), second)
        retry(second, second.plusHours(4))
        retry(second.plusHours(4), second.plusHours(10))
        assertTrue(held.renameTo(file))
        KitchenStore(app, source).use { it.save(milk.copy(name = "Cream")) }
        ExpiryAlerts.refresh(app, true, second.plusHours(10))
        val alert = manager.activeNotifications.single().notification
        assertEquals("Cream expires today.", alert.extras.getString(Notification.EXTRA_TEXT))
        assertEquals(source.database, KitchenRequest.from(shadowOf(alert.contentIntent).savedIntent)?.kitchen)
        assertEquals(now.plusDays(1).toInstant().toEpochMilli(), shadowOf(alarm).scheduledAlarms.single().triggerAtMs)
        manager.cancelAll()
        ExpiryAlerts.refresh(app, true, now.plusHours(12))
        assertTrue(manager.activeNotifications.isEmpty())
        assertFalse(prefs.contains("expiryRetryAt"))
        assertFalse(prefs.contains("expiryRetryMinutes"))
    }

    @Test fun failedReadCannotSendAnotherKitchensStockAndOptOutCancelsRetry() {
        val manager = enable()
        val alarm = shadowOf(app.getSystemService(AlarmManager::class.java)!!)
        val now = today.atTime(nine).atZone(zone)
        val previous = HouseholdKey("guest", "owner", TEST_ZONE, true, "development")
        KitchenStore(app, previous).use { it.save(milk) }
        KitchenStore(app).use { it.save(milk.copy(name = "Private")) }
        KitchenSelection(app).select(previous)
        ExpiryAlerts.refresh(app, false, now.minusHours(1))
        val selection = java.io.File(app.noBackupFilesDir, "selected-kitchen")
        selection.writeText("{broken")
        ExpiryAlerts.refresh(app, true, now)
        assertTrue(manager.activeNotifications.isEmpty())
        assertEquals(now.plusMinutes(15).toInstant().toEpochMilli(), alarm.scheduledAlarms.single().triggerAtMs)
        KitchenSelection(app).select(null)
        ExpiryAlerts.refresh(app, true, now.plusMinutes(15))
        assertTrue(manager.activeNotifications.isEmpty())
        assertEquals(now.plusDays(1).toInstant().toEpochMilli(), alarm.scheduledAlarms.single().triggerAtMs)
        selection.writeText("{broken")
        ExpiryAlerts.refresh(app, true, now.plusDays(1))
        assertEquals(now.plusDays(1).plusMinutes(15).toInstant().toEpochMilli(), alarm.scheduledAlarms.single().triggerAtMs)
        PantrySettings(app).notifications(false)
        ExpiryAlerts.refresh(app, false, now.plusDays(1).plusMinutes(1))
        assertTrue(alarm.scheduledAlarms.isEmpty())
        assertTrue(manager.activeNotifications.isEmpty())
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
