package com.georgevina.souschef

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Bundle
import java.io.File
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

// Only compiled into the disposable, offline reminderCheck package. A
// foreground adb launch can exercise the posted intents without pulling
// down the notification shade or reading another app's notifications.
class ReminderCheck : Activity() {
    private val manager get() = requireNotNull(getSystemService(NotificationManager::class.java))
    private val pantry by lazy { getSharedPreferences("pantry", MODE_PRIVATE) }
    private val report get() = File(filesDir, "reminder-result")
    private var handled = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        check(BuildConfig.DEBUG && packageName == "com.georgevina.souschef.remindercheck")
        report.writeText("starting")
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || handled) return
        handled = true
        val step = intent.getStringExtra("step")
        window.decorView.post {
            try {
                when (step) {
                    "arm" -> arm()
                    "widgetSeed", "widgetLocal", "widgetBack" -> widgetKitchen(step)
                    "pinShopping", "pinExpiry", "pinTonight" -> pin(step.removePrefix("pin"))
                    "timers" -> timers()
                    "liveStart" -> {
                        check(!TimerAlerts.liveCountdown(this) && !TimerAlerts.lockScreenClock(this))
                        TimerAlerts.showLiveCountdown(this, true)
                        timers()
                    }
                    "liveOff", "liveOn", "liveCheck" -> {
                        check(android.os.Build.VERSION.SDK_INT >= 36)
                        val enabled = step != "liveOn"
                        val result = inspectLive(enabled, step != "liveOff")
                        if (step != "liveCheck") {
                            TimerAlerts.showLockScreenClock(this, true)
                            TimerAlerts.showLiveCountdown(this, !enabled)
                            TimerAlerts.refresh(this)
                        }
                        report.writeText("$step $result")
                    }
                    "clockStart" -> {
                        check(!TimerAlerts.lockScreenClock(this))
                        TimerAlerts.showLockScreenClock(this, true)
                        timers()
                    }
                    // NotificationManager replaces a posted card asynchronously.
                    // Inspect each result on the next launch, before any refresh.
                    "clockHide", "clockShow" -> {
                        val enabled = step == "clockShow"
                        inspectClock(!enabled)
                        TimerAlerts.showLockScreenClock(this, enabled)
                        TimerAlerts.refresh(this)
                        report.writeText("$step requested")
                    }
                    "clockCheck" -> {
                        inspectClock(true)
                        report.writeText("clockCheck verified exact=${TimerAlerts.exact(this)}")
                    }
                    "timersAcrossScreens" -> {
                        timers(acrossScreens = true)
                        startActivity(android.content.Intent(this, MainActivity::class.java))
                    }
                    "timerTiming" -> timerTiming()
                    "timersMuted" -> timers(muted = true)
                    "timersAllowed", "timersAway", "timersBack" -> restoreTimers(step)
                    "restart" -> {
                        // Stagger deadlines to exercise rearming after both boot and delivery.
                        arm()
                        timers(requireNotNull(KitchenSelection(this).current()))
                    }
                    "stopTimer", "openTimer", "finishedAway" -> timerAction(step)
                    "finishedBack" -> {
                        val selection = KitchenSelection(this)
                        check(selection.current() == null && manager.activeNotifications.isEmpty())
                        check(getDatabasePath(timerKitchen.database).isFile)
                        selection.select(timerKitchen)
                        TimerAlerts.refresh(this)
                        check(manager.activeNotifications.isEmpty())
                        KitchenStore(this, timerKitchen).use { db ->
                            val session = requireNotNull(db.cookSession())
                            check(session.timers.size == 2 && session.timers.all { it.ends <= System.currentTimeMillis() })
                        }
                        report.writeText("finishedBack")
                    }
                    "cook", "pantry" -> open(step)
                    "switch" -> switch()
                    else -> error("Unknown check")
                }
            } catch (failure: Exception) {
                report.writeText("failed $step ${failure.javaClass.simpleName} at ${failure.stackTrace.firstOrNull()?.lineNumber}")
            } finally {
                finish()
            }
        }
    }

    // Only the disposable offline check can request launcher placement.
    // The launcher still requires an explicit confirmation for each widget.
    private fun pin(name: String) {
        val kind = WidgetKind.valueOf(name)
        val manager = android.appwidget.AppWidgetManager.getInstance(this)
        val provider = android.content.ComponentName(this, kind.provider)
        check(manager.getAppWidgetIds(provider).isEmpty())
        check(manager.requestPinAppWidget(provider, null, null))
        report.writeText("requested $name")
    }

    private fun widgetKitchen(step: String) {
        val selection = KitchenSelection(this)
        val source = HouseholdKey("widget-guest", "widget-owner", TEST_ZONE, true, "development")
        val path = getDatabasePath(source.database)
        when (step) {
            "widgetSeed" -> {
                check(selection.current() == null && !path.exists() && !getDatabasePath("kitchen.db").exists())
                val day = java.time.LocalDate.now()
                KitchenStore(this, source).use { db ->
                    listOf("Spinach", "Greek yogurt", "Peas", "Bread").forEachIndexed { i, name ->
                        db.save(Food(name = name, place = if (i < 2) Place.Fridge else Place.Freezer,
                            expires = day.plusDays(i.toLong())))
                    }
                    listOf("Milk", "Eggs", "Lemons", "Basil").forEachIndexed { i, name ->
                        db.save(Food(name = name, shopping = true, createdAt = i.toLong()))
                    }
                    val dinner = Recipe(title = "Lemon chicken", servings = 2,
                        ingredients = listOf(Ingredient("Chicken", 1.0, "each")))
                    val breakfast = Recipe(title = "Spinach omelet", servings = 2)
                    db.saveRecipe(dinner)
                    db.saveRecipe(breakfast)
                    db.saveMeal(PlannedMeal(dinner.id, day, servings = 4))
                    db.saveMeal(PlannedMeal(breakfast.id, day.plusDays(1), slot = MealSlot.Breakfast))
                }
                KitchenStore(this).use { it.save(Food(name = "Pears", shopping = true)) }
                FirstLaunch(this).complete()
                intelligenceSettings().edit().putBoolean("enabled", false).apply()
                selection.select(source)
            }
            "widgetLocal" -> {
                check(selection.current() == source)
                selection.select(null)
            }
            "widgetBack" -> {
                check(selection.current() == null && path.isFile)
                selection.select(source)
            }
        }
        report.writeText(step)
    }

    private fun silentChannel(id: String) {
        val channel = NotificationChannel(id, "Silent check $id", NotificationManager.IMPORTANCE_LOW)
        channel.setSound(null, null)
        channel.enableVibration(false)
        manager.createNotificationChannel(channel)
        val stored = requireNotNull(manager.getNotificationChannel(id))
        check(stored.sound == null && !stored.shouldVibrate())
    }

    private fun timers(existing: KitchenSource? = null, muted: Boolean = false, acrossScreens: Boolean = false) {
        check(alertAccess().notifications == !muted && KitchenSelection(this).current() == existing)
        silentChannel(TimerAlerts.RUNNING)
        silentChannel(TimerAlerts.DONE)
        val kitchen = if (muted) timerKitchen else existing ?: HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        check(existing != null || !getDatabasePath(kitchen.database).exists())
        FirstLaunch(this).complete()
        intelligenceSettings().edit().putBoolean("enabled", false).apply()
        val recipe = Recipe(title = "Lemon rice", steps = listOf(RecipeStep("Stir in the lemon.")))
        val now = System.currentTimeMillis()
        val rice = CookTimer("Rice", if (muted) 12 else if (existing == null) 25 else 120, now, 0)
        val beans = CookTimer("Beans", when {
            acrossScreens -> 85
            muted -> 70
            existing == null -> 25
            else -> 165
        }, now, 0)
        KitchenStore(this, kitchen).use { db ->
            db.saveRecipe(recipe)
            db.updateSession(CookSession(recipe.id, 1.0, page = 1, showing = false).add(rice).add(beans))
        }
        KitchenSelection(this).select(kitchen)
        TimerAlerts.refresh(this)
        if (muted) {
            check(manager.activeNotifications.isEmpty())
            report.writeText("muted ${rice.ends / 1000} ${beans.ends / 1000}")
            return
        }
        val countdown = manager.activeNotifications.single().notification
        check(countdown.channelId == TimerAlerts.RUNNING && countdown.timeoutAfter > 0)
        val times = "timers ${rice.ends / 1000}"
        report.writeText(when {
            acrossScreens -> "$times ${beans.ends / 1000} exact=${TimerAlerts.exact(this)}"
            existing == null -> times
            else -> "${report.readText()} $times ${beans.ends / 1000} exact=${TimerAlerts.exact(this)}"
        })
    }

    @androidx.annotation.RequiresApi(36)
    private fun inspectLive(enabled: Boolean, publicClock: Boolean): String {
        inspectClock(publicClock)
        check(TimerAlerts.liveCountdown(this) == enabled)
        val card = manager.activeNotifications.single().notification
        val allowed = canPromoteCountdown(this)
        val requested = card.extras.getBoolean(REQUEST_LIVE)
        val promoted = card.flags and Notification.FLAG_PROMOTED_ONGOING != 0
        val eligible = card.hasPromotableCharacteristics()
        check(requested == (enabled && allowed))
        if (requested) {
            check(eligible && card.contentView == null && card.bigContentView == null)
            check(card.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
            val details = card.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString()
            check(details.contains("Beans") && details.contains("Lemon rice"))
        } else {
            check(!promoted && card.contentView != null && card.bigContentView != null)
        }
        return "allowed=$allowed requested=$requested eligible=$eligible promoted=$promoted exact=${TimerAlerts.exact(this)}"
    }

    private fun inspectClock(enabled: Boolean) {
        check(TimerAlerts.lockScreenClock(this) == enabled)
        val key = requireNotNull(KitchenSelection(this).current())
        val session = KitchenStore(this, key).use { requireNotNull(it.cookSession()) }
        check(!session.showing && session.timers.size == 2)
        val deadline = session.timers.first().ends
        val full = manager.activeNotifications.single().notification
        check(full.channelId == TimerAlerts.RUNNING && full.visibility == Notification.VISIBILITY_PRIVATE)
        check(full.`when` == deadline && full.extras.getString(Notification.EXTRA_TEXT) == "Lemon rice")
        if (!enabled) {
            check(full.publicVersion == null)
            return
        }
        val preview = requireNotNull(full.publicVersion)
        check(preview.`when` == deadline && preview.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
        check(preview.extras.getString(Notification.EXTRA_TITLE) == "Cooking timer")
        check(preview.extras.getString(Notification.EXTRA_TEXT) == timerFinishTime(this, deadline))
        check(preview.contentIntent == null && preview.actions.isNullOrEmpty())
    }

    // Inspect just this disposable package's notices, without refreshing them.
    private fun timerTiming() {
        val active = manager.activeNotifications.filter { it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 }
        check(active.size == 2 && active.all { it.notification.channelId == TimerAlerts.DONE })
        val key = requireNotNull(KitchenSelection(this).current())
        val session = KitchenStore(this, key).use { requireNotNull(it.cookSession()) }
        check(!session.showing && session.timers.size == 2)
        val times = session.timers.joinToString(" ") { timer ->
            val target = TimerTarget.forTimer(key.database, session.recipeId, timer)
            val posted = active.single { it.tag == target.address.toString() }
            check(posted.notification.`when` == timer.ends && posted.postTime >= timer.ends)
            "${timer.label}=${posted.postTime - timer.ends}ms"
        }
        report.writeText(times)
    }

    private val timerKitchen = HouseholdKey("timer-guest", "timer-owner", TEST_ZONE, true, "development")

    // Exercise the real scheduler across process death, a permission grant
    // and two switches. The offline package owns both silent channels.
    private fun restoreTimers(step: String) {
        val selection = KitchenSelection(this)
        check(alertAccess().notifications)
        check(selection.current() == if (step == "timersBack") null else timerKitchen)
        check(getDatabasePath(timerKitchen.database).isFile)
        val session = KitchenStore(this, timerKitchen).use { requireNotNull(it.cookSession()) }
        val now = System.currentTimeMillis()
        val rice = session.timers.single { it.label == "Rice" }
        val beans = session.timers.single { it.label == "Beans" }
        check(!session.showing && rice.ends <= now && beans.ends > now)
        if (step == "timersBack") {
            check(manager.activeNotifications.isEmpty())
            selection.select(timerKitchen)
        }
        if (step != "timersAway") TimerAlerts.refresh(this)
        val active = manager.activeNotifications.single().notification
        check(active.channelId == TimerAlerts.RUNNING && active.`when` == beans.ends)
        check(active.extras.getString(Notification.EXTRA_TITLE)?.startsWith("Beans") == true)
        if (step == "timersAway") selection.select(null)
        report.writeText("$step ${beans.ends / 1000} exact=${TimerAlerts.exact(this)}")
    }

    private fun timerAction(step: String) {
        val stopping = step == "stopTimer"
        // Android can add a synthetic group summary for simultaneous alerts.
        val alerts = manager.activeNotifications.map { it.notification }
            .filter { it.flags and Notification.FLAG_GROUP_SUMMARY == 0 }
        val expected = if (stopping) setOf("Rice done", "Beans done") else setOf("Beans done")
        check(alerts.size == expected.size)
        check(alerts.map { it.extras.getString(Notification.EXTRA_TITLE) }.toSet() == expected)
        for (alert in alerts) {
            check(alert.channelId == TimerAlerts.DONE && alert.visibility == Notification.VISIBILITY_PRIVATE)
            check(alert.extras.getString(Notification.EXTRA_TEXT) == "Lemon rice")
            check(alert.publicVersion == null)
            check(alert.extras.getString(Notification.EXTRA_SUB_TEXT) == timerFinishTime(this, alert.`when`))
            check(alert.flags and Notification.FLAG_INSISTENT == 0)
            check(alert.actions.map { it.title.toString() } == listOf("Stop", "Open"))
        }
        KitchenStore(this, requireNotNull(KitchenSelection(this).current())).use { db ->
            val session = requireNotNull(db.cookSession())
            check(!session.showing && session.timers.size == 2 && session.timers.all { it.remaining(System.currentTimeMillis()) == 0 })
        }
        if (step == "finishedAway") {
            val selection = KitchenSelection(this)
            check(selection.current() == timerKitchen)
            selection.select(null)
            report.writeText("finishedAway")
            return
        }
        val target = if (stopping) "Rice done" else "Beans done"
        val alert = alerts.single { it.extras.getString(Notification.EXTRA_TITLE) == target }
        val action = if (stopping) alert.actions.first() else alert.actions.last()
        action.actionIntent.send()
        report.writeText("sent $step")
    }

    private fun arm() {
        check(alertAccess().notifications)
        check(!pantry.contains("scheduled") && KitchenSelection(this).current() == null)
        silentChannel(ExpiryAlerts.CHANNEL)
        val kitchen = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val now = ZonedDateTime.now()
        val due = now.plusSeconds(85).truncatedTo(ChronoUnit.MINUTES)
        val day = due.toLocalDate()
        val original = Food(name = "Milk", quantity = 500.toBigDecimal(), unit = "g", expires = day)
        FirstLaunch(this).complete()
        intelligenceSettings().edit().putBoolean("enabled", false).apply()
        KitchenStore(this, kitchen).use { db ->
            db.save(original)
            db.save(Food(name = "Rice", quantity = 500.toBigDecimal(), unit = "g", expires = day.plusDays(12)))
            db.saveRecipe(Recipe(title = "Vanilla yogurt", ingredients = listOf(Ingredient("Yogurt", 100.0, "g"))))
            db.saveRecipe(Recipe(title = "Plain rice", ingredients = listOf(Ingredient("Rice", 100.0, "g"))))
        }
        KitchenSelection(this).select(kitchen)
        val minute = due.hour * 60 + due.minute
        check(pantry.edit().putBoolean("remind", true).putInt("minute", minute).commit())
        ExpiryAlerts.refresh(this, false, now)
        check(pantry.getString("scheduled", null) == "${kitchen.database}/$day/$minute")
        // Change the committed lot without touching the alarm. Only a fresh
        // read by the receiver can produce the expected notification.
        KitchenStore(this, kitchen).use { it.save(original.copy(name = "Yogurt")) }
        check(manager.activeNotifications.isEmpty())
        report.writeText("armed ${due.toEpochSecond()}")
    }

    private fun open(step: String) {
        val alert = manager.activeNotifications.single().notification
        check(alert.channelId == ExpiryAlerts.CHANNEL && alert.visibility == Notification.VISIBILITY_PRIVATE)
        check(alert.category == Notification.CATEGORY_REMINDER && alert.timeoutAfter > 0)
        check(alert.extras.getString(Notification.EXTRA_TEXT) == "Yogurt expires today.")
        check(alert.actions.single().title.toString() == "Show in Pantry")
        val channel = requireNotNull(manager.getNotificationChannel(alert.channelId))
        check(channel.sound == null && !channel.shouldVibrate())
        val source = requireNotNull(KitchenSelection(this).current())
        val day = java.time.LocalDate.now()
        check(pantry.getString("sent", null) == day.toString())
        check(pantry.getString("scheduled", null) == "${source.database}/${day.plusDays(1)}/${pantry.getInt("minute", -1)}")
        val pending = if (step == "cook") alert.contentIntent else alert.actions.single().actionIntent
        requireNotNull(pending).send()
        report.writeText("opened $step")
    }

    private fun switch() {
        val source = requireNotNull(KitchenSelection(this).current())
        check(manager.activeNotifications.size == 1)
        KitchenSelection(this).select(null)
        ExpiryAlerts.sync(this)
        check(manager.activeNotifications.isEmpty() && pantry.getString("scheduled", null) == "")
        KitchenStore(this, source).use { db ->
            check(db.items().single { it.name == "Yogurt" }.amount == "500 g")
            check(db.recipes().size == 2)
        }
        report.writeText("cleared")
    }
}
