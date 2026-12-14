package com.georgevina.souschef

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.view.View
import android.widget.Chronometer
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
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

    @Test fun automaticAndCustomTimersFollowOnlyTheOriginalStep() {
        val other = RecipeStep("Stir for 2 minutes")
        val old = recipe.copy(steps = recipe.steps + other)
        val swapped = old.copy(steps = old.steps.reversed())
        val custom = CookTimer("Step 1", 120, now, customStep = 0)
        val paused = CookSession(old.id, 1.0, page = 1, timers = listOf(timer, custom))
        val moved = paused.afterEditing(old, swapped)
        assertEquals(listOf(timer.copy(label = "Step 2"), custom.copy(customStep = 1)), moved.timers)
        val trimmed = swapped.copy(steps = listOf(other))
        val removed = moved.afterEditing(swapped, trimmed).afterEditing(trimmed, swapped)
        assertEquals(listOf(timer.copy(label = "Removed step 2"), custom.copy(customStep = 2)), removed.timers)
        assertEquals(removed.timers, CookTimer.decode(CookTimer.encode(removed.timers)))
    }

    @Test fun onlyGeneratedCustomLabelsAreRenumberedAfterReopen() {
        val old = recipe.copy(steps = recipe.steps + RecipeStep("Serve"))
        val custom = CookTimer("Step 1", 120, now, customStep = 0)
        val generated = custom.copy(defaultLabel = true, id = newId())
        val encoded = org.json.JSONArray(CookTimer.encode(listOf(custom, generated)))
        encoded.getJSONObject(0).remove("defaultLabel")
        val paused = CookSession(old.id, 1.0, page = 1, timers = CookTimer.decode(encoded.toString()))
        val moved = paused.afterEditing(old, old.copy(steps = old.steps.reversed()))
        assertEquals(listOf(custom.copy(customStep = 1), generated.copy(customStep = 1, label = "Step 2")), moved.timers)
    }

    @Test fun onlyUniqueReplacementsOnTheCompanionCanInheritCheckmarks() {
        val lines = listOf(Ingredient("Salt"), Ingredient("Salt"), Ingredient("Flour", 3.0, "cups"),
            Ingredient("Yeast"), Ingredient("Water"))
        val old = recipe.copy(ingredients = lines, steps = listOf(RecipeStep("Knead"), RecipeStep("Rest"), RecipeStep("Rest")))
        val newLines = listOf(Ingredient("Salt"), Ingredient("Flour", 2.0, "cups"), Ingredient("Yeast"),
            Ingredient("Water"), Ingredient("Water"))
        val changed = old.copy(ingredients = newLines, steps = listOf(RecipeStep("Rest"), RecipeStep("Knead")))
        val pause = CookSession(old.id, 2.0, 2, gathered = lines.map { it.id }.toSet())
        assertTrue(pause.afterEditing(old, changed).gathered.isEmpty())
        val next = pause.afterEditing(old, changed, companion = true)
        assertEquals(setOf(newLines[2].id), next.gathered)
        assertEquals(2, next.page)
        assertEquals(2, pause.copy(page = 1).afterEditing(old, changed, companion = true).page)
    }

    @Test fun recipeEditingRemapsPagesAndPreservesCommittedOrPendingCooks() {
        val old = recipe.copy(steps = listOf(RecipeStep("Mix"), RecipeStep("Rest"), RecipeStep("Serve")))
        val edited = old.copy(steps = old.steps.dropLast(1))
        val active = CookSession(old.id, 1.5, page = 3, timers = listOf(timer))
        assertEquals(2, active.afterEditing(old, edited).page)
        assertEquals(0, active.afterEditing(old, old.copy(steps = emptyList())).page)
        assertEquals(0, active.copy(page = 0).afterEditing(old, edited).page)
        assertEquals(3, active.copy(page = 4).afterEditing(old, edited).page)
        KitchenStore(app).use { db ->
            db.saveRecipeEdit(null, old)
            for (locked in listOf(active.copy(added = 0), active.copy(serverToken = newId()))) {
                db.updateSession(locked)
                db.saveRecipeEdit(old, edited)
                assertEquals(locked, db.cookSession())
                db.saveRecipeEdit(edited, old)
            }
        }
    }

    private fun tag(value: CookTimer) = TimerTarget.forTimer("local", recipe.id, value).address.toString()

    private fun allow(): NotificationManager {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val manager = app.getSystemService(NotificationManager::class.java)!!
        shadowOf(manager).setNotificationsEnabled(true)
        return manager
    }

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
            assertEquals(17, db.readableDatabase.version)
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

    @Test fun receiverReadsTheOriginalTimerSchemaWithoutRunningMigrations() {
        val manager = allow()
        app.openOrCreateDatabase("kitchen.db", 0, null).use { db ->
            db.createRecipeTable()
            db.createCookTable()
            db.execSQL("ALTER TABLE cook ADD COLUMN mealId TEXT")
            db.addCookTimers()
            db.execSQL("INSERT INTO recipes VALUES(?,?,?)", arrayOf<Any>(recipe.id, now, RecipeCodec.encode(recipe)))
            db.execSQL("INSERT INTO cook VALUES(1,?,1,1,'[]',0,0,?,NULL,?,NULL)",
                arrayOf<Any>(recipe.id, now, CookTimer.encode(listOf(timer))))
            db.version = 6
        }
        TimerAlerts.refresh(app, now)
        assertEquals(TimerAlerts.RUNNING, manager.activeNotifications.single().notification.channelId)
        TimerAlerts.refresh(app, timer.ends)
        assertEquals(tag(timer), manager.activeNotifications.single().tag)
        app.openOrCreateDatabase("kitchen.db", 0, null).use { db ->
            assertEquals(6, db.version)
            db.rawQuery("SELECT timers FROM cook", null).use {
                assertTrue(it.moveToFirst())
                assertEquals(listOf(timer), CookTimer.decode(it.getString(0)))
            }
        }
    }

    @Test fun failedTimerReadKeepsBothDeadlinesAndCannotReplayOrLeakOldNames() {
        val manager = allow()
        val alarm = app.getSystemService(AlarmManager::class.java)!!
        val later = CookTimer("Tea", 135, now)
        KitchenStore(app).use { db ->
            db.saveRecipe(recipe)
            db.updateSession(CookSession(recipe.id, 1.0, showing = false).add(timer).add(later))
        }
        TimerAlerts.refresh(app, now)
        val file = app.getDatabasePath("kitchen.db")
        val held = java.io.File(file.parentFile, "temporarily-offline")
        assertTrue(file.renameTo(held))
        alarm.cancelAll()
        TimerAlerts.refresh(app, timer.ends)
        assertTrue(manager.activeNotifications.isEmpty())
        assertFalse(file.exists())
        assertEquals(later.ends, shadowOf(alarm).scheduledAlarms.single().triggerAtMs)
        TimerAlerts.refresh(app, later.ends)
        assertEquals(later.ends + 30_000L, shadowOf(alarm).scheduledAlarms.single().triggerAtMs)
        assertTrue(held.renameTo(file))
        KitchenStore(app).use { it.saveRecipe(recipe.copy(title = "Updated soup")) }
        TimerAlerts.refresh(app, later.ends + 30_000L)
        assertEquals(setOf(tag(timer), tag(later)), manager.activeNotifications.map { it.tag }.toSet())
        assertTrue(manager.activeNotifications.all { it.notification.extras.getString(Notification.EXTRA_TEXT) == "Updated soup" })
        assertTrue(shadowOf(alarm).scheduledAlarms.isEmpty())
        manager.cancelAll()
        TimerAlerts.refresh(app, later.ends + 31_000L)
        assertTrue(manager.activeNotifications.isEmpty())
    }

    @Test fun timerRetriesStopAtTheLateWindowOrOnKitchenSwitch() {
        val manager = allow()
        val alarm = shadowOf(app.getSystemService(AlarmManager::class.java)!!)
        KitchenStore(app).use { db ->
            db.saveRecipe(recipe)
            db.updateSession(CookSession(recipe.id, 1.0, showing = false).add(timer))
        }
        val file = java.io.File(app.noBackupFilesDir, "selected-kitchen")
        TimerAlerts.refresh(app, now)
        file.writeText("{broken")
        TimerAlerts.refresh(app, timer.ends + 599_000L)
        assertEquals(timer.ends + 600_000L, alarm.scheduledAlarms.single().triggerAtMs)
        TimerAlerts.refresh(app, timer.ends + 600_000L)
        assertTrue(alarm.scheduledAlarms.isEmpty())
        KitchenSelection(app).select(null)
        TimerAlerts.refresh(app, now)
        file.writeText("{broken")
        TimerAlerts.refresh(app, timer.ends)
        assertEquals(1, alarm.scheduledAlarms.size)
        KitchenSelection(app).select(HouseholdKey("guest", "owner", TEST_ZONE, true, "development"))
        TimerAlerts.refresh(app, timer.ends + 30_000L)
        assertTrue(alarm.scheduledAlarms.isEmpty())
        assertTrue(manager.activeNotifications.isEmpty())
    }

    @Test fun revokingExactAccessLeavesOneFallbackAndNeverReplaysACompletedTimer() {
        val manager = app.getSystemService(NotificationManager::class.java)!!
        val alarms = app.getSystemService(AlarmManager::class.java)!!
        fun pending() = shadowOf(alarms).scheduledAlarms
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(manager).setNotificationsEnabled(true)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        val later = CookTimer("Rest", 240, now, 0)
        KitchenStore(app).use { db ->
            db.saveRecipe(recipe)
            db.updateSession(CookSession(recipe.id, 1.0).add(timer).add(later))
        }
        TimerAlerts.refresh(app, now)
        TimerAlerts.refresh(app, now + 1000)
        assertEquals(2, pending().size)
        // Android removes the precise wake-up with no permission-change broadcast.
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        alarms.cancel(pending().single { it.triggerAtMs == timer.ends }.operation!!)
        val fallback = pending().single()
        assertTrue(fallback.windowLengthMs != 0L)
        assertEquals(timer.ends + 15_000L, fallback.triggerAtMs)
        TimerAlerts.refresh(app, fallback.triggerAtMs)
        assertEquals(later.ends, pending().single().triggerAtMs)
        val done = manager.activeNotifications.single { it.tag == tag(timer) }
        manager.cancel(done.tag, done.id)
        TimerAlerts.refresh(app, fallback.triggerAtMs + 1000L)
        assertNull(manager.activeNotifications.firstOrNull { it.tag == tag(timer) })
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        TimerAlerts.refresh(app, later.ends - 10_000L)
        assertEquals(2, pending().size)
        KitchenSelection(app).select(HouseholdKey("guest", "owner", TEST_ZONE, true, "development"))
        TimerAlerts.refresh(app, later.ends)
        assertTrue(pending().isEmpty())
        assertTrue(manager.activeNotifications.isEmpty())
        KitchenSelection(app).select(null)
    }

    @Test fun editedDurationDistinguishesBothAlertsWithoutChangingTheirTargets() {
        val manager = allow()
        val later = CookTimer(timer.label, 300, now)
        val saved = CookSession(recipe.id, 1.0, showing = false).add(timer).add(later)
        KitchenStore(app).use { db ->
            db.saveRecipe(recipe.copy(steps = listOf(RecipeStep("Heat for 5 minutes"))))
            db.updateSession(saved)
        }
        fun titles() = manager.activeNotifications.associate { it.tag to it.notification.extras.getString(Notification.EXTRA_TITLE) }
        TimerAlerts.refresh(app, now)
        assertTrue(titles().values.single()!!.startsWith("Step 1 (2 min)"))
        TimerAlerts.refresh(app, timer.ends)
        assertEquals("Step 1 (2 min) done", titles()[tag(timer)])
        assertTrue(titles().values.any { it!!.startsWith("Step 1 (5 min)") })
        TimerAlerts.refresh(app, later.ends)
        assertEquals("Step 1 (5 min) done", titles()[tag(later)])
        KitchenStore(app).use { assertEquals(saved, it.cookSession()) }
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
        assertEquals(listOf(other.ends, other.ends + 15_000L),
            alarm.scheduledAlarms.map { it.triggerAtMs }.sorted())
        val countdown = manager.activeNotifications.single().notification
        assertEquals(TimerAlerts.RUNNING, countdown.channelId)
        assertEquals(other.ends, countdown.`when`)
        assertEquals(other.id, shadowOf(countdown.contentIntent).savedIntent.getStringExtra(TimerAlerts.TIMER_ID))
        TimerAlerts.refresh(app, other.ends)
        assertEquals(listOf(timer.ends, timer.ends + 15_000L),
            alarm.scheduledAlarms.map { it.triggerAtMs }.sorted())
        val done = manager.activeNotifications.single { it.tag == tag(other) }
        assertEquals("Cool done", done.notification.extras.getString(Notification.EXTRA_TITLE))
        manager.cancel(done.tag, done.id)
        TimerAlerts.refresh(app, other.ends + 2000)
        assertEquals(1, manager.activeNotifications.size)
        TimerAlerts.refresh(app, timer.ends)
        assertTrue(alarm.scheduledAlarms.isEmpty())
        assertEquals(tag(timer), manager.activeNotifications.single().tag)
        KitchenSelection(app).select(HouseholdKey("guest", "owner", TEST_ZONE, true, "development"))
        TimerAlerts.refresh(app, timer.ends)
        assertTrue(manager.activeNotifications.isEmpty())
        assertTrue(alarm.scheduledAlarms.isEmpty())
        KitchenSelection(app).select(null)
    }

    @Test fun liveCountdownKeepsOneClockAndNeverPromotesFinishedOrRedactedAlerts() {
        allow()
        val short = CookTimer("Rice", 10, now)
        val later = CookTimer("Beans", 800, now)
        val last = CookTimer("Rest", 900, now)
        fun target(value: CookTimer) = TimerTarget.forTimer("local", recipe.id, value)
        fun live(at: Long, vararg values: CookTimer): Notification {
            val ordered = values.toList().ordered(at)
            val next = ordered.first()
            return TimerAlerts.liveNotice(app, recipe.title, ordered, target(next), at, next.label)
        }
        val first = live(now, later, short, last, timer)
        assertEquals(short.ends, first.`when`)
        assertEquals(10_000L, first.timeoutAfter)
        assertTrue(first.extras.getBoolean(REQUEST_LIVE))
        assertTrue(first.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
        assertTrue(first.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
        assertTrue(first.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertEquals(Notification.VISIBILITY_PRIVATE, first.visibility)
        assertNull(first.publicVersion)
        assertNull(first.contentView)
        assertNull(first.bigContentView)
        val details = first.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString()
        assertEquals(listOf("Soup · ${timerFinishTime(app, short.ends)}",
            "Step 1 · ${timerFinishTime(app, timer.ends)}", "+2 more"), details.lines())

        TimerAlerts.showLockScreenClock(app, true)
        val second = live(short.ends, timer, short, later)
        assertEquals(timer.ends, second.`when`)
        assertNotEquals(first.contentIntent, second.contentIntent)
        assertEquals(110_000L, second.timeoutAfter)
        val body = second.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString()
        assertTrue(body.endsWith("Rice · Done"))
        assertTrue(body.contains("Beans · ${timerFinishTime(app, later.ends)}"))
        val redacted = requireNotNull(second.publicVersion)
        assertEquals(timer.ends, redacted.`when`)
        assertFalse(redacted.extras.getBoolean(REQUEST_LIVE))
        assertNull(redacted.extras.getCharSequence(Notification.EXTRA_BIG_TEXT))
        assertNull(redacted.contentIntent)
        val alert = TimerAlerts.finishedNotice(app, short, recipe.title, target(short), short.ends)
        assertFalse(alert.extras.getBoolean(REQUEST_LIVE))
    }

    @Test fun unsupportedDevicesKeepAllCountdownClocksEvenWithThePreferenceEnabled() {
        allow()
        assertFalse(TimerAlerts.liveCountdown(app))
        TimerAlerts.showLiveCountdown(app, true)
        assertTrue(TimerAlerts.liveCountdown(app))
        assertFalse(canPromoteCountdown(app))
        val target = TimerTarget.forTimer("local", recipe.id, timer)
        val fallback = TimerAlerts.countdownNotice(app, recipe.title, listOf(timer), target, now, 1000)
        assertFalse(fallback.extras.getBoolean(REQUEST_LIVE))
        assertNotNull(fallback.contentView)
        assertNotNull(fallback.bigContentView)
        TimerAlerts.showLiveCountdown(app, false)
        assertFalse(TimerAlerts.liveCountdown(app))
    }

    @Test fun expandedCountdownReordersAtDeadlineAndClearsAllPreviousRowsWhenReused() {
        val first = CookTimer("Noodles", 30, now, 0)
        val last = CookTimer("Braise", 10751, now)
        val warm = CookTimer("Warm", 15000, now)
        val host = FrameLayout(app)
        val elapsed = 1_234_000L
        fun card(title: String, time: Long, vararg timers: CookTimer) =
            timerBoard(app, title, timers.toList().ordered(time), time, elapsed)
        val view = card("Soup", now, warm, first, last, timer).apply(app, host)
        val others = view.findViewById<LinearLayout>(R.id.countdown_others)
        fun text(id: Int) = view.findViewById<TextView>(id).text.toString()
        val clock = view.findViewById<Chronometer>(R.id.countdown_clock)
        assertTrue(clock.isCountDown)
        assertEquals(elapsed + 30_000L, clock.base)
        assertEquals(first.label, text(R.id.countdown_name))
        assertTrue(text(R.id.countdown_when).startsWith("Done at "))
        assertEquals(1, others.childCount)
        assertEquals(timer.label, text(R.id.countdown_other_name))
        assertEquals("+2 more", text(R.id.countdown_more))
        card("Soup", first.ends, first, last, timer).reapply(app, view)
        assertEquals(timer.label, text(R.id.countdown_name))
        assertEquals(elapsed + 90_000L, clock.base)
        assertEquals(2, others.childCount)
        val other = others.getChildAt(0).findViewById<Chronometer>(R.id.countdown_other_clock)
        assertTrue(other.isCountDown)
        assertEquals(elapsed + last.ends - first.ends, other.base)
        assertEquals(View.VISIBLE, others.getChildAt(1).findViewById<View>(R.id.countdown_done).visibility)
        assertEquals(View.GONE, others.getChildAt(1).findViewById<View>(R.id.countdown_other_clock).visibility)
        assertEquals(View.GONE, view.findViewById<View>(R.id.countdown_more).visibility)
        card("Different recipe", now, warm).reapply(app, view)
        assertEquals("Different recipe", text(R.id.countdown_recipe))
        assertEquals("Warm", text(R.id.countdown_name))
        assertEquals("", text(R.id.countdown_more))
        assertEquals(0, others.childCount)
    }

    @Test fun lockScreenClockIsOptInAndChangesWithTheActiveKitchenAndDeadline() {
        val manager = allow()
        val second = CookTimer("Private broth", 180, now, 0)
        val session = CookSession(recipe.id, 1.0, showing = false).add(second).add(timer)
        KitchenStore(app).use { db -> db.saveRecipe(recipe); db.updateSession(session) }
        fun countdown() = manager.activeNotifications.single { it.id == 201 }.notification
        fun verify(at: Long, deadline: Long) {
            TimerAlerts.refresh(app, at)
            val full = countdown()
            assertEquals(Notification.VISIBILITY_PRIVATE, full.visibility)
            assertEquals(recipe.title, full.extras.getString(Notification.EXTRA_TEXT))
            val clock = requireNotNull(full.publicVersion)
            assertEquals(TimerAlerts.RUNNING, clock.channelId)
            assertEquals(deadline, clock.`when`)
            assertEquals(deadline - at, clock.timeoutAfter)
            assertTrue(clock.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER))
            assertTrue(clock.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
            assertEquals("Cooking timer", clock.extras.getString(Notification.EXTRA_TITLE))
            assertTrue(clock.extras.getString(Notification.EXTRA_TEXT)!!.startsWith("Done at "))
            assertNull(clock.contentIntent)
            assertNull(clock.deleteIntent)
            assertTrue(clock.actions.isNullOrEmpty())
            assertNull(clock.publicVersion)
        }
        assertFalse(TimerAlerts.lockScreenClock(app))
        TimerAlerts.refresh(app, now)
        assertNull(countdown().publicVersion)
        TimerAlerts.showLockScreenClock(app, true)
        verify(now, timer.ends)
        verify(timer.ends + 15_000, second.ends)
        val finished = manager.activeNotifications.single { it.id == 202 }.notification
        assertNull(finished.publicVersion)
        assertEquals(timerFinishTime(app, timer.ends), finished.extras.getString(Notification.EXTRA_SUB_TEXT))
        KitchenSelection(app).select(HouseholdKey("guest", "owner", TEST_ZONE, true, "development"))
        assertTrue(manager.activeNotifications.isEmpty())
        KitchenSelection(app).select(null)
        verify(timer.ends + 20_000, second.ends)
        TimerAlerts.showLockScreenClock(app, false)
        assertFalse(manager.activeNotifications.any { it.id == 201 })
        TimerAlerts.refresh(app, timer.ends + 25_000)
        assertNull(countdown().publicVersion)
        assertFalse(TimerAlerts.repeating(app))
        KitchenStore(app).use { assertEquals(session, it.cookSession(timer.ends)) }
    }

    @Test fun stopSilencesOnlyMatchingDeadlineAndDoesNotReplayAfterSwitchOrPermissionChange() {
        val manager = allow()
        val other = CookTimer("Other", 120, now)
        val saved = CookSession(recipe.id, 1.0, showing = false).add(timer).add(other)
        fun refresh() = TimerAlerts.refresh(app, timer.ends)
        KitchenStore(app).use { db -> db.saveRecipe(recipe); db.updateSession(saved) }
        refresh()
        val notice = manager.activeNotifications.single { it.tag == tag(timer) }.notification
        assertEquals(Notification.VISIBILITY_PRIVATE, notice.visibility)
        assertEquals(0, notice.flags and Notification.FLAG_INSISTENT)
        assertEquals(listOf("Stop", "Open"), notice.actions.map { it.title.toString() })
        val stop: PendingIntent = notice.actions.first().actionIntent
        assertTrue(shadowOf(stop).isBroadcast)
        val stopIntent = shadowOf(stop).savedIntent
        assertEquals(TimerAlerts.STOP, stopIntent.action)
        assertEquals(TimerReceiver::class.java.name, stopIntent.component?.className)
        assertEquals(tag(timer), stopIntent.dataString)
        assertNull(stopIntent.extras)
        val open = shadowOf(notice.actions.last().actionIntent).savedIntent
        assertEquals(TimerAlerts.OPEN, open.action)
        assertEquals(timer.id, open.getStringExtra(TimerAlerts.TIMER_ID))
        assertEquals(stopIntent.data, open.data)
        TimerReceiver().onReceive(app, stopIntent)
        assertEquals(tag(other), manager.activeNotifications.single().tag)
        KitchenSelection(app).select(HouseholdKey("guest", "owner", TEST_ZONE, true, "development"))
        refresh()
        assertTrue(manager.activeNotifications.isEmpty())
        KitchenSelection(app).select(null)
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        refresh()
        allow()
        refresh()
        assertTrue(manager.activeNotifications.isEmpty())
        KitchenStore(app).use { db -> assertEquals(saved, db.cookSession(timer.ends)) }
        val replaced = timer.copy(seconds = timer.seconds - 1)
        KitchenStore(app).use { db -> db.updateSession(saved.copy(timers = listOf(replaced))) }
        refresh()
        TimerReceiver().onReceive(app, stopIntent)
        assertEquals(tag(replaced), manager.activeNotifications.single().tag)
    }

    @Test fun repeatingSoundIsOptInTimeBoundAndCanBeStoppedWithoutModifyingFood() {
        val manager = allow()
        val late = CookTimer("Late", 55, now)
        val expired = CookTimer("Old", 10, now - 600_000)
        KitchenStore(app).use { db ->
            db.saveRecipe(recipe)
            db.updateSession(CookSession(recipe.id, 1.0, showing = false).add(timer).add(late).add(expired))
        }
        assertFalse(TimerAlerts.repeating(app))
        TimerAlerts.repeatSound(app, true)
        TimerAlerts.refresh(app, timer.ends)
        val notices = manager.activeNotifications.associate { it.tag to it.notification }
        assertEquals(setOf(tag(timer), tag(late)), notices.keys)
        val fresh = notices.getValue(tag(timer))
        assertTrue(fresh.flags and Notification.FLAG_INSISTENT != 0)
        assertEquals(300_000L, fresh.timeoutAfter)
        assertEquals(0, notices.getValue(tag(late)).flags and Notification.FLAG_INSISTENT)
        TimerAlerts.repeatSound(app, false)
        TimerAlerts.refresh(app, timer.ends)
        assertEquals(tag(late), manager.activeNotifications.single().tag)
        KitchenStore(app).use { db ->
            assertEquals(3, db.cookSession(timer.ends)!!.timers.size)
            assertTrue(db.items().isEmpty())
        }
    }

    @Test fun previouslyDeliveredTimerDoesNotRingAgainOnUpgrade() {
        val manager = allow()
        KitchenStore(app).use { db ->
            db.saveRecipe(recipe)
            db.updateSession(CookSession(recipe.id, 1.0, showing = false).add(timer))
        }
        val prefs = app.getSharedPreferences("cook-notices", Context.MODE_PRIVATE)
        prefs.edit().putStringSet("delivered", setOf(timer.id)).apply()
        TimerAlerts.refresh(app, timer.ends)
        assertTrue(manager.activeNotifications.isEmpty())
        assertEquals(setOf(tag(timer)), prefs.getStringSet("delivered", null))
        TimerAlerts.refresh(app, timer.ends + 601_000)
        assertTrue(prefs.getStringSet("recent", null)!!.isEmpty())
    }

    @Test fun blockedFinishChannelPreservesCountdownUntilDeadlineWithoutPostingALateAlert() {
        val manager = allow()
        val alarm = shadowOf(app.getSystemService(AlarmManager::class.java)!!)
        manager.createNotificationChannel(android.app.NotificationChannel(TimerAlerts.DONE, "Disabled",
            NotificationManager.IMPORTANCE_NONE))
        KitchenStore(app).use { db ->
            db.saveRecipe(recipe)
            db.updateSession(CookSession(recipe.id, 1.0, showing = false).add(timer))
        }
        assertFalse(app.alertAccess().canFinish)
        TimerAlerts.refresh(app, now)
        assertEquals(timer.ends, alarm.scheduledAlarms.single().triggerAtMs)
        assertEquals(TimerAlerts.RUNNING, manager.activeNotifications.single().notification.channelId)
        TimerAlerts.refresh(app, timer.ends)
        assertTrue(alarm.scheduledAlarms.isEmpty())
        assertTrue(manager.activeNotifications.isEmpty())
        assertEquals(ChannelState.Off, app.alertAccess().finished)
        val recent = app.getSharedPreferences("cook-notices", Context.MODE_PRIVATE).getStringSet("recent", null)
        assertEquals(setOf("${timer.ends}|${tag(timer)}"), recent)
        KitchenStore(app).use { db -> assertEquals(listOf(timer), db.cookSession(timer.ends)!!.timers) }
    }

    @Test fun blockedCountdownStillSchedulesAndDeliversTheFinishedTimer() {
        val manager = allow()
        val alarm = shadowOf(app.getSystemService(AlarmManager::class.java)!!)
        manager.createNotificationChannel(android.app.NotificationChannel(TimerAlerts.RUNNING, "Disabled",
            NotificationManager.IMPORTANCE_NONE))
        KitchenStore(app).use { db ->
            db.saveRecipe(recipe)
            db.updateSession(CookSession(recipe.id, 1.0, showing = false).add(timer))
        }
        TimerAlerts.refresh(app, now)
        assertEquals(timer.ends, alarm.scheduledAlarms.single().triggerAtMs)
        assertTrue(manager.activeNotifications.isEmpty())
        assertEquals(ChannelState.Off, app.alertAccess().countdown)
        assertEquals(ChannelState.On, app.alertAccess().finished)
        TimerAlerts.refresh(app, timer.ends)
        assertEquals(TimerAlerts.DONE, manager.activeNotifications.single().notification.channelId)
        assertTrue(alarm.scheduledAlarms.isEmpty())
    }

    @Test fun restoringNotificationsOnlyArmsTimersThatAreStillRunning() {
        val manager = allow()
        TimerAlerts.repeatSound(app, true)
        val next = CookTimer("Beans", 185, now)
        val saved = CookSession(recipe.id, 1.0, showing = false).add(timer).add(next)
        KitchenStore(app).use { db -> db.saveRecipe(recipe); db.updateSession(saved) }
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        TimerAlerts.refresh(app, now)
        assertTrue(manager.activeNotifications.isEmpty())
        allow()
        // No receiver ran while the app was closed and alerts were off.
        TimerAlerts.refresh(app, timer.ends + 1_000)
        assertEquals(listOf(TimerAlerts.RUNNING), manager.activeNotifications.map { it.notification.channelId })
        assertEquals(next.ends, manager.activeNotifications.single().notification.`when`)
        TimerAlerts.refresh(app, next.ends)
        val alert = manager.activeNotifications.single()
        assertEquals(tag(next), alert.tag)
        assertNotEquals(0, alert.notification.flags and Notification.FLAG_INSISTENT)
        TimerAlerts.silence(app, TimerTarget.forTimer("local", recipe.id, next).address)
        TimerAlerts.refresh(app, next.ends + 1_000)
        assertTrue(manager.activeNotifications.isEmpty())
        KitchenStore(app).use { assertEquals(saved, it.cookSession(next.ends)) }
    }

    @Test fun accessRestoredInAnotherKitchenCannotReplayADeadlineFromTheMutedKitchen() {
        val manager = allow()
        KitchenStore(app).use { db ->
            db.saveRecipe(recipe)
            db.updateSession(CookSession(recipe.id, 1.0, showing = false).add(timer))
        }
        shadowOf(manager).setNotificationsEnabled(false)
        TimerAlerts.refresh(app, now)
        KitchenSelection(app).select(HouseholdKey("guest", "owner", TEST_ZONE, true, "development"))
        shadowOf(manager).setNotificationsEnabled(true)
        TimerAlerts.refresh(app, timer.ends + 1_000)
        KitchenSelection(app).select(null)
        TimerAlerts.refresh(app, timer.ends + 2_000)
        assertTrue(manager.activeNotifications.isEmpty())
        KitchenStore(app).use { assertEquals(listOf(timer), it.cookSession(timer.ends)!!.timers) }
    }

    @Test fun switchingKitchenRetiresActiveAndFinishedAlertsBeforeAnotherRefresh() {
        val manager = allow()
        val source = HouseholdKey("guest", "owner", TEST_ZONE, true, "development")
        val boiled = CookTimer("Potatoes", 30, now - 31_000)
        KitchenStore(app).use { db ->
            db.saveRecipe(recipe)
            db.updateSession(CookSession(recipe.id, 1.0, showing = false).add(boiled).add(timer))
        }
        TimerAlerts.refresh(app, now)
        assertEquals(2, manager.activeNotifications.size)
        KitchenSelection(app).select(source)
        assertTrue(manager.activeNotifications.isEmpty())
        val alarm = shadowOf(app.getSystemService(AlarmManager::class.java)!!)
        assertTrue(alarm.scheduledAlarms.isEmpty())
        KitchenSelection(app).select(null)
        TimerAlerts.refresh(app, now)
        assertEquals(TimerAlerts.RUNNING, manager.activeNotifications.single().notification.channelId)
        TimerAlerts.refresh(app, timer.ends)
        assertEquals(tag(timer), manager.activeNotifications.single().tag)
        KitchenSelection(app).select(source)
        assertTrue(manager.activeNotifications.isEmpty())
        KitchenSelection(app).select(null)
        TimerAlerts.refresh(app, timer.ends)
        assertTrue(manager.activeNotifications.isEmpty())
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
