package com.georgevina.souschef

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.os.Bundle
import java.time.LocalDateTime
import java.time.ZonedDateTime
import kotlin.concurrent.thread

internal data class WidgetMeal(val id: String, val name: String, val slot: MealSlot, val servings: Int?,
                               val missing: Int, val photo: ByteArray?)
internal data class WidgetFood(val name: String, val place: Place, val days: Long) {
    val due get() = when {
        days < 0 -> "Expired"
        days == 0L -> "Today"
        days == 1L -> "Tomorrow"
        else -> "$days days"
    }
}

internal data class WidgetSnapshot(val kitchen: String, val window: Int, val expiring: List<WidgetFood>,
                                   val count: Int, val shopping: List<String>, val meal: WidgetMeal?) {
    companion object {
        // No second persistent copy of the household. The widget runs in the
        // app process and reads committed rows only. Never create, migrate or
        // repair a database from a launcher broadcast.
        fun read(context: Context, key: KitchenSource?, now: LocalDateTime, days: Int,
                 includeMeal: Boolean = true): WidgetSnapshot? {
            val file = context.getDatabasePath(key?.database ?: "kitchen.db")
            if (!file.isFile) return null
            return SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY) { }.use { db ->
                val today = now.toLocalDate()
                val stock = db.foodRows()
                val open = stock.filter { it.shopping && !it.checked }.sortedBy { it.createdAt }
                val expiring = stock.expiring(today, days).take(8).map {
                    WidgetFood(it.name, it.place, requireNotNull(it.expires).toEpochDay() - today.toEpochDay())
                }
                val meal = if (!includeMeal) null else MealPlanner.tonight(db.mealRows(today), now)?.let { planned ->
                    val recipe = db.rawQuery("SELECT data FROM recipes WHERE id=?", arrayOf(planned.recipeId))
                        .use { if (it.moveToFirst()) RecipeCodec.decode(it.getString(0)) else null } ?: return@let null
                    val plan = CookingPlanner(IngredientMatch(context.assets))
                        .plan(recipe.ingredients, stock, planned.scale(recipe))
                    WidgetMeal(recipe.id, recipe.title, planned.slot, planned.servings, plan.missing.size,
                        recipe.photo?.let { Photos(db).read(it) })
                }
                WidgetSnapshot(key?.database ?: "local", days, expiring, open.size, open.take(6).map { it.name }, meal)
            }
        }
    }
}

class ShoppingWidget : KitchenWidgetProvider()
class ExpiryWidget : KitchenWidgetProvider()
class TonightWidget : KitchenWidgetProvider()

abstract class KitchenWidgetProvider : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            AppWidgetManager.ACTION_APPWIDGET_UPDATE, AppWidgetManager.ACTION_APPWIDGET_OPTIONS_CHANGED,
            AppWidgetManager.ACTION_APPWIDGET_RESTORED, AppWidgetManager.ACTION_APPWIDGET_DISABLED,
            AppWidgetManager.ACTION_APPWIDGET_DELETED, AppWidgetManager.ACTION_APPWIDGET_ENABLED -> Unit
            else -> return
        }
        val result = goAsync()
        thread(name = "Sous Chef widgets") {
            try { KitchenWidgets.refresh(context.applicationContext) }
            finally { result?.finish() }
        }
    }
}

internal enum class WidgetKind(val provider: Class<out KitchenWidgetProvider>, val layout: Int, val link: KitchenLink) {
    Shopping(ShoppingWidget::class.java, R.layout.widget_shopping, KitchenLink.Shopping),
    Expiry(ExpiryWidget::class.java, R.layout.widget_expiry, KitchenLink.UseSoon),
    Tonight(TonightWidget::class.java, R.layout.widget_tonight, KitchenLink.Plan)
}

internal object KitchenWidgets {
    const val TICK = "com.georgevina.souschef.WIDGET_TICK"
    private const val REQUEST = 430
    private const val REFRESH_WINDOW_MS = 10 * 60_000L

    fun nextRefresh(now: ZonedDateTime): ZonedDateTime {
        val start = now.toLocalDate()
        return listOf(start.atTime(11, 0).atZone(now.zone), start.atTime(16, 0).atZone(now.zone),
            start.plusDays(1).atStartOfDay(now.zone)).first { it > now }
    }

    // Serialize publication with cache selection, including revocation. Ignore
    // widget IDs from intents: only update instances actually owned by this app.
    @Synchronized
    fun refresh(context: Context) {
        runCatching {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val instances = WidgetKind.entries.flatMap { kind ->
                manager.getAppWidgetIds(ComponentName(context, kind.provider)).map { kind to it }
            }
            val now = ZonedDateTime.now()
            runCatching { schedule(context, if (instances.isEmpty()) null else nextRefresh(now)) }
            if (instances.isEmpty()) return
            val snapshot = runCatching {
                WidgetSnapshot.read(context, KitchenSelection(context).current(), now.toLocalDateTime(),
                    PantrySettings(context).days, includeMeal = instances.any { it.first == WidgetKind.Tonight })
            }.getOrNull()
            for ((kind, id) in instances) {
                runCatching {
                    val options = manager.getAppWidgetOptions(id) ?: Bundle.EMPTY
                    manager.updateAppWidget(id, WidgetViews.responsive(context, kind, snapshot, options))
                }.onFailure {
                    // Drop any old kitchen content if rendering a thumbnail or
                    // sending the view exceeds this host's resource budget.
                    runCatching { manager.updateAppWidget(id, WidgetViews.render(context, kind, null, 140, 130)) }
                }
            }
        }
    }

    internal fun schedule(context: Context, next: ZonedDateTime?) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        val intent = Intent(context, TimerReceiver::class.java).setAction(TICK)
        val tick = PendingIntent.getBroadcast(context, REQUEST, intent, PendingIntent.FLAG_IMMUTABLE or
            (if (next == null) PendingIntent.FLAG_NO_CREATE else 0)) ?: return
        if (next == null) {
            manager.cancel(tick)
            return
        }
        val target = next.toInstant().toEpochMilli()
        // A distant inexact alarm can leave yesterday’s dates or meal on
        // screen for an hour. Ask for a ten-minute window without waking
        // the device. Android can batch nearer alarms more tightly itself.
        if (target - System.currentTimeMillis() > REFRESH_WINDOW_MS) {
            manager.setWindow(AlarmManager.RTC, target, REFRESH_WINDOW_MS, tick)
        } else {
            manager.set(AlarmManager.RTC, target, tick)
        }
    }
}
