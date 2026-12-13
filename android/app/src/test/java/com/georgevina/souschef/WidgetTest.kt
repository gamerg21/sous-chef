package com.georgevina.souschef

import android.app.AlarmManager
import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.content.pm.ShortcutManager
import android.content.res.Configuration
import android.net.Uri
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.*

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class WidgetTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val today = LocalDate.of(2030, 3, 9)
    private val now = today.atTime(8, 30)
    private val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")

    @Test fun shoppingAndExpiringMatchWidgetKitFixturesAndRespectSelection() {
        assertNull(WidgetSnapshot.read(app, key, now, 3))
        assertFalse(app.getDatabasePath(key.database).exists())
        KitchenStore(app, key).use { store ->
            fun stock(name: String, days: Long, amount: Int = 1) =
                store.save(Food(name = name, expires = today.plusDays(days), place = Place.Fridge,
                    quantity = amount.toBigDecimal()))
            stock("Yogurt", 2)
            stock("Spinach", 0)
            stock("Old milk", -1)
            stock("Frozen peas", 60)
            stock("Used-up cream", 1, 0)
            store.save(Food(name = "Rice"))
            store.save(Food(name = "Eggs", shopping = true, createdAt = 1))
            store.save(Food(name = "Bread", shopping = true, createdAt = 2, checked = true))
            store.save(Food(name = "Lemons", shopping = true, createdAt = 3))
        }
        val snapshot = requireNotNull(WidgetSnapshot.read(app, key, now, 3))
        assertEquals(key.database, snapshot.kitchen)
        assertEquals(listOf("Old milk", "Spinach", "Yogurt"), snapshot.expiring.map { it.name })
        assertEquals(listOf("Expired", "Today", "2 days"), snapshot.expiring.map { it.due })
        assertEquals(Place.Fridge, snapshot.expiring.first().place)
        assertEquals(listOf("Eggs", "Lemons"), snapshot.shopping)
        assertEquals(2, snapshot.count)
        assertEquals(2, WidgetSnapshot.read(app, key, now, 1)?.expiring?.size)
        assertEquals("Tomorrow", WidgetSnapshot.read(app, key, now.plusDays(1), 1)?.expiring?.last()?.due)
        KitchenStore(app, key).use { store ->
            repeat(10) { store.save(Food(name = "Beans $it", shopping = true)) }
        }
        val large = requireNotNull(WidgetSnapshot.read(app, key, now, 3))
        assertEquals(12, large.count)
        assertEquals(6, large.shopping.size)
        assertNull(WidgetSnapshot.read(app, null, now, 3))
    }

    @Test fun tonightScalesIngredientsSkipsCookedAndTurnsOverAtLocalMidnight() {
        val recipe = Recipe(title = "Toast", servings = 2, ingredients = listOf(Ingredient("Bread", 2.0, "each")))
        val dinner = PlannedMeal(recipe.id, today, servings = 4)
        KitchenStore(app, key).use { store ->
            store.saveRecipe(recipe)
            store.save(Food(name = "Bread", quantity = 2.toBigDecimal()))
            store.saveMeal(dinner)
            store.saveMeal(PlannedMeal(recipe.id, today, MealSlot.Lunch, servings = 2))
            store.saveMeal(PlannedMeal(recipe.id, today.plusDays(1), MealSlot.Breakfast))
            fun read(time: LocalDateTime) = WidgetSnapshot.read(app, key, time, 3)?.meal
            assertNull(requireNotNull(WidgetSnapshot.read(app, key, now, 3, includeMeal = false)).meal)
            assertEquals(1, read(now)?.missing)
            assertEquals(4, read(now)?.servings)
            assertEquals(MealSlot.Dinner, read(now)?.slot)
            store.saveMeal(dinner.copy(cookedAt = 1))
            assertEquals(0, read(now)?.missing)
            assertEquals(MealSlot.Lunch, read(now)?.slot)
            assertEquals(MealSlot.Breakfast, read(today.plusDays(1).atStartOfDay())?.slot)
            assertNull(read(now.plusDays(2)))
        }
        val zone = ZoneId.of("America/New_York")
        val night = today.atTime(23, 52).atZone(zone)
        val midnight = KitchenWidgets.nextRefresh(night)
        assertEquals(today.plusDays(1).atStartOfDay(zone), midnight)
        assertEquals(11, KitchenWidgets.nextRefresh(midnight).hour)
        assertEquals(16, KitchenWidgets.nextRefresh(KitchenWidgets.nextRefresh(midnight)).hour)
    }

    @Test fun refreshBoundsTheNonWakingWindowAndCancelsTheLastWidgetAlarm() {
        val alarms = shadowOf(app.getSystemService(AlarmManager::class.java)!!)
        val next = ZonedDateTime.now().plusHours(6)
        KitchenWidgets.schedule(app, next)
        val pending = alarms.scheduledAlarms.single()
        assertEquals(AlarmManager.RTC, pending.type)
        assertEquals(next.toInstant().toEpochMilli(), pending.triggerAtMs)
        assertEquals(600_000L, pending.windowLengthMs)
        val near = ZonedDateTime.now().plusMinutes(2)
        KitchenWidgets.schedule(app, near)
        assertEquals(near.toInstant().toEpochMilli(), alarms.scheduledAlarms.single().triggerAtMs)
        KitchenWidgets.schedule(app, null)
        assertTrue(alarms.scheduledAlarms.isEmpty())
    }

    @Test fun linksSelectKnownDestinationsAndCannotPassMutations() {
        fun route(url: String) = KitchenRequest.from(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        for (link in KitchenLink.entries - KitchenLink.Recipe)
            assertEquals(link, KitchenRequest.from(link.intent(app))?.destination)
        val id = newId()
        assertEquals(KitchenRequest(KitchenLink.Recipe, id), route("SOUSCHEF://recipe/${id.lowercase()}"))
        listOf("http://plan", "souschef://shopping?add=12", "souschef://plan/buy", "souschef://recipe/1",
            "souschef://recipe/$id/delete", "souschef://shopping@pantry", "souschef://cook#x").forEach {
            assertNull(route(it))
        }
        KitchenShortcuts.register(app)
        KitchenShortcuts.register(app)
        val manager = app.getSystemService(ShortcutManager::class.java)!!
        assertEquals(listOf("shopping/add", "pantry/use-soon", "cook/use-it-up", "recipes/import"),
            manager.dynamicShortcuts.sortedBy { it.rank }.map { it.id })
    }

    @Test fun remoteViewsOpenTheIntendedTabAndKeepRecipeScoped() {
        val id = newId()
        val data = WidgetSnapshot(key.database, 3, listOf(WidgetFood("Peas", Place.Freezer, 1)),
            2, listOf("Eggs", "Milk"), WidgetMeal(id, "Oats", MealSlot.Dinner, 4, 1, null))
        for (kind in WidgetKind.entries) {
            val view = WidgetViews.render(app, kind, data, 320, 150).apply(app, FrameLayout(app))
            view.findViewById<View>(R.id.widget_root).performClick()
            val route = KitchenRequest.from(shadowOf(app).nextStartedActivity)
            assertEquals(KitchenRequest(kind.link, kitchen = key.database), route)
            when (kind) {
                WidgetKind.Shopping -> assertEquals("Eggs, Milk", view.findViewById<TextView>(R.id.widget_summary).text)
                WidgetKind.Expiry -> assertEquals("Tomorrow", view.findViewById<TextView>(R.id.food_date).text)
                WidgetKind.Tonight -> {
                    assertEquals("Missing 1", view.findViewById<TextView>(R.id.widget_status).text)
                    view.findViewById<View>(R.id.widget_recipe).performClick()
                    assertEquals(KitchenRequest(KitchenLink.Recipe, id, key.database),
                        KitchenRequest.from(shadowOf(app).nextStartedActivity))
                }
            }
        }
    }

    @Test fun rectangularWidgetsKeepStatusNamesAndTwoDatesAndResetOnKitchenChange() {
        val data = WidgetSnapshot(key.database, 3, listOf(WidgetFood("Milk", Place.Fridge, 0),
            WidgetFood("Peas", Place.Freezer, 1), WidgetFood("Bread", Place.Pantry, 2)),
            2, listOf("Limes", "Oats"), WidgetMeal(newId(), "Porridge", MealSlot.Breakfast, 2, 0, null))
        for (kind in WidgetKind.entries) {
            val view = WidgetViews.render(app, kind, data, 230, 74).apply(app, FrameLayout(app))
            val heading = view.findViewById<TextView>(R.id.widget_heading)
            val summary = view.findViewById<TextView>(R.id.widget_summary)
            when (kind) {
                WidgetKind.Shopping -> {
                    assertEquals("Shopping · 2", heading.text)
                    assertEquals("Limes, Oats", summary.text)
                }
                WidgetKind.Expiry -> assertEquals(2, view.findViewById<android.view.ViewGroup>(R.id.widget_rows).childCount)
                WidgetKind.Tonight -> {
                    assertEquals("Breakfast · Ready", heading.text)
                    assertEquals("Porridge", summary.text)
                }
            }
            WidgetViews.render(app, kind, null, 230, 74).reapply(app, view)
            assertFalse(heading.text.contains("·"))
            assertEquals("Open Sous Chef", summary.text)
        }
    }

    @Test fun launcherCanReinflateCachedWidgetColorsForNightModeWithoutNewData() {
        fun mode(value: Int) = app.createConfigurationContext(Configuration().apply { uiMode = value })
        val day = mode(Configuration.UI_MODE_NIGHT_NO)
        val night = mode(Configuration.UI_MODE_NIGHT_YES)
        assertNotEquals(day.getColor(R.color.widget_soon), night.getColor(R.color.widget_soon))
        val data = WidgetSnapshot(key.database, 3, listOf(WidgetFood("Milk", Place.Fridge, 0)),
            0, emptyList(), WidgetMeal(newId(), "Oats", MealSlot.Breakfast, 2, 1, null))
        val meal = WidgetViews.render(day, WidgetKind.Tonight, data, 350, 180)
        val expiry = WidgetViews.render(day, WidgetKind.Expiry, data, 150, 180)
        for (host in listOf(day, night)) {
            val parent = FrameLayout(host)
            val status = meal.apply(host, parent).findViewById<TextView>(R.id.widget_status)
            val due = expiry.apply(host, parent).findViewById<TextView>(R.id.food_date)
            assertEquals(host.getColor(R.color.widget_soon), status.currentTextColor)
            assertEquals(host.getColor(R.color.widget_expired), due.currentTextColor)
        }
    }

    @Test fun tallMealWidgetAdaptsToSizeAndClearsPreviousReadinessWhenReused() {
        val meal = WidgetMeal(newId(), "Lemon chicken with olives and garlic", MealSlot.Dinner, 4, 1, null)
        val data = WidgetSnapshot(key.database, 3, emptyList(), 0, emptyList(), meal)
        fun render(width: Int, height: Int, selected: WidgetMeal?) =
            WidgetViews.render(app, WidgetKind.Tonight, data.copy(meal = selected), width, height)
        val view = render(150, 180, meal).apply(app, FrameLayout(app))
        fun visible(id: Int) = view.findViewById<View>(id).visibility == View.VISIBLE
        val title = view.findViewById<TextView>(R.id.widget_title)
        assertEquals(3, title.maxLines)
        assertTrue(visible(R.id.widget_missing))
        assertFalse(visible(R.id.widget_ready))
        assertFalse(visible(R.id.widget_recipe))
        render(350, 180, meal.copy(missing = 0)).reapply(app, view)
        assertEquals(2, title.maxLines)
        assertFalse(visible(R.id.widget_missing))
        assertTrue(visible(R.id.widget_ready))
        assertTrue(visible(R.id.widget_recipe))
        assertEquals("Serves 4", view.findViewById<TextView>(R.id.widget_summary).text)
        render(300, 140, meal).reapply(app, view)
        assertEquals(1, title.maxLines)
        assertFalse(visible(R.id.widget_missing))
        assertFalse(visible(R.id.widget_ready))
        assertEquals("Missing 1", view.findViewById<TextView>(R.id.widget_status).text)
        render(150, 180, null).reapply(app, view)
        assertFalse(visible(R.id.widget_gap))
        assertFalse(visible(R.id.widget_actions))
        assertFalse(visible(R.id.widget_recipe))
        assertEquals("Nothing planned", title.text)
        render(140, 110, meal).reapply(app, view)
        assertEquals(0, title.paddingBottom)
        assertEquals(1, title.maxLines)
    }

    @Test fun changingKitchensReplacesTheActualMealImageWithTheFallback() {
        val pixels = androidx.core.graphics.createBitmap(48, 48)
        pixels.eraseColor(android.graphics.Color.MAGENTA)
        val bytes = java.io.ByteArrayOutputStream().use { out ->
            assertTrue(pixels.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out))
            out.toByteArray()
        }
        val dinner = WidgetMeal(newId(), "Soup", MealSlot.Dinner, 2, 0, bytes)
        val data = WidgetSnapshot(key.database, 3, emptyList(), 0, emptyList(), dinner)
        val local = data.copy(kitchen = "local", meal = dinner.copy(id = newId(), name = "Oats", photo = null))
        for ((width, id) in listOf(150 to R.id.widget_thumb, 350 to R.id.widget_photo)) {
            fun render(snapshot: WidgetSnapshot) = WidgetViews.render(app, WidgetKind.Tonight, snapshot, width, 180)
            val view = render(data).apply(app, FrameLayout(app))
            val image = view.findViewById<android.widget.ImageView>(id)
            val bitmap = (image.drawable as android.graphics.drawable.BitmapDrawable).bitmap
            assertEquals(android.graphics.Color.MAGENTA, bitmap.getPixel(bitmap.width / 2, bitmap.height / 2))
            render(local).reapply(app, view)
            assertTrue(image.drawable is android.graphics.drawable.VectorDrawable)
            assertEquals("Oats", view.findViewById<TextView>(R.id.widget_title).text)
        }
    }

    @Test fun reusedRemoteViewsForgetPriorNamesPhotosAndActions() {
        val data = WidgetSnapshot(key.database, 3, listOf(WidgetFood("Peas", Place.Freezer, 1)),
            2, listOf("Eggs", "Milk"), WidgetMeal(newId(), "Oats", MealSlot.Dinner, 4, 1, null))
        for (kind in WidgetKind.entries) {
            val view = WidgetViews.render(app, kind, data, 320, 150).apply(app, FrameLayout(app))
            WidgetViews.render(app, kind, null, 320, 150).reapply(app, view)
            assertEquals("Open Sous Chef", view.findViewById<TextView>(R.id.widget_summary).text)
            assertNull(view.contentDescription)
            when (kind) {
                WidgetKind.Shopping -> assertEquals("", view.findViewById<TextView>(R.id.widget_count).text)
                WidgetKind.Expiry -> assertEquals(0, view.findViewById<android.view.ViewGroup>(R.id.widget_rows).childCount)
                WidgetKind.Tonight -> {
                    assertEquals("", view.findViewById<TextView>(R.id.widget_title).text)
                    assertNull(view.findViewById<android.widget.ImageView>(R.id.widget_photo).drawable)
                    assertFalse(view.findViewById<View>(R.id.widget_recipe).hasOnClickListeners())
                }
            }
        }
    }

    @Test fun publishedWidgetsClearWhenSelectionChangesOrCacheDisappears() {
        KitchenStore(app, key).use { it.save(Food(name = "Household pears", shopping = true)) }
        KitchenStore(app).use { it.save(Food(name = "Local apples", shopping = true)) }
        val selection = KitchenSelection(app)
        val host = shadowOf(AppWidgetManager.getInstance(app))
        val id = host.createWidget(ShoppingWidget::class.java, R.layout.widget_shopping)
        fun name(): String {
            KitchenWidgets.refresh(app)
            val view = host.getViewFor(id)
            return view.contentDescription?.toString() ?: view.findViewById<TextView>(R.id.widget_summary).text.toString()
        }
        assertEquals("Shopping, 1 to buy. Local apples", name())
        selection.select(key)
        assertEquals("Shopping, 1 to buy. Household pears", name())
        app.deleteDatabase(key.database)
        assertEquals("Open Sous Chef", name())
        assertFalse(app.getDatabasePath(key.database).exists())
        selection.select(null)
        assertEquals("Shopping, 1 to buy. Local apples", name())
    }
}
