package com.georgevina.souschef

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZonedDateTime
import kotlin.math.roundToInt

internal data class MonthOutcomes(val used: Int, val wasted: Int) {
    val total get() = used + wasted
    val usedPercent get() = if (total == 0) null else (100.0 * used / total).roundToInt()
}

internal fun List<PantryOutcome>.monthOutcomes(today: LocalDate): MonthOutcomes {
    val month = YearMonth.from(today)
    val relevant = filter { YearMonth.from(it.on) == month }
    val wasted = relevant.count { it.wasted }
    return MonthOutcomes(relevant.size - wasted, wasted)
}

private fun List<String>.frequencies() = groupingBy { it }.eachCount().toList()
    .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })

internal fun List<Food>.expiring(today: LocalDate, days: Int): List<Food> {
    val lots = filter { it.useSoon(today, days) }
    if (lots.size < 2) return lots
    val names = kitchenNameOrder()
    return lots.sortedWith(compareBy<Food> { it.expires }.thenComparator { a, b -> names.compare(a.name, b.name) })
}

// The ring represents time remaining in the inclusive window. An overdue
// lot gets a full red ring, separate from the orange countdown.
internal fun daysLeftFraction(left: Long, window: Int) =
    if (left < 0) 1f else ((left + 1f) / (window.coerceAtLeast(1) + 1f)).coerceIn(.08f, 1f)

// The library counts ingredient coverage. The cooking screen still asks the
// cook to check incompatible amounts before making an inventory deduction.
private fun KitchenState.missing(recipe: Recipe): Int? =
    if (recipe.ingredients.isEmpty()) null else plans[recipe.id]?.missing?.size

internal class PantryStats(state: KitchenState, today: LocalDate, days: Int) {
    private val stock = state.items.filter { !it.shopping && !it.out }
    val total = stock.size
    val locations = Place.entries.associateWith { where -> stock.count { it.place == where } }
    val expiring = stock.expiring(today, days)
    val past = expiring.count { it.past(today) }
    val soon = expiring.size - past
    val undated = stock.count { it.expires == null }
    val fresh = total - expiring.size - undated
    val freshPercent = if (undated == total) null else (100.0 * fresh / (total - undated)).roundToInt()
    val ready = state.recipes.count { state.missing(it) == 0 }
    val readyWithChecks = state.recipes.count { state.missing(it) == 0 && state.plans.getValue(it.id).checks.isNotEmpty() }
    val categories = stock.map { it.category.ifBlank { "Other" } }.frequencies().let { all ->
        if (all.size <= 5) all else all.take(4) + ("Everything else" to all.drop(4).sumOf { it.second })
    }
    val month = state.outcomes.monthOutcomes(today)
}

internal data class Suggestion(val recipe: Recipe, val plan: CookingPlan, val soon: List<Food>, val uses: Int)

internal fun KitchenState.suggestions(today: LocalDate, days: Int): List<Suggestion> {
    val batches = items.expiring(today, days).groupBy { normalizeName(it.name) }
    return recipes.filter { it.ingredients.isNotEmpty() }.map { recipe ->
        val names = recipe.ingredients.map { normalizeName(it.pantryName) }.filter { it in batches }
        val soon = names.distinct().flatMap { batches.getValue(it) }.sortedBy { it.expires }
        Suggestion(recipe, plans.getValue(recipe.id), soon, names.size)
    }
}

// Kotlin’s stable sort preserves readiness order for equal dates and counts.
internal fun List<Suggestion>.rankForUsingUp() = filter { it.soon.isNotEmpty() }.sortedWith(
    compareByDescending<Suggestion> { it.soon.size }.thenBy { it.soon.first().expires })

internal fun Suggestion.expirySummary(today: LocalDate) = soon.take(3).joinToString(
    prefix = "Uses ", postfix = if (soon.size > 3) "…" else ""
) { food ->
    val days = requireNotNull(food.expires).toEpochDay() - today.toEpochDay()
    val date = when {
        days < -1L -> "expired ${-days} days ago"
        days == -1L -> "expired yesterday"
        days == 0L -> "today"
        days == 1L -> "tomorrow"
        else -> "in $days days"
    }
    "${food.name} ($date)"
}

internal enum class RecipePeriod(val days: Long, val title: String) {
    Week(7, "This week"), Month(30, "This month")
}

internal const val QUICK_MINUTES = 20
internal const val RECENT_DAYS = 30L

internal class RecipeStats(state: KitchenState, today: LocalDate, days: Int, period: RecipePeriod,
                           now: ZonedDateTime = ZonedDateTime.now()) {
    private val recipes = state.recipes
    private val searchText by lazy { recipes.associate { it.id to it.searchText() } }
    val total = recipes.size
    val ready = recipes.filter { state.missing(it) == 0 }.map { it.id }.toSet()
    val readyWithChecks = ready.count { state.plans.getValue(it).checks.isNotEmpty() }
    val almost = recipes.filter { state.missing(it) in 1..2 }.map { it.id }.toSet()
    val expiring = state.suggestions(today, days).filter { it.soon.isNotEmpty() }.map { it.recipe.id }.toSet()
    val quick = recipes.filter { (it.totalTimeMinutes ?: Int.MAX_VALUE) <= QUICK_MINUTES }.map { it.id }.toSet()
    val favorites = recipes.count { it.favorited }
    val tags = recipes.flatMap { it.tags.distinct() }.frequencies()
    private val newSince = now.minusDays(RECENT_DAYS).toInstant().toEpochMilli()
    val recent = recipes.filter { it.createdAt >= newSince }.sortedByDescending { it.createdAt }
    val popular: List<Pair<Recipe, Int>>

    init {
        val from = today.minusDays(period.days)
        val through = today.plusDays(7)
        val since = now.minusDays(period.days).toInstant().toEpochMilli()
        val mealDays = state.meals.map { it.recipeId to it.day }.toSet()
        val counts = state.meals.filter { it.day >= from && it.day < through }.groupingBy { it.recipeId }.eachCount()
        popular = recipes.mapNotNull { recipe ->
            var count = counts[recipe.id] ?: 0
            val cooked = recipe.lastCookedAt
            if (cooked != null && cooked >= since) {
                val date = Instant.ofEpochMilli(cooked).atZone(now.zone).toLocalDate()
                if ((recipe.id to date) !in mealDays) count++
            }
            if (count > 0) recipe to count else null
        }.sortedWith(compareByDescending<Pair<Recipe, Int>> { it.second }.thenByDescending { it.first.createdAt })
    }

    fun visible(query: String, filter: String): List<Recipe> {
        val candidates = when (filter) {
            "popular" -> popular.map { it.first }
            "recent" -> recent
            "ready" -> recipes.filter { it.id in ready }
            "almost" -> recipes.filter { it.id in almost }
            "expiring" -> recipes.filter { it.id in expiring }
            "quick" -> recipes.filter { it.id in quick }
            "favorite" -> recipes.filter { it.favorited }
            "" -> recipes
            else -> recipes.filter { filter.removePrefix("tag:") in it.tags }
        }
        val term = foldDiacritics(query.trim())
        return if (term.isEmpty()) candidates else candidates.filter {
            searchText.getValue(it.id).contains(term, ignoreCase = true)
        }
    }
}
