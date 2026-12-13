package com.georgevina.souschef

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal val insightFilters = mapOf("almost" to "Almost there", "popular" to "Popular",
    "recent" to "Newly added", "quick" to "Quick", "expiring" to "Uses food expiring soon")

@Composable
internal fun RecipeFilterIcon(filter: String, modifier: Modifier) {
    when (filter) {
        "favorite" -> Icon(Icons.Default.Favorite, null, modifier)
        "almost" -> Icon(Icons.Default.ShoppingCart, null, modifier)
        "popular" -> Icon(painterResource(R.drawable.flame), null, modifier)
        "expiring" -> Icon(painterResource(R.drawable.hourglass), null, modifier)
        "quick" -> Icon(painterResource(R.drawable.timer), null, modifier)
        "recent" -> Icon(painterResource(R.drawable.suggest), null, modifier)
    }
}

@Composable
internal fun RecipeInsights(stats: RecipeStats, layout: CookLayout, close: () -> Unit,
                            filter: String, toggle: (String) -> Unit, period: RecipePeriod,
                            choose: (RecipePeriod) -> Unit, open: (Recipe) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val quickTint = if (colors.surface.luminance() < .5f) Color(0xFF93C9FF) else Color(0xFF145CA4)
    GlanceCards(layout, close, first = {
        ReadyCard(stats, filter == "ready") { toggle("ready") }
        TilePair(first = { modifier, width ->
            RecipeTile(modifier, width, "almost", stats.almost.size, "almost there", insightOrange(), filter, toggle)
        }, second = { modifier, width ->
            RecipeTile(modifier, width, "expiring", stats.expiring.size, "use food expiring soon", colors.error, filter, toggle)
        })
        TilePair(first = { modifier, width ->
            RecipeTile(modifier, width, "quick", stats.quick.size, "ready in $QUICK_MINUTES min", quickTint, filter, toggle)
        }, second = { modifier, width ->
            RecipeTile(modifier, width, "favorite", stats.favorites, "favorites", favoriteColor(), filter, toggle)
        })
    }, second = {
        PopularCard(stats.popular, period, choose, open, filter == "popular") { toggle("popular") }
        if (stats.recent.isNotEmpty()) RecentCard(stats.recent, filter == "recent") { toggle("recent") }
        if (stats.tags.isNotEmpty()) TagCard(stats.tags, filter, toggle)
    })
}

@Composable
private fun FilterIndicator(active: Boolean) {
    Icon(if (active) Icons.Default.CheckCircle else Icons.AutoMirrored.Filled.KeyboardArrowRight,
        null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
}

@Composable
private fun ReadyCard(stats: RecipeStats, active: Boolean, toggle: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val ready = stats.ready.size
    val almost = stats.almost.size
    InsightCard(selected = active, action = toggle,
        actionLabel = if (active) "Show all recipes" else "Show ready recipes") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                InsightNumber(ready, if (ready == 1) "recipe ready to cook" else "recipes ready to cook", group = false)
            }
            FilterIndicator(active)
        }
        Segments(listOf(ready to colors.primary, almost to insightOrange(), stats.total - ready - almost to colors.outlineVariant))
        val coverage = when {
            stats.total == 0 -> "Add a recipe to see what you can cook."
            ready == 0 -> "Check what’s missing from your recipes."
            stats.readyWithChecks > 0 && ready == stats.total -> "All ingredients are in your pantry."
            stats.readyWithChecks > 0 -> "Your pantry has the ingredients for $ready of ${stats.total} recipes."
            ready == stats.total -> "Your pantry covers every ingredient."
            else -> "Your pantry covers every ingredient for $ready of ${stats.total} recipes."
        }
        Text(coverage, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        AmountCheckNotice(stats.readyWithChecks)
    }
}

@Composable
private fun RecipeTile(modifier: Modifier, width: Dp, key: String, number: Int, caption: String, tint: Color,
                       filter: String, toggle: (String) -> Unit) {
    val active = filter == key
    val ink = if (!active) tint else if (tint.luminance() > .18f) Color.Black else Color.White
    InsightCard(modifier, active, { toggle(key) },
        actionLabel = if (active) "Show all recipes" else "Filter recipes", tint = tint) {
        // Decide before measuring the equal-height pair. A wrapping row can
        // otherwise report only the icon's intrinsic height and lose its text.
        val narrow = width < 180.dp
        @Composable fun badge() {
            CompositionLocalProvider(LocalContentColor provides ink) {
                Box(Modifier.size(if (narrow) 34.dp else 44.dp)
                    .background(if (active) tint else tint.copy(alpha = .14f), RoundedCornerShape(11.dp)),
                    contentAlignment = Alignment.Center) {
                    RecipeFilterIcon(key, Modifier.size(21.dp))
                }
            }
        }
        @Composable fun metric() {
            Column {
                Text(number.toString(), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(caption, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (narrow) {
            badge()
            metric()
        } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            badge()
            metric()
        }
    }
}

@Composable
private fun PeriodPicker(period: RecipePeriod, choose: (RecipePeriod) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val group = Modifier.fillMaxWidth().selectableGroup().background(colors.background, RoundedCornerShape(16.dp)).padding(3.dp)
    @Composable fun option(value: RecipePeriod, modifier: Modifier) {
        val active = period == value
        Surface(selected = active, onClick = { choose(value) }, modifier = modifier.heightIn(min = 48.dp).semantics { role = Role.RadioButton },
            shape = RoundedCornerShape(13.dp), color = if (active) colors.primaryContainer else Color.Transparent,
            contentColor = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant) {
            Box(Modifier.padding(6.dp), contentAlignment = Alignment.Center) {
                Text(value.title, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
            }
        }
    }
    if (largeText()) Column(group) {
        RecipePeriod.entries.forEach { option(it, Modifier.fillMaxWidth()) }
    } else Row(group.height(IntrinsicSize.Min)) {
        RecipePeriod.entries.forEach { option(it, Modifier.weight(1f).fillMaxHeight()) }
    }
}

@Composable
private fun PopularCard(entries: List<Pair<Recipe, Int>>, period: RecipePeriod, choose: (RecipePeriod) -> Unit,
                        open: (Recipe) -> Unit, active: Boolean, toggle: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    InsightCard {
        InsightHeading("Popular") { RecipeFilterIcon("popular", Modifier.size(20.dp)) }
        PeriodPicker(period, choose)
        if (entries.isEmpty()) Text("Plan or cook a recipe and it shows up here.")
        Column {
            entries.take(3).forEachIndexed { index, (recipe, count) ->
                if (index > 0) HorizontalDivider(Modifier.padding(start = 64.dp), color = colors.outlineVariant)
                val times = if (count == 1) "once" else "$count times"
                Row(Modifier.fillMaxWidth().semantics {
                    contentDescription = "Rank ${index + 1}, ${recipe.title}, $times"
                }.clickable(role = Role.Button, onClickLabel = "Open recipe") { open(recipe) }
                    .heightIn(min = 52.dp).padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("${index + 1}", color = colors.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
                    RecipeImage(recipe, Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).clearAndSetSemantics {}, 200)
                    TrailingDetailRow(leading = {
                        Text(recipe.title, style = MaterialTheme.typography.titleSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }, trailing = {
                        Text("$count×", style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                    })
                }
            }
        }
        if (entries.isNotEmpty() || active) {
            OutlinedButton(toggle, Modifier.fillMaxWidth().semantics { selected = active }) {
                if (active) Icon(Icons.Default.Check, null, Modifier.size(18.dp))
                else Icon(painterResource(R.drawable.sort_dates), null, Modifier.size(18.dp))
                Text(if (active) "Showing popular recipes" else "Show all ${entries.size} popular",
                    Modifier.padding(start = 6.dp), textAlign = TextAlign.Center)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RecentCard(recipes: List<Recipe>, active: Boolean, toggle: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    InsightCard(selected = active, action = toggle,
        actionLabel = if (active) "Show all recipes" else "Show newly added recipes") {
        TrailingDetailRow(minimumLeadingWidth = 135.dp, leading = {
            InsightHeading("Newly added") { RecipeFilterIcon("recent", Modifier.size(20.dp)) }
        }, trailing = {
            Text("Last $RECENT_DAYS days", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        })
        Row(verticalAlignment = Alignment.CenterVertically) {
            FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${recipes.size}", Modifier.align(Alignment.CenterVertically),
                    style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy((-12).dp)) {
                    recipes.take(5).forEach {
                        RecipeImage(it, Modifier.size(40.dp).clip(CircleShape).border(2.dp, colors.surface, CircleShape)
                            .clearAndSetSemantics {}, 200)
                    }
                }
            }
            FilterIndicator(active)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagCard(tags: List<Pair<String, Int>>, filter: String, toggle: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    InsightCard {
        InsightHeading("By tag") { Text("#", fontWeight = FontWeight.Bold) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            tags.take(12).forEach { (tag, count) ->
                val active = filter == "tag:$tag"
                FilterChip(active, { toggle("tag:$tag") }, { Text("$tag · $count") },
                    modifier = Modifier.heightIn(min = 48.dp), shape = CircleShape,
                    colors = FilterChipDefaults.filterChipColors(containerColor = colors.primary.copy(alpha = .12f),
                        labelColor = colors.primary, selectedContainerColor = colors.primary, selectedLabelColor = colors.onPrimary),
                    border = null)
            }
        }
    }
}
