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
import android.view.View
import android.widget.RemoteViews

internal object WidgetViews {
    fun responsive(context: Context, kind: WidgetKind, data: WidgetSnapshot?, options: Bundle): RemoteViews {
        if (Build.VERSION.SDK_INT >= 31) {
            val sizes = listOf(100 to 40, 110 to 74, 110 to 110, 140 to 136, 265 to 115, 300 to 140)
            return RemoteViews(sizes.associate { (w, h) ->
                SizeF(w.toFloat(), h.toFloat()) to render(context, kind, data, w, h)
            })
        }
        val narrow = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 140)
        val wide = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, narrow)
        val short = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 130)
        val tall = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, short)
        return RemoteViews(render(context, kind, data, wide, short), render(context, kind, data, narrow, tall))
    }

    private fun RemoteViews.show(id: Int, visible: Boolean = true) =
        setViewVisibility(id, if (visible) View.VISIBLE else View.GONE)

    private fun RemoteViews.text(id: Int, value: String) {
        show(id)
        setTextViewText(id, value.take(160))
    }

    private fun click(context: Context, scope: String?, link: KitchenLink, recipe: String? = null): PendingIntent {
        val intent = link.intent(context, recipe).putExtra(KitchenRequest.SCOPE, scope)
        return PendingIntent.getActivity(context, scope.hashCode(), intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun render(context: Context, kind: WidgetKind, data: WidgetSnapshot?, width: Int, height: Int): RemoteViews {
        val scale = context.resources.configuration.fontScale.coerceAtLeast(1f)
        val space = ((height - 24) / scale).toInt()
        val inline = space < 48
        val small = space < 86
        val wide = width / scale >= 265 && space >= 90
        return RemoteViews(context.packageName, kind.layout).apply {
            setOnClickPendingIntent(R.id.widget_root, click(context, data?.kitchen, kind.link))
            // Launchers may reapply these actions onto the previous kitchen’s
            // view instead of inflating XML. Explicitly reset all optional data.
            val pad = ((if (inline) 5 else 12) * context.resources.displayMetrics.density).toInt()
            val vertical = if (inline) 0 else pad
            setViewPadding(R.id.widget_root, pad, vertical, pad, vertical)
            setContentDescription(R.id.widget_root, null)
            show(R.id.widget_header, !inline)
            text(R.id.widget_summary, context.getString(R.string.widget_open))
            setInt(R.id.widget_summary, "setMaxLines", 3)
            when (kind) {
                WidgetKind.Shopping -> {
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
                    setTextViewText(R.id.widget_status, "")
                    setTextColor(R.id.widget_status, context.getColor(R.color.widget_brand))
                    show(R.id.widget_title, false)
                    show(R.id.widget_actions, false)
                    show(R.id.widget_recipe, false)
                    setOnClickPendingIntent(R.id.widget_recipe, null)
                }
            }
            if (data == null) return@apply
            when (kind) {
                WidgetKind.Shopping -> {
                    setTextViewText(R.id.widget_header, "Shopping")
                    val count = data.count
                    val names = data.shopping.take(if (wide) 6 else 3).joinToString()
                    if (!small) text(R.id.widget_count, count.toString())
                    text(R.id.widget_summary, when {
                        count == 0 -> "Nothing to buy"
                        small -> "$count to buy"
                        else -> names
                    })
                    setInt(R.id.widget_summary, "setMaxLines", if (space >= 100) 2 else 1)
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
                        val limit = if (inline) 1 else ((space - 22) / 22).coerceIn(1, if (wide) 4 else 3)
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
                    text(R.id.widget_heading, if (small && width > 190) "$heading · $status" else heading)
                    setContentDescription(R.id.widget_root, "$heading, ${meal.name.take(120)}, $status. Open meal plan")
                    if (small) {
                        text(R.id.widget_summary, if (inline) "${meal.name} · $status" else meal.name)
                        setInt(R.id.widget_summary, "setMaxLines", if (inline || space > 65) 2 else 1)
                        return@apply
                    }
                    text(R.id.widget_title, meal.name)
                    val expanded = wide && width >= 300 && space >= 112
                    setInt(R.id.widget_title, "setMaxLines", if (space >= 100 && !expanded || space >= 135) 2 else 1)
                    show(R.id.widget_summary, false)
                    if (expanded && meal.servings != null) text(R.id.widget_summary, "Serves ${meal.servings}")
                    show(R.id.widget_actions)
                    text(R.id.widget_status, status)
                    if (meal.missing > 0) setTextColor(R.id.widget_status, context.getColor(R.color.widget_soon))
                    if (expanded) {
                        show(R.id.widget_recipe)
                        setOnClickPendingIntent(R.id.widget_recipe, click(context, data.kitchen, KitchenLink.Recipe, meal.id))
                    }
                    if (wide || width >= 140) {
                        val id = if (wide) R.id.widget_photo else R.id.widget_thumb
                        show(id)
                        setImageViewBitmap(id, thumbnail(context, meal.photo, if (wide) 192 else 80))
                    }
                }
            }
        }
    }

    private fun foodRow(context: Context, food: WidgetFood, wide: Boolean) =
        RemoteViews(context.packageName, R.layout.widget_food).apply {
            text(R.id.food_name, food.name)
            text(R.id.food_date, food.due)
            setTextColor(R.id.food_date, context.getColor(when {
                food.days <= 0 -> R.color.widget_expired
                food.days <= 5 -> R.color.widget_soon
                else -> R.color.widget_muted
            }))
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

    private fun thumbnail(context: Context, photo: ByteArray?, side: Int): Bitmap {
        val image = photo?.let { runCatching {
            ThumbnailUtils.extractThumbnail(PhotoCodec.decode(it, side), side, side)
        }.getOrNull() }
        val result = createBitmap(side, side)
        val canvas = Canvas(result)
        if (image == null) {
            val margin = side / 4
            requireNotNull(context.getDrawable(R.drawable.cook)).mutate().apply {
                setTint(context.getColor(R.color.widget_brand))
                setBounds(margin, margin, side - margin, side - margin)
                draw(canvas)
            }
        } else {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = BitmapShader(image, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            }
            canvas.drawRoundRect(0f, 0f, side.toFloat(), side.toFloat(), side * .16f, side * .16f, paint)
        }
        return result
    }
}
