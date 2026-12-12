package com.georgevina.souschef

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal fun JSONObject.labelText(key: String) = (opt(key) as? String)?.trim()
    ?.replace(Regex("""\s+"""), " ")?.takeIf { it.isNotEmpty() }
internal fun JSONObject.tags(key: String): List<String> {
    val array = optJSONArray(key) ?: return emptyList()
    return (0 until minOf(array.length(), 256)).mapNotNull { array.opt(it) as? String }
}
internal fun labelWords(tag: String) = tag.lowercase().replace(Regex("^[a-z]{2}:"), "")
    .replace('-', ' ').replace('_', ' ')

internal data class PackageChoice(val amount: Double, val unit: String)
internal data class Product(val name: String, val category: String?, val facts: JSONObject)

internal fun JSONObject.packageChoices(): List<PackageChoice> {
    val p = optJSONObject("packaging") ?: return emptyList()
    val count = p.optInt("count", 0)
    val container = p.labelText("container") ?: "each"
    return buildList {
        if (count > 1) add(PackageChoice(count.toDouble(), container))
        val unit = p.labelText("unit")
        val amount = p.numberValue("amount")
        if (unit != null && amount != null && amount > 0) add(PackageChoice(amount, unit))
        if (count <= 1 && container != "each") add(PackageChoice(1.0, container))
    }.distinctBy { it.unit }
}

internal fun JSONObject.badges(): List<String> {
    val labels = tags("labelsTags")
    val analysis = tags("ingredientsAnalysisTags")
    val all = labels + analysis
    return buildList {
        if ("en:vegan" in all) add("Vegan") else if ("en:vegetarian" in all) add("Vegetarian")
        for ((keys, label) in ProductRules.badges) if (keys.any { it in labels }) add(label)
        if ("en:palm-oil-free" in analysis) add("Palm oil free")
    }
}

internal object ProductParser {
    private fun tidy(n: Double): Double {
        val factor = if (n >= 100) 1.0 else if (n >= 10) 10.0 else 100.0
        return (n * factor).roundToLong() / factor
    }

    internal data class Measure(val amount: Double, val unit: String, val base: Double, val volume: Boolean)

    private fun measure(raw: String, spelling: String): Measure? {
        val amount = (if (raw.matches(Regex("""\d{1,3},\d{3}"""))) raw.replace(",", "") else raw.replace(',', '.'))
            .toDoubleOrNull()?.takeIf { it > 0 && it.isFinite() && it < 1e9 } ?: return null
        val label = spelling.lowercase().removeSuffix(".")
        if (label == "cl" || label == "dl") {
            val ml = amount * if (label == "cl") 10 else 100
            return Measure(tidy(ml), "ml", ml, true)
        }
        val canonical = when {
            label.startsWith("fl") -> "fl oz"
            label.startsWith("gramm") -> "g"
            else -> label
        }
        val unit = Units.find(canonical) ?: return null
        return Measure(amount, unit.label, amount * (unit.factor ?: return null), unit.kind == "volume")
    }

    fun measures(label: String) = ProductRules.measurePattern.findAll(label).mapNotNull {
        measure(it.groupValues[1], it.groupValues[2])
    }.toList()

    private fun container(raw: String?): String? {
        val tag = labelWords(raw ?: return null)
        if (ProductRules.components.containsMatchIn(tag)) return null
        return ProductRules.containers.firstOrNull { it.first.containsMatchIn(tag) }?.second
    }

    private fun close(a: Double, b: Double, tolerance: Double = 0.06) = abs(a - b) <= maxOf(a, b) * tolerance
    private val before = Regex("""(\d+)\s*[x×*]\s*""" + ProductRules.measurePattern.pattern, RegexOption.IGNORE_CASE)
    private val after = Regex(ProductRules.measurePattern.pattern + """\s*[x×*]\s*(\d+)\b""", RegexOption.IGNORE_CASE)
    private val counted = Regex("""(?:^|\s)(\d+)\s*(?:-\s*)?(pack|pk|ct|count|[a-z]+s)\b""", RegexOption.IGNORE_CASE)

    fun packaging(product: JSONObject): JSONObject? {
        val label = product.labelText("quantity")?.take(500)
        val printed = measures(label.orEmpty())
        val net = product.numberValue("product_quantity")?.takeIf { it > 0 && it < 1e6 }
        val netUnit = product.labelText("product_quantity_unit")?.lowercase()?.takeIf { it in listOf("ml", "g") }
            ?: printed.firstOrNull()?.let { if (it.volume) "ml" else "g" }
        fun fix(m: Measure) = if (m.unit == "oz" && netUnit == "ml")
            Measure(m.amount, "fl oz", m.amount * 29.5735, true) else m

        var count: Int? = null
        var shape: String? = null
        var each: Measure? = null
        if (label != null) {
            val prefix = before.find(label)?.groupValues
            val suffix = after.find(label)?.groupValues
            val group = counted.find(label)?.groupValues
            if (prefix != null) {
                count = prefix[1].toIntOrNull()?.takeIf { it >= 2 }
                each = measure(prefix[2], prefix[3])?.let(::fix)
            } else if (suffix != null) {
                count = suffix[3].toIntOrNull()?.takeIf { it >= 2 }
                each = measure(suffix[1], suffix[2])?.let(::fix)
            } else if (group != null && !ProductRules.measurePattern.matches("1 " + group[2])) {
                count = group[1].toIntOrNull()?.takeIf { it >= 2 }
                shape = container(group[2])
            }
        }
        val chosen = when {
            count != null && each != null -> each.copy(amount = tidy(count * each.amount), base = count * each.base)
            else -> printed.map(::fix).firstOrNull { net == null || close(it.base, net) }
        } ?: if (net != null && netUnit != null) {
            val unit = if (net < 1000) netUnit else if (netUnit == "g") "kg" else "l"
            Measure(if (net < 1000) net else net / 1000, unit, net, netUnit == "ml")
        } else null
        val total = net ?: chosen?.base
        val per = product.numberValue("serving_quantity")
        val servingWord = Regex("""^1\s+([a-z]+)""", RegexOption.IGNORE_CASE)
            .find(product.labelText("serving_size").orEmpty())?.groupValues?.get(1)
        val servingShape = container(servingWord)
        if (count == null && servingShape != null && total != null && per != null && per > 0) {
            val ratio = total / per
            val whole = ratio.roundToInt()
            if (whole in 1..100 && close(ratio, whole.toDouble(), 0.04)) {
                shape = servingShape
                if (whole >= 2) count = whole
            }
        }
        val entries = product.optJSONArray("packagings")
        for (i in 0 until (entries?.length() ?: 0)) {
            val entry = entries?.optJSONObject(i) ?: continue
            val kind = container(entry.labelText("shape")) ?: continue
            val units = entry.numberValue("number_of_units") ?: 1.0
            val m = measures(entry.labelText("quantity_per_unit").orEmpty().take(500)).firstOrNull()
            if (m != null && total != null && !close(units * m.base, total, 0.1)) continue
            if (shape == null) shape = kind
            if (count == null && units >= 2 && m != null) count = units.toInt()
            break
        }
        if (chosen == null && count == null && label == null) return null
        return JSONObject().put("text", label).put("count", count)
            .put("container", shape ?: count?.let { "each" })
            .put("amount", chosen?.let { tidy(it.amount) }).put("unit", chosen?.unit)
            .put("netQuantity", total?.let(::tidy)).put("netUnit", total?.let { netUnit ?: "g" }).apply {
                if (count != null && chosen != null) {
                    put("eachAmount", tidy(chosen.amount / count))
                    put("eachUnit", chosen.unit)
                }
            }
    }

    private fun serving(product: JSONObject, pack: JSONObject?): JSONObject? {
        val label = product.labelText("serving_size")?.take(500)
        val measures = measures(label.orEmpty())
        val metric = measures.firstOrNull { it.unit == "g" || it.unit == "ml" }
        val quantity = product.numberValue("serving_quantity")
        val amount = (metric?.amount ?: quantity ?: measures.firstOrNull()?.base)?.takeIf { it > 0 }
        if (label == null && amount == null) return null
        val unit = metric?.unit ?: if (quantity != null) {
            if (product.labelText("serving_quantity_unit")?.lowercase() == "ml") "ml" else "g"
        } else if (measures.firstOrNull()?.volume == true) "ml" else "g"
        return JSONObject().put("text", label).apply {
            if (amount != null) {
                put("amount", tidy(amount))
                put("unit", unit)
                val ratio = pack?.numberValue("netQuantity")?.div(amount)
                if (ratio != null && ratio in 0.75..1000.0)
                    put("perPackage", maxOf(1.0, (ratio * 2).roundToInt() / 2.0))
            }
        }
    }

    fun storage(text: String?, categories: List<String>): Place? = with(ProductRules) {
        val tags = categories.map(::labelWords)
        val conditions = text.orEmpty().lowercase()
        val sealed = conditions.split('.', ';', ',', '\n')
            .filterNot { Regex("""\bopen|\bouvert|\bouverture""").containsMatchIn(it) }.joinToString(". ")
        when {
            freezerText.containsMatchIn(conditions) || tags.any { Regex("""\bfrozen\b|\bsurgel|\bcongel""").containsMatchIn(it) } -> Place.Freezer
            notFridgeText.containsMatchIn(conditions) -> Place.Pantry
            fridgeText.containsMatchIn(sealed) -> Place.Fridge
            pantryText.containsMatchIn(sealed) || tags.any(shelfTags::containsMatchIn) -> Place.Pantry
            tags.any(fridgeTags::containsMatchIn) -> Place.Fridge
            else -> null
        }
    }

    fun category(tags: List<String>): String? {
        val words = tags.map(::labelWords)
        if (words.any { Regex("""\bfrozen\b""").containsMatchIn(it) }) return "Frozen"
        for (tag in words.asReversed().filterNot(ProductRules.umbrellaTags::matches) + words) {
            ProductRules.categoryRules.firstOrNull { it.first.containsMatchIn(tag) }?.let { return it.second }
        }
        return if (tags.isEmpty()) null else "Other"
    }

    private fun read(source: JSONObject?, suffix: String): Nutrition = buildMap {
        fun value(key: String) = source?.numberValue(key + suffix)
        for (n in Nutrient.entries) {
            val amount = value(n.off) ?: when (n) {
                Nutrient.Energy -> (value("energy-kj") ?: value("energy"))?.div(4.184)
                Nutrient.Salt -> value("sodium")?.times(2.5)
                else -> null
            }
            if (amount != null && amount.isFinite()) put(n, amount)
        }
    }

    private fun Nutrition.rounded(): JSONObject? = takeIf { it.isNotEmpty() }
        ?.mapValues { (it.value * 10).roundToLong() / 10.0 }?.asObject()

    private fun cleanName(raw: String): String {
        val suffix = Regex("""\s*[-–,]?\s*""" + ProductRules.measurePattern.pattern + """\s*$""", RegexOption.IGNORE_CASE)
        val name = raw.replace(suffix, "").trim().ifEmpty { raw }
        return if (name.length > 3 && name == name.uppercase()) name.lowercase().split(' ')
            .joinToString(" ") { it.replaceFirstChar(Char::uppercase) } else name
    }

    fun parse(product: JSONObject): Product? {
        fun text(vararg fields: String) = fields.firstNotNullOfOrNull(product::labelText)
        val name = text("product_name", "product_name_en", "generic_name_en", "generic_name", "abbreviated_product_name")
            ?: return null
        var pack = packaging(product)
        var portion = serving(product, pack)
        val net = pack?.numberValue("netQuantity")
        if (net != null && (portion?.numberValue("amount") ?: 0.0) > net * 1.34) {
            for (key in listOf("amount", "unit", "netQuantity", "netUnit", "eachAmount", "eachUnit")) pack?.remove(key)
            portion = serving(product, pack)
        }
        val source = product.optJSONObject("nutriments")
        var per100 = read(source, "_100g")
        var perServing = read(source, "_serving")
        portion?.numberValue("amount")?.takeIf { it > 0 }?.let { size ->
            if (per100.isEmpty()) per100 = perServing.mapValues { it.value * 100 / size }
            if (perServing.isEmpty()) perServing = per100.mapValues { it.value * size / 100 }
        }
        val conditions = text("conservation_conditions_en", "conservation_conditions")
        val categories = product.tags("categories_tags")
        val place = storage(conditions, categories) ?: Place.Pantry.takeIf { categories.isNotEmpty() }
        val liquid = text("nutrition_data_per") == "100ml" || pack?.labelText("netUnit") == "ml"
        fun grade(vararg keys: String) = text(*keys)?.lowercase()?.takeIf { it.matches(Regex("[a-e]")) }
        val facts = JSONObject().apply {
            put("brand", text("brands"))
            put("genericName", text("generic_name_en", "generic_name"))
            put("ingredientsText", text("ingredients_text_en", "ingredients_text")?.take(10000))
            put("nutriscoreGrade", grade("nutriscore_grade"))
            put("novaGroup", product.numberValue("nova_group")?.toInt()?.takeIf { it in 1..4 })
            put("ecoscoreGrade", grade("ecoscore_grade", "environmental_score_grade"))
            put("packaging", pack)
            put("serving", portion)
            put("storageText", conditions)
            put("storage", place?.name?.lowercase())
            put("nutrition", per100.rounded())
            put("nutritionPerServing", perServing.rounded())
            if (per100.isNotEmpty()) put("nutritionBasis", if (liquid) "100ml" else "100g")
            for ((key, remote) in mapOf("categoriesTags" to "categories_tags", "allergensTags" to "allergens_tags",
                "labelsTags" to "labels_tags", "tracesTags" to "traces_tags", "ingredientsAnalysisTags" to "ingredients_analysis_tags")) {
                val list = product.tags(remote)
                if (list.isNotEmpty()) put(key, JSONArray(list))
            }
            for ((key, remote) in mapOf("imageFrontUrl" to "image_front_url", "imageFrontSmallUrl" to "image_front_small_url",
                "imageNutritionUrl" to "image_nutrition_url", "imageIngredientsUrl" to "image_ingredients_url")) {
                put(key, text(remote)?.takeIf { it.startsWith("https://") })
            }
        }
        require(facts.toString().toByteArray().size <= 100_000)
        return Product(cleanName(name.take(160)), category(categories), facts)
    }
}
