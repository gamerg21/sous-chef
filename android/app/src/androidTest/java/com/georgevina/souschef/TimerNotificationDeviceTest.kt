package com.georgevina.souschef

import android.app.Notification
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Parcel
import android.os.SystemClock
import android.view.View
import android.widget.Chronometer
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.createBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TimerNotificationDeviceTest {
    private fun transported(notice: Notification): Notification {
        val parcel = Parcel.obtain()
        return try {
            notice.writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            Notification.CREATOR.createFromParcel(parcel)
        } finally { parcel.recycle() }
    }

    @Test fun accessMatchesAndroidWithoutPostingOrChangingChannels() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = requireNotNull(app.getSystemService(android.app.NotificationManager::class.java))
        val before = manager.notificationChannels.associate { it.id to (it.importance to it.sound) }
        val access = app.alertAccess()
        val allowed = manager.areNotificationsEnabled() && (android.os.Build.VERSION.SDK_INT < 33 ||
            app.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED)
        assertEquals(allowed, access.notifications)
        assertEquals(android.os.Build.VERSION.SDK_INT < 31 ||
            app.getSystemService(android.app.AlarmManager::class.java)!!.canScheduleExactAlarms(), access.exact)
        for ((id, destination, enabled) in listOf(
                Triple(TimerAlerts.DONE, AlertDestination.Finish, access.canFinish),
                Triple(TimerAlerts.RUNNING, AlertDestination.Countdown, access.canCountDown),
                Triple(ExpiryAlerts.CHANNEL, AlertDestination.Expiry, access.canRemind))) {
            assertEquals(allowed && before[id]?.first != android.app.NotificationManager.IMPORTANCE_NONE, enabled)
            val settings = access.destination(destination).intent(app)
            assertEquals(app.packageName, settings.getStringExtra(android.provider.Settings.EXTRA_APP_PACKAGE))
            if (allowed && id in before) {
                assertEquals(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, settings.action)
                assertEquals(id, settings.getStringExtra(android.provider.Settings.EXTRA_CHANNEL_ID))
            } else assertEquals(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS, settings.action)
        }
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            val exact = AlertDestination.Exact.intent(app)
            assertEquals(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, exact.action)
            assertEquals("package:${app.packageName}", exact.dataString)
        }
        assertEquals(before, manager.notificationChannels.associate { it.id to (it.importance to it.sound) })
        assertEquals(access, app.alertAccess())
    }

    @Test fun publicCountdownRendersOnlyTheSystemClockAndDeadline() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val host = instrumentation.targetContext.applicationContext as android.app.Application
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        FixtureApplication(host, key).use { app ->
            val now = System.currentTimeMillis()
            val privateName = "Private lemon custard"
            val title = "Birthday menu"
            val timer = CookTimer(privateName, 184, now)
            val target = TimerTarget.forTimer(key.database, newId(), timer)
            fun notice() = transported(TimerAlerts.countdownNotice(app, title,
                listOf(timer, CookTimer("Secret broth", 960, now)), target, now, SystemClock.elapsedRealtime()))
            assertNull(notice().publicVersion)
            TimerAlerts.showLockScreenClock(app, true)
            val full = notice()
            assertEquals(Notification.VISIBILITY_PRIVATE, full.visibility)
            assertEquals(title, full.extras.getString(Notification.EXTRA_TEXT))
            val clock = requireNotNull(full.publicVersion)
            assertEquals("Cooking timer", clock.extras.getString(Notification.EXTRA_TITLE))
            assertEquals(timerFinishTime(host, timer.ends), clock.extras.getString(Notification.EXTRA_TEXT))
            assertEquals(timer.ends, clock.`when`)
            assertNull(clock.contentIntent)
            assertNull(clock.deleteIntent)
            assertNull(clock.fullScreenIntent)
            assertTrue(clock.actions.isNullOrEmpty())
            for (field in clock.extras.keySet()) {
                val value = clock.extras.get(field).toString()
                for (secret in listOf(title, privateName, "Secret broth", timer.id, key.account, key.database))
                    assertFalse(value.contains(secret))
            }
            instrumentation.runOnMainSync {
                val view = Notification.Builder.recoverBuilder(host, clock).createContentView().apply(host, FrameLayout(host))
                val density = host.resources.displayMetrics.density
                fun px(dp: Int) = (dp * density).roundToInt()
                view.measure(View.MeasureSpec.makeMeasureSpec(px(330), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(px(110), View.MeasureSpec.AT_MOST))
                view.layout(0, 0, view.measuredWidth, view.measuredHeight)
                val texts = mutableListOf<TextView>()
                fun visit(node: View) {
                    if (node.visibility != View.VISIBLE) return
                    if (node is TextView) texts.add(node)
                    if (node is android.view.ViewGroup) repeat(node.childCount) { visit(node.getChildAt(it)) }
                }
                visit(view)
                val live = texts.filterIsInstance<Chronometer>().single()
                assertTrue(live.isCountDown && live.width > 0 && live.height > 0)
                val end = System.currentTimeMillis() + live.base - SystemClock.elapsedRealtime()
                assertTrue(kotlin.math.abs(end - timer.ends) < 1000L)
                assertTrue(texts.any { it.text.toString() == "Cooking timer" })
                assertTrue(texts.none { it.text.contains(title) || it.text.contains(privateName) })
                if (InstrumentationRegistry.getArguments().getString("preview") == "true") {
                    val image = createBitmap(view.width, view.height)
                    val dark = host.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                        Configuration.UI_MODE_NIGHT_YES
                    val canvas = Canvas(image)
                    canvas.drawColor(if (dark) 0xff242625.toInt() else 0xfff6f7f4.toInt())
                    view.draw(canvas)
                    File(host.cacheDir, "timer-public-test.png").outputStream().use {
                        check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
                    }
                }
            }
        }
    }

    // Build and inflate the real platform notification from an isolated cache.
    // Never post it, change notification settings or switch the active kitchen.
    @Test fun restoredTimersMoveBetweenLiveCountdownAndDoneAcrossDeadlines() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        check(!app.getDatabasePath(key.database).exists())
        val now = System.currentTimeMillis()
        val recipe = Recipe(title = "Lemon and asparagus risotto")
        val rice = CookTimer("Rice", 576, now)
        val vegetables = CookTimer("Steam asparagus", 1165, now)
        val stock = CookTimer("Vegetable stock", 10751, now)
        val extra = CookTimer("Cool overnight batch", 14400, now)
        val saved = CookSession(recipe.id, 1.0, showing = false).add(stock).add(rice).add(vegetables)
        val preview = InstrumentationRegistry.getArguments().getString("preview") == "true"
        try {
            KitchenStore(app, key).use { db -> db.saveRecipe(recipe); db.updateSession(saved) }
            val session = KitchenStore(app, key).use { requireNotNull(it.cookSession(now)) }
            assertEquals(saved, session)
            val target = TimerTarget.forTimer(key.database, recipe.id, rice)
            assertTrue(target.matches(key.database, session))
            assertFalse(target.matches("local", session))
            val finish = transported(TimerAlerts.finishedNotice(app, rice, recipe.title, target, rice.ends))
            assertEquals(listOf("Stop", "Open"), finish.actions.map { it.title.toString() })
            assertEquals(finish.contentIntent, finish.actions.last().actionIntent)
            assertNotEquals(finish.contentIntent, finish.actions.first().actionIntent)
            assertEquals(Notification.VISIBILITY_PRIVATE, finish.visibility)
            assertEquals(timerFinishTime(app, rice.ends), finish.extras.getString(Notification.EXTRA_SUB_TEXT))
            assertNull(finish.publicVersion)
            val density = app.resources.displayMetrics.density
            fun px(dp: Int) = (dp * density).roundToInt()
            val sheet = if (preview) createBitmap(px(380), px(775)) else null
            instrumentation.runOnMainSync {
                val canvas = sheet?.let { Canvas(it) }
                val night = app.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                    Configuration.UI_MODE_NIGHT_YES
                val background = if (night) 0xff242625.toInt() else 0xfff6f7f4.toInt()
                canvas?.drawColor(background)
                val host = FrameLayout(app)
                var previous: View? = null
                fun show(index: Int, at: Long, timers: List<CookTimer>): View {
                    val sorted = timers.ordered(at)
                    val first = sorted.first()
                    val opening = TimerTarget.forTimer(key.database, recipe.id, first)
                    val elapsed = SystemClock.elapsedRealtime()
                    val countdown = transported(TimerAlerts.countdownNotice(app, recipe.title, sorted, opening, at, elapsed))
                    assertEquals(first.ends, countdown.`when`)
                    assertEquals(Notification.VISIBILITY_PRIVATE, countdown.visibility)
                    assertEquals(TimerAlerts.RUNNING, countdown.channelId)
                    val builder = Notification.Builder.recoverBuilder(app, countdown)
                    val small = builder.createContentView().apply(app, host)
                    small.measure(View.MeasureSpec.makeMeasureSpec(px(360), View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(px(90), View.MeasureSpec.AT_MOST))
                    small.layout(0, 0, small.measuredWidth, small.measuredHeight)
                    val smallClock = small.findViewById<Chronometer>(R.id.countdown_clock)
                    assertTrue(smallClock.isCountDown)
                    assertEquals(elapsed + first.ends - at, smallClock.base)
                    if (index == 0) canvas?.apply {
                        save()
                        translate(px(10).toFloat(), px(6).toFloat())
                        small.draw(this)
                        restore()
                    }
                    val expanded = requireNotNull(builder.createBigContentView())
                    val view = previous?.also { expanded.reapply(app, it) } ?: expanded.apply(app, host)
                    previous = view
                    val clock = view.findViewById<Chronometer>(R.id.countdown_clock)
                    assertTrue(clock.isCountDown)
                    assertEquals(elapsed + first.ends - at, clock.base)
                    view.measure(View.MeasureSpec.makeMeasureSpec(px(360), View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(px(252), View.MeasureSpec.AT_MOST))
                    view.layout(0, 0, view.measuredWidth, view.measuredHeight)
                    assertTrue(clock.width > 0 && clock.height > 0)
                    for (id in listOf(R.id.countdown_recipe, R.id.countdown_name, R.id.countdown_clock, R.id.countdown_when)) {
                        val text = view.findViewById<TextView>(id)
                        assertTrue(ColorUtils.calculateContrast(text.currentTextColor, background) >= 4.5)
                    }
                    assertEquals(first.label, view.findViewById<TextView>(R.id.countdown_name).text.toString())
                    canvas?.apply {
                        save()
                        translate(px(10).toFloat(), px(index * 222 + 105).toFloat())
                        view.draw(this)
                        restore()
                    }
                    return view
                }
                val crowded = show(0, now, session.timers + extra)
                val compact = app.resources.configuration.fontScale > 1.35f
                val overflow = crowded.findViewById<TextView>(R.id.countdown_more)
                assertEquals(if (compact) "+3 more" else "+2 more", overflow.text.toString())
                val next = show(1, rice.ends, session.timers)
                val rows = next.findViewById<LinearLayout>(R.id.countdown_others)
                if (!compact) {
                    assertEquals(2, rows.childCount)
                    val done = rows.getChildAt(1)
                    assertEquals("Rice", done.findViewById<TextView>(R.id.countdown_other_name).text.toString())
                    assertEquals(View.VISIBLE, done.findViewById<View>(R.id.countdown_done).visibility)
                }
                val single = show(2, vegetables.ends, listOf(stock))
                assertEquals(0, single.findViewById<LinearLayout>(R.id.countdown_others).childCount)
                assertEquals(View.GONE, single.findViewById<View>(R.id.countdown_more).visibility)
            }
            if (sheet != null) File(app.cacheDir, "cook-notice-test.png").outputStream().use {
                check(sheet.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            KitchenStore(app, key).use { assertEquals(saved, it.cookSession(now)) }
        } finally { app.deleteDatabase(key.database) }
    }
}
