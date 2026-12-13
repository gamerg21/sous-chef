package com.georgevina.souschef

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import androidx.core.graphics.createBitmap
import android.graphics.Paint
import android.graphics.Shader
import android.media.ThumbnailUtils
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews

internal object WidgetViews {
    fun responsive(context: Context, kind: WidgetKind, data: WidgetSnapshot?, options: Bundle): RemoteViews {
        // Android receives all size variants in one update. Share the two
        // thumbnail sizes within this publication only, never across kitchens.
        val thumbnails = mutableMapOf<Int, Bitmap?>()
        fun variant(w: Int, h: Int) = render(context, kind, data, w, h) { side ->
            if (side !in thumbnails) thumbnails[side] = thumbnail(data?.meal?.photo, side)
            thumbnails[side]
        }
        if (Build.VERSION.SDK_INT >= 31) {
            val sizes = listOf(100 to 40, 110 to 74, 110 to 110, 140 to 136, 140 to 176,
                220 to 74, 220 to 110, 265 to 115, 300 to 140, 300 to 176, 320 to 140, 320 to 176)
            return RemoteViews(sizes.associate { (w, h) ->
                SizeF(w.toFloat(), h.toFloat()) to variant(w, h)
            })
        }
        val narrow = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 140)
        val wide = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, narrow)
        val short = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 130)
        val tall = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, short)
        return RemoteViews(variant(wide, short), variant(narrow, tall))
    }

    private fun RemoteViews.show(id: Int, visible: Boolean = true) =
        setViewVisibility(id, if (visible) View.VISIBLE else View.GONE)

    // Resolve the palette in the launcher, including after it reinflates
    // cached views for a theme change while the app process is gone.
    private fun RemoteViews.color(context: Context, id: Int, resource: Int) {
        if (Build.VERSION.SDK_INT >= 31) setColor(id, "setTextColor", resource)
        else setTextColor(id, context.getColor(resource))
    }

    private fun RemoteViews.text(id: Int, value: String) {
        show(id)
        setTextViewText(id, value.take(160))
    }

    private fun click(context: Context, scope: String?, link: KitchenLink, recipe: String? = null): PendingIntent {
        val intent = link.intent(context, recipe).putExtra(KitchenRequest.SCOPE, scope)
        return PendingIntent.getActivity(context, scope.hashCode(), intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun render(context: Context, kind: WidgetKind, data: WidgetSnapshot?, width: Int, height: Int): RemoteViews =
        render(context, kind, data, width, height) { side -> thumbnail(data?.meal?.photo, side) }

    private fun render(context: Context, kind: WidgetKind, data: WidgetSnapshot?, width: Int, height: Int,
                       image: (Int) -> Bitmap?): RemoteViews {
        val scale = context.resources.configuration.fontScale.coerceAtLeast(1f)
        val space = ((height - 24) / scale).toInt()
        val inline = space < 48
        val small = space < 86
        val rectangular = small && !inline && width / scale >= 210
        val wide = width / scale >= 265 && space >= 90
        return RemoteViews(context.packageName, kind.layout).apply {
            setOnClickPendingIntent(R.id.widget_root, click(context, data?.kitchen, kind.link))
            // Launchers may reapply these actions onto the previous kitchen’s
            // view instead of inflating XML. Explicitly reset all optional data.
            val density = context.resources.displayMetrics.density
            val pad = ((if (inline) 5 else 12) * density).toInt()
            val roomy = space >= 150
            val gap = if (roomy) (6 * density).toInt() else 0
            val vertical = when {
                inline -> 0
                rectangular -> (4 * density).toInt()
                else -> pad
            }
            setViewPadding(R.id.widget_root, pad, vertical, pad, vertical)
            setContentDescription(R.id.widget_root, null)
            show(R.id.widget_header, !inline)
            setViewPadding(R.id.widget_header, 0, 0, 0, gap)
            text(R.id.widget_summary, context.getString(R.string.widget_open))
            setInt(R.id.widget_summary, "setMaxLines", 3)
            when (kind) {
                WidgetKind.Shopping -> {
                    setTextViewText(R.id.widget_heading, "Shopping")
                    setViewPadding(R.id.widget_count, 0, 0, 0, gap)
                    setTextViewText(R.id.widget_count, "")
                    show(R.id.widget_count, false)
                }
                WidgetKind.Expiry -> removeAllViews(R.id.widget_rows)
                WidgetKind.Tonight -> {
                    for (id in listOf(R.id.widget_photo, R.id.widget_thumb)) {
                        setImageViewResource(id, 0)
                        show(id, false)
                    }
                    setImageViewResource(R.id.widget_slot, R.drawable.widget_night)
                    setTextViewText(R.id.widget_heading, "Tonight")
                    setTextViewText(R.id.widget_title, "")
                    setViewPadding(R.id.widget_title, 0, 0, 0, gap)
                    setInt(R.id.widget_title, "setMaxLines", 2)
                    color(context, R.id.widget_summary, R.color.widget_muted)
                    setTextViewText(R.id.widget_status, "")
                    color(context, R.id.widget_status, R.color.widget_brand)
                    show(R.id.widget_title, false)
                    show(R.id.widget_gap, false)
                    show(R.id.widget_ready, false)
                    show(R.id.widget_missing, false)
                    show(R.id.widget_actions, false)
                    show(R.id.widget_recipe, false)
                    setOnClickPendingIntent(R.id.widget_recipe, null)
                }
            }
            if (data == null) return@apply
            when (kind) {
                WidgetKind.Shopping -> {
                    val count = data.count
                    if (rectangular) setTextViewText(R.id.widget_heading, "Shopping · $count")
                    val names = data.shopping.take(if (wide) 6 else 3).joinToString()
                    setTextViewTextSize(R.id.widget_count, TypedValue.COMPLEX_UNIT_SP, if (space >= 120) 40f else 36f)
                    if (!small) text(R.id.widget_count, count.toString())
                    text(R.id.widget_summary, when {
                        count == 0 -> "Nothing to buy"
                        small && !rectangular -> "$count to buy"
                        else -> names
                    })
                    setInt(R.id.widget_summary, "setMaxLines", if (rectangular || space >= 100) 2 else 1)
                    setContentDescription(R.id.widget_root, "Shopping, $count to buy. $names")
                }
                WidgetKind.Expiry -> {
                    if (data.expiring.isEmpty()) {
                        text(R.id.widget_summary, when {
                            small -> "Nothing expiring"
                            data.window == 1 -> "Nothing expiring by tomorrow."
                            else -> "Nothing expiring in the next ${data.window} days."
                        })
                    } else {
                        show(R.id.widget_summary, false)
                        val limit = when {
                            inline -> 1
                            rectangular -> 2
                            else -> ((space - 22) / 22).coerceIn(1, if (wide) 4 else 3)
                        }
                        data.expiring.take(limit).forEach { food ->
                            addView(R.id.widget_rows, foodRow(context, food, wide))
                        }
                    }
                }
                WidgetKind.Tonight -> {
                    val meal = data.meal
                    if (meal == null) {
                        text(R.id.widget_heading, "Tonight")
                        if (!small) text(R.id.widget_title, "Nothing planned")
                        text(R.id.widget_summary, "Plan a meal")
                        color(context, R.id.widget_summary, R.color.widget_brand)
                        return@apply
                    }
                    setImageViewResource(R.id.widget_slot, when (meal.slot) {
                        MealSlot.Breakfast -> R.drawable.widget_sunrise
                        MealSlot.Lunch -> R.drawable.widget_sun
                        MealSlot.Dinner -> R.drawable.widget_night
                        MealSlot.Snack -> R.drawable.cutlery
                    })
                    val status = if (meal.missing == 0) "Ready" else "Missing ${meal.missing}"
                    val heading = if (meal.slot == MealSlot.Dinner) "Tonight" else meal.slot.name
                    text(R.id.widget_heading, if (rectangular) "$heading · $status" else heading)
                    setContentDescription(R.id.widget_root, "$heading, ${meal.name.take(120)}, $status. Open meal plan")
                    if (small) {
                        text(R.id.widget_summary, if (inline) "${meal.name} · $status" else meal.name)
                        setInt(R.id.widget_summary, "setMaxLines", if (inline || rectangular || space > 65) 2 else 1)
                        return@apply
                    }
                    text(R.id.widget_title, meal.name)
                    val expanded = wide && width >= 300 && space >= 112
                    val lines = when {
                        !wide && space >= 135 -> 3
                        (!expanded && space >= 100) || space >= 135 -> 2
                        else -> 1
                    }
                    setInt(R.id.widget_title, "setMaxLines", lines)
                    show(R.id.widget_summary, false)
                    if (expanded && meal.servings != null) text(R.id.widget_summary, "Serves ${meal.servings}")
                    show(R.id.widget_gap)
                    show(R.id.widget_actions)
                    val icon = if (meal.missing == 0) R.id.widget_ready else R.id.widget_missing
                    // Keep the count legible beside the separate Recipe button.
                    if (width / scale >= (if (expanded) 320 else 140)) show(icon)
                    text(R.id.widget_status, status)
                    if (meal.missing > 0) color(context, R.id.widget_status, R.color.widget_soon)
                    if (expanded) {
                        show(R.id.widget_recipe)
                        setOnClickPendingIntent(R.id.widget_recipe, click(context, data.kitchen, KitchenLink.Recipe, meal.id))
                    }
                    if (wide || width >= 140) {
                        val id = if (wide) R.id.widget_photo else R.id.widget_thumb
                        show(id)
                        val thumbnail = image(if (wide) 192 else 80)
                        if (thumbnail == null) setImageViewResource(id, R.drawable.widget_cook)
                        else setImageViewBitmap(id, thumbnail)
                    }
                }
            }
        }
    }

    private fun foodRow(context: Context, food: WidgetFood, wide: Boolean) =
        RemoteViews(context.packageName, R.layout.widget_food).apply {
            text(R.id.food_name, food.name)
            text(R.id.food_date, food.due)
            color(context, R.id.food_date, when {
                food.days <= 0 -> R.color.widget_expired
                food.days <= 5 -> R.color.widget_soon
                else -> R.color.widget_muted
            })
            if (wide) {
                show(R.id.food_place)
                setContentDescription(R.id.food_place, food.place.name)
                setImageViewResource(R.id.food_place, when (food.place) {
                    Place.Pantry -> R.drawable.pantry
                    Place.Fridge -> R.drawable.widget_fridge
                    Place.Freezer -> R.drawable.widget_freezer
                })
            }
        }

    private fun thumbnail(photo: ByteArray?, side: Int): Bitmap? {
        if (photo == null) return null
        val image = runCatching {
            ThumbnailUtils.extractThumbnail(PhotoCodec.decode(photo, side), side, side)
        }.getOrNull() ?: return null
        val result = createBitmap(side, side)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(image, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        Canvas(result).drawRoundRect(0f, 0f, side.toFloat(), side.toFloat(), side * .16f, side * .16f, paint)
        return result
    }
}
