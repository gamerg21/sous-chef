package com.georgevina.souschef

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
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
class TimerTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val recipe = Recipe(title = "Soup", steps = listOf(RecipeStep("Heat for 1–2 minutes")))
    private val now = System.currentTimeMillis()
    private val timer = CookTimer("Step 1", 120, now)

    @Test fun iosDurationExamplesAndBoundaries() {
        assertEquals(listOf(600, 7200), CookTimer.durations("Simmer for 10 minutes, then bake 1-2 hours."))
        assertEquals(listOf(120, 30, 5400), CookTimer.durations("1–2 min, 30 SECS, 1 to 1.5 hrs. 2 minutes."))
        assertEquals(listOf(86400), CookTimer.durations("0 sec, 25 hours, 24 hr and 1 minutehand"))
        assertTrue(CookTimer.durations("Serve immediately.").isEmpty())
        assertEquals("1:05", CookTimer.clock(65))
        assertEquals("10:00", CookTimer.clock(600))
        assertEquals("1:01:40", CookTimer.clock(3700))
        assertEquals(120, timer.remaining(now - 10_000))
        assertEquals(120, timer.remaining(now + 999))
        assertEquals(119, timer.remaining(now + 1000))
        assertEquals(1, timer.remaining(timer.ends - 1))
        assertEquals(0, timer.remaining(timer.ends))
        assertEquals(0, timer.remaining(timer.ends + 1))
        assertThrows(IllegalArgumentException::class.java) { CookTimer("Rice", 43201, customStep = 0) }
        assertThrows(IllegalArgumentException::class.java) { CookTimer("Rice", 0) }
    }

    @Test fun dialWrapsAndPresetsCannotStartTwiceWhileCustomTimersAreIndependent() {
        assertEquals(72.0, windDial(0.0, .49, -.49), .0001)
        assertEquals(28.0, windDial(100.0, -.49, .49), .0001)
        assertEquals(0.0, windDial(20.0, .4, .2), .01)
        assertEquals(43200.0, windDial(43190.0, .2, .4), .01)
        val custom = CookTimer("Step 1", 120, now, 0)
        val session = CookSession(recipe.id, 1.0).add(timer).add(timer.copy(id = newId())).add(custom)
        assertEquals(listOf(timer, custom), session.timers)
        val first = CookTimer("Done", 10, now)
        val second = CookTimer("More recent", 20, now)
        val long = CookTimer("Braise", 3600, now)
        assertEquals(listOf(timer, long, second, first), listOf(long, first, timer, second).ordered(now + 30_000))
    }

    @Test fun schemaFiveUpgradePreservesAnExistingMealAndChecklist() {
        app.openOrCreateDatabase("kitchen.db", 0, null).use { db ->
            db.createRecipeTable()
            db.createCookTable()
            db.execSQL("ALTER TABLE cook ADD COLUMN mealId TEXT")
            db.execSQL("""INSERT INTO cook VALUES(1,?,2.5,3,'["rice"]',0,0,?,'meal')""", arrayOf<Any>(recipe.id, now))
            db.execSQL("CREATE TABLE food (id TEXT PRIMARY KEY NOT NULL)")
            db.version = 5
        }
        KitchenStore(app).use { db ->
            val expected = CookSession(recipe.id, 2.5, 3, setOf("rice"), false, false, now, "meal")
            assertEquals(expected, db.cookSession(now))
            assertEquals(12, db.readableDatabase.version)
        }
    }

    @Test fun firstStepWithTimersSurvivesReopenAndExpiresTwelveHoursAfterLatestDeadline() {
        val longest = CookTimer("Braise", 43200, now, customStep = 0)
        val progress = CookSession(recipe.id, 1.5, page = 1, showing = false, touchedAt = now).add(timer).add(longest)
        KitchenStore(app).use { db ->
            db.saveRecipe(recipe)
            db.updateSession(progress)
        }
        KitchenStore(app).use { db ->
            assertEquals(progress, db.cookSession(now + 60_000))
            assertEquals(60, db.cookSession(now + 60_000)!!.timers.first().remaining(now + 60_000))
            assertEquals(progress, db.cookSession(longest.ends + 43_200_000L))
            assertNull(db.cookSession(longest.ends + 43_200_001L))
            db.removeRecipe(recipe.id)
            assertNull(db.cookSession(now))
        }
    }

    @Test fun updatingPantryRetainsAlertsUntilFinishAndRejectsRepeatDeductions() {
        val rice = Food(name = "Rice", quantity = 3.toBigDecimal(), unit = "cup")
        val soup = recipe.copy(ingredients = listOf(Ingredient("Rice", 1.0, "cup")))
        val placement = Placement(app.assets)
        KitchenStore(app).use { db ->
            db.saveRecipe(soup)
            db.save(rice)
            db.updateSession(CookSession(soup.id, 1.0, page = 2).add(timer))
            fun finish(row: Recipe) = db.applyPlan(row, 1.0, db.planner.plan(row.ingredients, db.items()),
                true, false, placement, keepResult = true)
            assertEquals(0, finish(soup))
            val result = db.cookSession()!!
            assertEquals(0, result.added)
            assertEquals(listOf(timer), result.timers)
            assertThrows(StalePlan::class.java) { finish(db.recipes().single()) }
            assertEquals("2 cup", db.items().single().amount)
            db.updateSession(result.copy(showing = false))
            assertNull(db.cookSession())
        }
    }

    @Test fun systemCountdownReschedulesAndAlertsOnlyOncePerDeadlineAndOnlyInSelectedKitchen() {
        val manager = app.getSystemService(NotificationManager::class.java)!!
        val alarm = shadowOf(app.getSystemService(AlarmManager::class.java)!!)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(manager).setNotificationsEnabled(true)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val other = CookTimer("Cool", 30, now, 0)
        KitchenStore(app).use { db ->
            db.saveRecipe(recipe)
            db.updateSession(CookSession(recipe.id, 1.0, showing = false).add(timer).add(other))
        }
        TimerAlerts.refresh(app, now)
        assertEquals(other.ends, alarm.scheduledAlarms.single().triggerAtMs)
        val countdown = manager.activeNotifications.single().notification
        assertEquals(TimerAlerts.RUNNING, countdown.channelId)
        assertEquals(other.ends, countdown.`when`)
        assertEquals(other.id, shadowOf(countdown.contentIntent).savedIntent.getStringExtra(TimerAlerts.TIMER_ID))
        TimerAlerts.refresh(app, other.ends)
        assertEquals(timer.ends, alarm.scheduledAlarms.single().triggerAtMs)
        val done = manager.activeNotifications.single { it.tag == other.id }
        assertEquals("Cool done", done.notification.extras.getString(Notification.EXTRA_TITLE))
        manager.cancel(done.tag, done.id)
        TimerAlerts.refresh(app, other.ends + 2000)
        assertEquals(1, manager.activeNotifications.size)
        TimerAlerts.refresh(app, timer.ends)
        assertTrue(alarm.scheduledAlarms.isEmpty())
        assertEquals(timer.id, manager.activeNotifications.single().tag)
        KitchenSelection(app).select(HouseholdKey("guest", "owner", TEST_ZONE, true, "development"))
        TimerAlerts.refresh(app, timer.ends)
        assertTrue(manager.activeNotifications.isEmpty())
        assertTrue(alarm.scheduledAlarms.isEmpty())
        KitchenSelection(app).select(null)
    }

    @Test fun deniedNotificationPermissionPreservesOfflineTimersAndInexactModeHasAFallback() {
        val manager = app.getSystemService(NotificationManager::class.java)!!
        val alarm = shadowOf(app.getSystemService(AlarmManager::class.java)!!)
        KitchenStore(app).use { db ->
            db.saveRecipe(recipe)
            db.updateSession(CookSession(recipe.id, 1.0, showing = false).add(timer))
            shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
            TimerAlerts.refresh(app, now)
            assertTrue(manager.activeNotifications.isEmpty())
            assertTrue(alarm.scheduledAlarms.isEmpty())
            assertEquals(listOf(timer), db.cookSession()!!.timers)
            shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
            ShadowAlarmManager.setCanScheduleExactAlarms(false)
            TimerAlerts.refresh(app, now)
            assertEquals(timer.ends, alarm.scheduledAlarms.single().triggerAtMs)
            db.updateSession(null)
            TimerAlerts.refresh(app, now)
            assertTrue(alarm.scheduledAlarms.isEmpty())
            assertTrue(manager.activeNotifications.isEmpty())
        }
    }
}
