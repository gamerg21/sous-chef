package com.georgevina.souschef

import org.json.JSONObject

internal enum class Nutrient(val field: String, val label: String, val off: String, val unit: String = "g") {
    Energy("energyKcal", "Calories", "energy-kcal", "kcal"),
    Protein("proteinG", "Protein", "proteins"),
    Carbs("carbsG", "Carbs", "carbohydrates"),
    Fat("fatG", "Fat", "fat"),
    Sugars("sugarsG", "Sugars", "sugars"),
    Fiber("fiberG", "Fiber", "fiber"),
    Salt("saltG", "Salt", "salt")
}

internal fun String?.labelObject() = this?.let { runCatching { JSONObject(it) }.getOrNull() }
internal fun JSONObject.numberValue(key: String) = opt(key)?.toString()?.replace(',', '.')?.toDoubleOrNull()
    ?.takeIf { it.isFinite() && it >= 0 }

internal typealias Nutrition = Map<Nutrient, Double>

internal fun JSONObject?.nutrients(): Nutrition = buildMap {
    val json = this@nutrients ?: return@buildMap
    for (n in Nutrient.entries) json.numberValue(n.field)?.let { put(n, it) }
}

internal fun Nutrition.asObject() = JSONObject().also { obj -> forEach { (n, value) -> obj.put(n.field, value) } }

// Don't reorder or round-trip other platforms' JSON on a quantity-only save.
internal fun Nutrition.edit(original: String?): String? {
    val label = original.labelObject()
    if (label.nutrients() == this) return original
    val next = label ?: JSONObject()
    for (n in Nutrient.entries) next.put(n.field, get(n))
    return next.takeIf { it.length() > 0 }?.toString()
}

internal fun Food.effectiveNutrition(): Nutrition = nutritionJSON.labelObject().nutrients().ifEmpty {
    foodFactsJSON.labelObject()?.optJSONObject("nutrition").nutrients()
}

internal data class NutritionEstimate(val perServing: Nutrition, val counted: Int,
                                      val approximate: Boolean, val missing: List<String>)

internal fun Recipe.estimate(pantry: List<Food>): NutritionEstimate {
    val batches = pantry.filterNot { it.shopping }.groupBy { normalizeName(it.name) }
    val total = mutableMapOf<Nutrient, Double>()
    val missing = mutableListOf<String>()
    var approximate = false
    for (line in ingredients) {
        val candidates = batches[normalizeName(line.pantryName)]
        val facts = candidates?.asSequence()?.map { it.effectiveNutrition() }?.firstOrNull { it.isNotEmpty() }
        val measure = Units.find(line.unit)
        val factor = if (normalizeName(line.unit) == "mg") 0.001 else
            measure?.takeIf { it.kind == "mass" || it.kind == "volume" }?.factor
        val amount = line.quantity
        val reason = when {
            candidates == null -> "Not in pantry"
            facts == null -> "No nutrition facts"
            amount == null || amount <= 0 -> "No amount"
            factor == null -> "Unit has no weight"
            else -> null
        }
        if (reason != null) {
            missing.add(line.name + " · " + reason)
            continue
        }
        if (measure?.kind == "volume") approximate = true
        val scale = requireNotNull(factor) * requireNotNull(amount) / 100
        for ((n, value) in requireNotNull(facts)) total[n] = (total[n] ?: 0.0) + value * scale
    }
    val divisor = maxOf(1, servings ?: 1)
    return NutritionEstimate(total.mapValues { it.value / divisor }, ingredients.size - missing.size, approximate, missing)
}
