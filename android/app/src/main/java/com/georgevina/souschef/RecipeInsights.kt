package com.georgevina.souschef

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal val insightFilters = mapOf("almost" to "Almost there", "popular" to "Popular",
    "recent" to "Newly added", "quick" to "Quick", "expiring" to "Uses food expiring soon")

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RecipeInsights(stats: RecipeStats, layout: CookLayout, close: () -> Unit,
                            filter: String, toggle: (String) -> Unit, period: RecipePeriod,
                            choose: (RecipePeriod) -> Unit, open: (Recipe) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val orange = insightOrange()
    val ready = stats.ready.size
    val almost = stats.almost.size
    GlanceCards(layout, close, first = {
        InsightCard(selected = filter == "ready", action = { toggle("ready") }) {
            Metric(ready, if (ready == 1) "recipe ready to cook" else "recipes ready to cook")
            Segments(listOf(ready to colors.primary, almost to orange, stats.total - ready - almost to colors.outlineVariant))
            val coverage = when {
                stats.total == 0 -> "Add a recipe to see what you can cook."
                ready == 0 -> "Check what’s missing from your recipes."
                ready == stats.total -> "Your pantry covers every ingredient."
                else -> "Your pantry covers every ingredient for $ready of ${stats.total} recipes."
            }
            Text(coverage,
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        TilePair(first = {
            InsightCard(it, filter == "almost", { toggle("almost") }) { Metric(almost, "almost there", orange) }
        }, second = {
            InsightCard(it, filter == "expiring", { toggle("expiring") }) {
                Metric(stats.expiring.size, "use food expiring soon", colors.error)
            }
        })
        TilePair(first = {
            InsightCard(it, filter == "quick", { toggle("quick") }) {
                Metric(stats.quick.size, "ready in $QUICK_MINUTES min", colors.secondary)
            }
        }, second = {
            InsightCard(it, filter == "favorite", { toggle("favorite") }) {
                Metric(stats.favorites, "favorites", colors.tertiary)
            }
        })
    }, second = {
        InsightCard {
            ToggleTitle("Popular", filter == "popular")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                RecipePeriod.entries.forEach { option ->
                    FilterChip(period == option, { choose(option) }, { Text(option.title) })
                }
            }
            if (stats.popular.isEmpty()) Text("Plan or cook a recipe and it shows up here.")
            stats.popular.take(3).forEachIndexed { index, (recipe, count) ->
                Row(Modifier.fillMaxWidth().clickable { open(recipe) }.heightIn(min = 52.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("${index + 1}", color = colors.onSurfaceVariant)
                    RecipeThumbnail(recipe)
                    Text(recipe.title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    Text("$count×", color = colors.primary)
                }
            }
            if (stats.popular.isNotEmpty() || filter == "popular") {
                OutlinedButton({ toggle("popular") }, Modifier.fillMaxWidth()) {
                    Text(if (filter == "popular") "Showing popular recipes" else "Show all ${stats.popular.size} popular")
                }
            }
        }
        if (stats.recent.isNotEmpty()) InsightCard(selected = filter == "recent", action = { toggle("recent") }) {
            ToggleTitle("Newly added", filter == "recent")
            Text("Last $RECENT_DAYS days", style = MaterialTheme.typography.bodySmall)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${stats.recent.size}", style = MaterialTheme.typography.headlineMedium)
                Spacer(Modifier.width(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy((-10).dp)) {
                    stats.recent.take(5).forEach { RecipeThumbnail(it) }
                }
            }
        }
        if (stats.tags.isNotEmpty()) InsightCard {
            ToggleTitle("By tag", false)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                stats.tags.take(12).forEach { (tag, count) ->
                    FilterChip(filter == "tag:$tag", { toggle("tag:$tag") }, { Text("$tag · $count") })
                }
            }
        }
    })
}
