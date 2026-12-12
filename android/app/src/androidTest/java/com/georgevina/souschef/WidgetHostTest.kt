package com.georgevina.souschef

import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.os.Process
import android.view.View
import android.widget.TextView
import android.widget.ImageView
import androidx.core.graphics.createBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.time.LocalDateTime
import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

// Exercise Android's actual host and resources without binding a widget to
// the user's launcher or touching the selected kitchen.
@RunWith(AndroidJUnit4::class)
class WidgetHostTest {
    @Test fun renderIsolatedKitchen() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        check(!app.getDatabasePath(key.database).exists())
        try {
            val now = LocalDateTime.now()
            val today = now.toLocalDate()
            KitchenStore(app, key).use { store ->
                store.save(Food(name = "Spinach", place = Place.Fridge, expires = today))
                store.save(Food(name = "Yogurt", place = Place.Fridge, expires = today.plusDays(1)))
                store.save(Food(name = "Bread", expires = today.plusDays(3)))
                store.save(Food(name = "Peas", place = Place.Freezer, expires = today.plusDays(4)))
                listOf("Milk", "Eggs", "Lemons", "Basil").forEachIndexed { index, name ->
                    store.save(Food(name = name, shopping = true, createdAt = index.toLong()))
                }
                val recipe = Recipe(title = "Lemon chicken traybake", servings = 2,
                    ingredients = listOf(Ingredient("Chicken", 1.0, "each")))
                store.saveRecipe(recipe)
                store.saveMeal(PlannedMeal(recipe.id, today, servings = 4))
            }
            val data = requireNotNull(WidgetSnapshot.read(app, key, now, 5))
            val manager = AppWidgetManager.getInstance(app)
            val providers = manager.getInstalledProvidersForPackage(app.packageName, Process.myUserHandle())
            assertEquals(3, providers.size)
            val density = app.resources.displayMetrics.density
            fun px(dp: Int) = (dp * density).roundToInt()
            val sheet = createBitmap(px(560), px(510))
            val canvas = Canvas(sheet)
            canvas.drawColor(0xff859590.toInt())
            instrumentation.runOnMainSync {
                for ((row, kind) in WidgetKind.entries.withIndex()) {
                    val info = providers.single { it.provider == ComponentName(app, kind.provider) }
                    val host = AppWidgetHostView(app)
                    host.setAppWidget(-1, info)
                    host.setPadding(0, 0, 0, 0)
                    fun layout(w: Int, h: Int) {
                        host.measure(View.MeasureSpec.makeMeasureSpec(px(w), View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(px(h), View.MeasureSpec.EXACTLY))
                        host.layout(0, 0, px(w), px(h))
                    }
                    layout(334, 150)
                    host.updateAppWidget(WidgetViews.responsive(app, kind, data, Bundle.EMPTY))
                    layout(334, 150)
                    assertNotNull(host.findViewById<View>(R.id.widget_root))
                    for ((x, width) in listOf(10 to 152, 178 to 368)) {
                        layout(width, 150)
                        layout(width, 150)
                        val (field, value) = when (kind) {
                            WidgetKind.Shopping -> R.id.widget_count to "4"
                            WidgetKind.Expiry -> R.id.food_date to "Today"
                            WidgetKind.Tonight -> R.id.widget_status to "Missing 1"
                        }
                        assertEquals(value, host.findViewById<TextView>(field).text.toString())
                        if (kind == WidgetKind.Tonight && width > 300)
                            assertTrue(host.findViewById<View>(R.id.widget_recipe).hasOnClickListeners())
                        if (width > 300 && kind != WidgetKind.Shopping) {
                            val (id, color) = if (kind == WidgetKind.Expiry)
                                R.id.food_place to R.color.widget_muted else R.id.widget_slot to R.color.widget_brand
                            val icon = host.findViewById<ImageView>(id)
                            assertEquals(app.getColor(color), icon.imageTintList?.defaultColor)
                        }
                        canvas.save()
                        canvas.translate(px(x).toFloat(), px(10 + 170 * row).toFloat())
                        host.draw(canvas)
                        canvas.restore()
                    }
                    host.updateAppWidget(WidgetViews.responsive(app, kind, null, Bundle.EMPTY))
                    layout(334, 150)
                    assertEquals("Open Sous Chef", host.findViewById<TextView>(R.id.widget_summary).text.toString())
                }
            }
            if (InstrumentationRegistry.getArguments().getString("preview") == "true") {
                File(app.cacheDir, "widget-test.png").outputStream().use {
                    check(sheet.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            }
        } finally {
            app.deleteDatabase(key.database)
        }
    }
}
