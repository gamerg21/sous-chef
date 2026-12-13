package com.georgevina.souschef

import java.math.BigDecimal
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

// Community compares ingredient names. Only the cooking planner checks
// whether the amounts and units suffice for a given number of servings.
internal data class CommunityMatch(val have: Int, val total: Int, val missing: List<String>) {
    val share get() = if (total > 0) have.toDouble() / total else 0.0
    val ready get() = total > 0 && have == total

    fun missingText(limit: Int): String? {
        if (missing.isEmpty()) return null
        val names = missing.take(limit).joinToString(", ")
        return "Missing $names" + if (missing.size > limit) " and ${missing.size - limit} more" else ""
    }
}

internal object CommunityPantry {
    private val minimum = BigDecimal("0.000001")

    fun stock(items: List<Food>) = items.asSequence().filter { !it.shopping && it.quantity > minimum }
        .map { normalizeName(it.name) }.filter { it.isNotEmpty() }.toSet()

    fun match(names: List<String>, stock: Set<String>): CommunityMatch {
        val seen = mutableSetOf<String>()
        val missing = mutableListOf<String>()
        for (name in names) {
            val key = normalizeName(name)
            if (key.isNotEmpty() && seen.add(key) && key !in stock) missing.add(name.trim())
        }
        return CommunityMatch(seen.size - missing.size, seen.size, missing)
    }

    fun withMatches(rows: List<Publication>, items: List<Food>): List<Publication> {
        val stock = stock(items)
        return rows.map { it.copy(pantry = match(it.ingredients, stock)) }
    }

    // Preserve the original feed order for ties, including after a stock edit.
    fun rank(rows: List<Publication>, items: List<Food>) = withMatches(rows, items)
        .sortedWith(compareByDescending<Publication> { it.pantry?.share }.thenByDescending { it.pantry?.have })
}

// Only read coverage from the companion that actually owns this kitchen.
// A public listing cannot claim that the phone has particular ingredients.
internal fun JSONObject.serverPantry(): CommunityMatch? {
    if (isNull("pantry")) return null
    val match = getJSONObject("pantry")
    val have = match.getInt("have")
    val total = match.getInt("total")
    val names = match.getJSONArray("missing")
    require(total in 0..200 && have in 0..total && names.length() == total - have)
    val missing = List(names.length()) { i ->
        (names.get(i) as String).trim().also { require(it.length in 1..500 && '\u0000' !in it) }
    }
    return CommunityMatch(have, total, missing)
}

// Never send stock or a pantry parameter to a public service. Keep the
// unranked candidates so the phone can reorder them without a network read.
internal suspend fun CommunityClient.pantryCandidates(tag: String): CommunityPage {
    val query = Feed(tag = tag)
    if (server != null && !legacy) {
        val result = server.feed(query, null, pantry = true)
        return CommunityPage(result.rows("recipes", 100) {
            it.listing().copy(pantry = it.serverPantry())
        }, null)
    }
    val candidates = mutableListOf<Publication>()
    val visited = mutableSetOf<String>()
    var cursor: String? = null
    do {
        currentCoroutineContext().ensureActive()
        val next = page(query, cursor, limit = 50)
        candidates.addAll(next.rows.take(100 - candidates.size))
        cursor = next.cursor ?: break
    } while (candidates.size < 100 && visited.add(cursor) && visited.size < 100)
    return CommunityPage(candidates, null)
}
