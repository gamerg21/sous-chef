package com.georgevina.souschef

import android.database.SQLException
import androidx.core.database.sqlite.transaction
import java.math.BigDecimal
import java.time.LocalDate

internal enum class KitchenAction(val title: String) {
    Add("Add groceries"), Check("Check off"), Empty("Ran out"),
    Stock("On hand"), Soon("Use soon"), List("Shopping list"), Suggest("What can I cook?"), Find("Find recipe")
}

private val compounds = Regex("""\b(?:macaroni and cheese|mac and cheese|salt and pepper|half and half|sweet and sour|fish and chips|peanut butter and jelly)\b""", RegexOption.IGNORE_CASE)
private val separators = Regex("""[,;\n&+]|\band\b""", RegexOption.IGNORE_CASE)
private val punctuation = Regex("""^[\s\p{P}]+|[\s\p{P}]+$""")

internal fun splitSpokenList(text: String): List<String> {
    // Split only between compound names. Preserve the user's spelling and casing.
    val protected = compounds.findAll(text).map { it.range }.toList()
    var start = 0
    val result = mutableListOf<String>()
    fun add(end: Int) {
        text.substring(start, end).replace(punctuation, "").trim().takeIf(String::isNotEmpty)?.let(result::add)
    }
    for (match in separators.findAll(text)) {
        if (protected.any { match.range.first in it }) continue
        add(match.range.first)
        start = match.range.last + 1
    }
    add(text.length)
    return result
}

internal fun spokenList(items: List<String>, limit: Int = 5): String {
    val parts = items.take(limit) + if (items.size > limit) listOf("${items.size - limit} more") else emptyList()
    return when (parts.size) {
        0, 1, 2 -> parts.joinToString(" and ")
        else -> parts.dropLast(1).joinToString(", ") + ", and " + parts.last()
    }
}

internal fun bestMatches(input: String, rows: List<Food>): List<Food> {
    val name = normalizeName(input)
    if (name.isEmpty()) return emptyList()
    val exact = rows.filter { normalizeName(it.name) == name }
    if (exact.isNotEmpty()) return exact
    val wanted = name.split(' ').toSet()
    val matches = rows.filter {
        val candidate = normalizeName(it.name).split(' ').toSet()
        candidate.containsAll(wanted) || wanted.containsAll(candidate)
    }
    return matches.takeIf { it.distinctBy { row -> normalizeName(row.name) }.size == 1 }.orEmpty()
}

internal fun KitchenState.onHand(place: Place? = null) = items.filter {
    !it.shopping && !it.out && (place == null || it.place == place)
}.sortedWith(compareBy<Food> { it.expires ?: LocalDate.MAX }.thenBy { normalizeName(it.name) })

internal fun KitchenState.rankedRecipes(today: LocalDate, days: Int): List<Suggestion> {
    val names = kitchenNameOrder()
    return suggestions(today, days).sortedWith(compareBy<Suggestion> { it.plan.missing.size }
        .thenByDescending { it.uses }.thenByDescending { it.recipe.favorited }
        .thenBy { it.recipe.lastCookedAt }.thenComparator { a, b -> names.compare(a.recipe.title, b.recipe.title) })
}

internal fun KitchenState.recipeIdeas(today: LocalDate) =
    rankedRecipes(today, 3).filter { it.plan.availableCount > 0 }.take(3)

internal fun List<Suggestion>.spokenIdeas(): String {
    val best = firstOrNull() ?: return "No saved recipes match what’s on hand."
    val title = best.recipe.title
    val missing = best.plan.missing.map { it.name }
    val others = drop(1).map { it.recipe.title }
    return buildString {
        when {
            missing.isNotEmpty() -> append("$title is closest. You’re missing ${spokenList(missing, 3)}.")
            best.plan.checks.isNotEmpty() -> append("Check your amounts for $title.")
            else -> append("You can make $title with what you have.")
        }
        if (best.soon.isNotEmpty()) append(" It uses up food that expires soon.")
        if (others.isNotEmpty()) append(" Or try ${others.joinToString(" or ")}.")
    }
}

internal data class KitchenReview(
    val kitchen: String, val before: List<Food>, val day: LocalDate,
    val additions: List<Food>, val checks: List<Food>, val emptied: List<Food>, val skipped: List<String>
) {
    val changes get() = additions.size + checks.size + emptied.size
    val used get() = emptied.filter { it.expires != null && it.expires >= day }
}

internal const val MAX_COMMAND_LENGTH = 4096
internal const val MAX_GROCERIES = 100

internal fun KitchenState.reviewAction(action: KitchenAction, input: String, today: LocalDate): KitchenReview? {
    val rules = placement ?: return null
    if (input.length > MAX_COMMAND_LENGTH) return null
    val name = input.trim().trimEnd('.', '?', '!').trim()
    if (name.isEmpty()) return null
    val open = ShoppingList(items).open
    val checks = if (action == KitchenAction.Check) bestMatches(name, open) else emptyList()
    val emptied = if (action == KitchenAction.Empty) bestMatches(name, onHand()) else emptyList()
    val names = when (action) {
        KitchenAction.Add -> splitSpokenList(name).takeIf { it.size in 1..MAX_GROCERIES } ?: return null
        KitchenAction.Empty -> listOf(emptied.firstOrNull()?.name ?: name)
        KitchenAction.Check -> emptyList()
        else -> return null
    }
    val known = open.mapTo(mutableSetOf()) { normalizeName(it.name) }
    val skipped = mutableListOf<String>()
    val now = System.currentTimeMillis()
    val additions = names.mapIndexedNotNull { index, line ->
        val row = shoppingEntry(line, rules)
        if (normalizeName(line) in known || !known.add(normalizeName(row.name))) {
            skipped.add(line)
            null
        } else row.copy(createdAt = now + index)
    }
    return KitchenReview(selected, items, today, additions, checks, emptied, skipped)
}

// A speech result is just a draft. Only the exact rows reviewed for this
// kitchen may be changed. Never rematch after a refresh or an account switch.
internal fun KitchenStore.applyAction(review: KitchenReview, rules: Placement, today: LocalDate = LocalDate.now()) {
    writableDatabase.transaction {
        if (review.changes == 0 || review.kitchen != scopeId ||
            review.day != today || items() != review.before) throw SQLException("Review the kitchen again")
        review.emptied.forEach { save(it.copy(quantity = BigDecimal.ZERO, expires = null)) }
        review.used.forEach {
            val outcome = PantryOutcome(it.name, false, today, it.expires)
            recordOutcome(outcome)
            linkEdits(listOf(it.id, outcome.id))
        }
        review.checks.forEach { save(it.copy(checked = true)) }
        review.additions.forEach(::save)
        if (household != null) {
            try {
                val sync = CloudSync(this@applyAction, rules)
                if (sync.awaitingReceipt()) throw SQLException("Sync first")
            } catch (failure: CloudFailure) {
                throw SQLException("Cannot prepare changes", failure)
            }
        }
    }
}
