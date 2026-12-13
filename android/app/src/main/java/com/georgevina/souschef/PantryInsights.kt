package com.georgevina.souschef

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PantryInsights(state: KitchenState, today: LocalDate, days: Int, layout: CookLayout,
                            close: () -> Unit, place: Place?, soon: Boolean, filter: (Place?, Boolean) -> Unit,
                            edit: (Food) -> Unit) {
    val stats = remember(state.items, state.outcomes, state.recipes, state.plans, today, days) {
        PantryStats(state, today, days)
    }
    val colors = MaterialTheme.colorScheme
    val orange = insightOrange()
    val blue = if (androidx.compose.foundation.isSystemInDarkTheme()) Color(0xFF82C6FF) else Color(0xFF23669B)
    GlanceCards(layout, close, top = {
        InsightCard {
            Metric(stats.total, if (stats.total == 1) "item in stock" else "items in stock")
            Segments(stats.locations.map { (where, count) ->
                val color = when (where) {
                    Place.Pantry -> orange
                    Place.Fridge -> colors.primary
                    Place.Freezer -> blue
                }
                count to color.copy(alpha = if (place == null || place == where) 1f else 0.3f)
            })
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                stats.locations.forEach { (where, count) ->
                    FilterChip(place == where, { filter(where.takeUnless { it == place }, false) },
                        { Text("$where · $count") })
                }
            }
        }
    }, first = {
        TilePair(first = { modifier, _ ->
            InsightCard(modifier, soon, { filter(null, !soon) }) {
                Metric(stats.expiring.size, "to use soon", if (stats.expiring.isEmpty()) colors.primary else orange)
            }
        }, second = { modifier, _ ->
            InsightCard(modifier) {
                Metric(stats.ready, if (stats.ready == 1) "recipe ready" else "recipes ready")
                AmountCheckNotice(stats.readyWithChecks)
            }
        })
        InsightCard {
            ToggleTitle("Freshness", false)
            stats.freshPercent?.let { Text("$it% fresh", color = colors.primary, style = MaterialTheme.typography.titleMedium) }
            Segments(listOf(stats.past to colors.error, stats.soon to orange, stats.fresh to colors.primary,
                stats.undated to colors.outlineVariant))
            listOf("Past date" to stats.past, "Use soon" to stats.soon, "Fresh" to stats.fresh,
                "No date" to stats.undated).forEach { (label, count) ->
                Row {
                    Text(label, Modifier.weight(1f))
                    Text(count.toString(), style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }, second = {
        if (stats.expiring.isNotEmpty()) InsightCard {
            ToggleTitle("Use soon", false)
            stats.expiring.take(5).forEach { food ->
                val left = ChronoUnit.DAYS.between(today, food.expires)
                val color = when {
                    left < 0 -> colors.error
                    left <= 1 -> orange
                    else -> colors.primary
                }
                Row(Modifier.fillMaxWidth().clickable(enabled = !state.busy) { edit(food) }.heightIn(min = 52.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(progress = { (1f - left.toFloat() / (days + 1)).coerceIn(0f, 1f) },
                        modifier = Modifier.size(26.dp).clearAndSetSemantics {}, color = color, strokeWidth = 4.dp,
                        trackColor = color.copy(alpha = .15f))
                    Text(food.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    Text(when {
                        left < 0 -> "${-left}d ago"
                        left == 0L -> "Today"
                        left == 1L -> "Tomorrow"
                        else -> "$left days"
                    }, color = color)
                }
            }
        }
        if (stats.categories.size > 1) InsightCard {
            ToggleTitle("What’s in stock", false)
            val most = stats.categories.maxOf { it.second }
            stats.categories.forEach { (label, count) ->
                Row {
                    Text(label, Modifier.weight(1f))
                    Text(count.toString())
                }
                LinearProgressIndicator(progress = { count.toFloat() / most }, modifier = Modifier.fillMaxWidth()
                    .height(8.dp).clearAndSetSemantics {})
            }
        }
        InsightCard {
            ToggleTitle(today.month.getDisplayName(TextStyle.FULL, Locale.getDefault()), false)
            val month = stats.month
            if (month.total == 0) {
                Text("Finish or toss something and it’s counted here, so you can see how little goes to waste.")
            } else {
                Text("${month.usedPercent}% used up", color = colors.primary, style = MaterialTheme.typography.titleMedium)
                Text("${month.used} used · ${month.wasted} thrown away")
                Segments(listOf(month.used to colors.primary, month.wasted to colors.error))
            }
        }
    })
}
