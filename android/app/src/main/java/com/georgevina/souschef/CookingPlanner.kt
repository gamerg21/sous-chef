package com.georgevina.souschef

import java.math.MathContext
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min

data class Deduction(val item: Food, val remaining: Double) {
    val quantity get() = item.quantity.toDouble() - remaining
}

data class CookingPlan(
    val missing: List<Ingredient>,
    val checks: List<String>,
    val deductions: List<Deduction>,
    val availableCount: Int,
) {
    val gaps get() = missing.size + checks.size
    val ready get() = gaps == 0
    val label get() = when {
        ready -> "Ready now"
        missing.isEmpty() -> "Check amounts"
        else -> "${missing.size} missing" + if (checks.isEmpty()) "" else " · Check amounts"
    }
}

internal class CookingPlanner(private val match: IngredientMatch) {
    private data class Lot(val food: Food, var left: Double = food.quantity.toDouble())
    private data class Spare(val food: String, val part: String, val same: Boolean, val unit: String, var count: Double)
    private val optional = Regex("""\boptional\b|to taste""", RegexOption.IGNORE_CASE)

    // The same deterministic allocation drives readiness, the preview and the transaction.
    fun plan(lines: List<Ingredient>, stock: List<Food>, scale: Double = 1.0,
             mealStarts: Set<Int> = emptySet()): CookingPlan {
        require(scale.isFinite() && scale > 0)
        val lots = stock.filterNot { it.shopping }.sortedBy { it.expires ?: LocalDate.MAX }.map(::Lot)
        val missing = mutableListOf<Ingredient>()
        val checks = mutableListOf<String>()
        val spares = mutableListOf<Spare>()
        var available = 0
        if (lines.isEmpty()) checks.add("Add ingredients before tracking inventory automatically.")
        for ((index, line) in lines.withIndex()) {
            if (index in mealStarts) spares.clear()
            if (optional.containsMatchIn(line.note) || Units.find(line.unit)?.kind == "qualitative") continue
            val key = normalizeName(line.pantryName)
            val linked = line.mappingLabel.isNotBlank()
            val exact = lots.filter { normalizeName(it.food.name) == key && (linked || match.noteAllows(it.food.name, line)) }
            val measured = line.quantity?.times(scale)?.takeIf { it.isFinite() && it > 0 }
            var needed = measured ?: 0.0
            val counted = line.unit.isBlank() || Units.find(line.unit)?.kind == "count"
            val part = if (counted && measured != null) match.part(line.name) else null
            // Cracking one shell supplies one yolk and one white within the same meal.
            if (part != null && measured != null) for (spare in spares) {
                if (needed <= EPS) break
                if ((spare.part == part) != spare.same) continue
                if (linked && normalizeName(spare.food) != key || !linked && !match.whole(spare.food, line)) continue
                val count = Units.convert(spare.count, spare.unit, line.unit) ?: continue
                val take = min(needed, count)
                spare.count -= Units.convert(take, line.unit, spare.unit)!!
                needed -= take
            }
            val short = if (measured == null) exact.none { it.left > EPS } else
                exact.sumOf { Units.convert(it.left, it.food.unit, line.unit) ?: 0.0 } < needed - EPS
            val written = mutableListOf<Lot>()
            val whole = mutableListOf<Lot>()
            if (linked && part != null) whole.addAll(exact.filter { match.whole(it.food.name, line, linked = true) })
            if (!linked && short) for (lot in lots) {
                if (lot.left <= EPS || lot in exact) continue
                if (match.asWritten(lot.food.name, line)) written.add(lot)
                else if (counted && match.whole(lot.food.name, line)) whole.add(lot)
            }
            val matches = if (linked) exact else exact + written + whole
            if (measured == null) {
                checks.add("${line.name} has no amount. Check it manually. No stock will be deducted for this line.")
                if (matches.none { it.left > EPS }) missing.add(line.copy(quantity = null))
                continue
            }
            val compatible = matches.filter { Units.convert(1.0, line.unit, it.food.unit) != null }
            val drawn = mutableListOf<Lot>()
            for (lot in compatible) {
                if (needed <= EPS) break
                if (lot.left <= EPS) continue
                val food = lot.food
                if (lot in whole && part != null) {
                    val intact = floor(Units.convert(lot.left, food.unit, line.unit)!! + EPS)
                    val shells = min(ceil(needed - EPS), intact)
                    if (shells <= 0) continue
                    lot.left = (lot.left - Units.convert(shells, line.unit, food.unit)!!).coerceAtLeast(0.0)
                    spares.add(Spare(food.name, part, false, line.unit, shells))
                    if (shells - needed > EPS) spares.add(Spare(food.name, part, true, line.unit, shells - needed))
                    needed = (needed - shells).coerceAtLeast(0.0)
                    drawn.add(lot)
                    continue
                }
                val amount = Units.convert(needed, line.unit, food.unit)!!
                drawn.add(lot)
                if (Units.find(line.unit) != Units.find(food.unit) && abs(amount - lot.left) <= lot.left * 0.02) {
                    lot.left = 0.0
                    needed = 0.0
                    break
                }
                val taken = min(amount, lot.left)
                lot.left -= taken
                needed -= Units.convert(taken, food.unit, line.unit)!!
            }
            val uncertain = matches.filter { it.left > EPS && it !in compatible }
            if (needed > EPS) {
                val rounded = needed.toBigDecimal().round(MathContext(6)).toDouble()
                if (uncertain.isEmpty()) missing.add(line.copy(quantity = rounded))
                else checks.add("${line.name} · Check ${Units.amount(rounded, line.unit)} against the pantry units manually.")
            } else {
                available++
                val skipped = uncertain.firstOrNull { other ->
                    other.food.expires != null && drawn.any { (it.food.expires ?: LocalDate.MAX) > other.food.expires }
                }
                if (skipped != null) checks.add("${skipped.food.name} · An earlier batch expires ${skipped.food.expires}. Its units differ, so later stock will be used.")
            }
        }
        val deductions = lots.filter { it.food.quantity.toDouble() - it.left > EPS }.map { Deduction(it.food, it.left) }
        return CookingPlan(missing, checks, deductions, available)
    }

    companion object { const val EPS = 0.000001 }
}
