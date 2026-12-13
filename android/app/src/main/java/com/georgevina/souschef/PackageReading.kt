package com.georgevina.souschef

import android.util.JsonToken
import java.math.BigDecimal
import java.math.RoundingMode
import org.json.JSONObject

internal data class PackageReading(
    val name: String, val brand: String = "", val category: String? = null,
    val amount: PackageChoice? = null, val place: Place? = null, val nutrition: Nutrition = emptyMap(),
    val liquid: Boolean = false, val assisted: Boolean = false
) {
    // Label scans belong to this package. Reserve nutritionJSON for explicit
    // edits, since KitchenStore propagates those to every same-name batch.
    fun facts(): String? = if (nutrition.isEmpty()) null else JSONObject()
        .put("source", "package-scan").put("nutritionBasis", if (liquid) "100ml" else "100g")
        .put("nutrition", nutrition.asObject()).toString()
}

internal val JSONObject?.packageScan get() = this?.optString("source") == "package-scan"

private val labelInstructions = """Identify a food package from the printed lines.
Example input: {"1":"Mountain Valley Dairy","2":"Whole milk","3":"Net volume 1 L","4":"Keep refrigerated","5":"Serving size 200 ml","6":"Protein 7 g"}
Example output: {"name":2,"brand":1,"category":"Dairy","net":3,"storage":4,"serving":5,"nutrition":[6]}
Return line numbers for the generic product name and the brand printed above it. If both are on one line, copy only the separate words exactly. If no brand is printed use 0.
Choose category from ${categories.joinToString(", ")}.
Return line numbers only for net contents, storage instructions BEFORE opening, serving size or per 100 g/ml, and nutrient rows. Use 0 for absent lines or [] for missing nutrition. Do not calculate or copy any amounts."""

private val net = Regex("""(?i)\bnet\s*(?:(?:wt|weight|vol(?:ume)?|contents?)\b|(?=[:.]?\s*\d))""")
private val serving = Regex("""(?i)\b(?:serving\s*size|portion\s*size|per\s+100\s*(?:g|ml)\b)""")
private val printedRow = Regex("""(?i)^\s*(calories|energy|protein|(?:total\s+)?(?:carbohydrates?|carbs|fat|sugars?)|(?:dietary\s+)?fib(?:er|re)|salt|sodium)\s*:?\s*(\d{1,5}(?:[.,]\d{1,3})?)\s*(kcal|mg|g)?\s*(?:\d+\s*%)?\s*$""")

private fun readNutrient(row: String): Pair<Nutrient, BigDecimal>? {
    val match = printedRow.matchEntire(row)?.groupValues ?: return null
    val key = match[1].lowercase().substringAfterLast(' ')
    val unit = match[3].lowercase()
    val value = match[2].replace(',', '.').toBigDecimal()
    val nutrient = when (key) {
        "calories", "energy" -> Nutrient.Energy
        "protein" -> Nutrient.Protein
        "carbohydrate", "carbohydrates", "carbs" -> Nutrient.Carbs
        "fat" -> Nutrient.Fat
        "sugar", "sugars" -> Nutrient.Sugars
        "fiber", "fibre" -> Nutrient.Fiber
        "salt", "sodium" -> Nutrient.Salt
        else -> return null
    }
    if (nutrient == Nutrient.Energy) {
        if (unit != "kcal" && !(key == "calories" && unit.isEmpty())) return null
        return nutrient to value
    }
    if (unit !in setOf("g", "mg")) return null
    val grams = if (unit == "mg") value.movePointLeft(3) else value
    return nutrient to if (key == "sodium") grams * BigDecimal("2.5") else grams
}

private fun perHundred(rows: List<String>, size: Double): Nutrition {
    val grouped = rows.mapNotNull(::readNutrient).groupBy({ it.first }, { it.second })
    return buildMap {
        for ((nutrient, values) in grouped) {
            val amount = values.singleOrNull() ?: continue
            val scaled = amount.movePointRight(2).divide(size.toBigDecimal(), 1, RoundingMode.HALF_UP).toDouble()
            if (scaled <= (if (nutrient == Nutrient.Energy) 1000.0 else 100.0)) put(nutrient, scaled)
        }
    }
}

private fun portion(row: String): ProductParser.Measure? {
    if (!serving.containsMatchIn(row)) return null
    return ProductParser.measures(row).singleOrNull { it.unit == "g" || it.unit == "ml" }
}

private fun packageSize(row: String): PackageChoice? {
    if (!net.containsMatchIn(row) || serving.containsMatchIn(row)) return null
    val size = ProductParser.measures(row).firstOrNull()
    if (size != null && size.unit in setOf("g", "kg", "oz", "lb", "ml", "l", "fl oz"))
        return PackageChoice(size.amount, size.unit)
    val count = Regex("""(?i)\b(\d{1,4})\s*(?:ct|count|pieces|each)\b""").find(row)
        ?.groupValues?.get(1)?.toDouble()?.takeIf { it > 0 }
    return count?.let { PackageChoice(it, "each") }
}

private fun String.printedName(lines: List<String>): String {
    val value = trim()
    require(value.length in 1..120 && value.any(Char::isLetter))
    require(lines.any { it.contains(value, ignoreCase = true) })
    return if (value == value.uppercase()) value.labelName().ifEmpty { value } else value
}

internal suspend fun readPackage(text: String, model: DeviceModel?): PackageReading {
    val source = text.trim()
    val rows = source.lines().map(String::trim).filter(String::isNotBlank)
    val amount = rows.mapNotNull(::packageSize).singleOrNull()
    val storage = rows.mapNotNull { ProductParser.storage(it, emptyList()) }.distinct().singleOrNull()
    // Multiple serving bases or panels are ambiguous. Never combine them.
    val header = rows.indices.singleOrNull { serving.containsMatchIn(rows[it]) }
    val basis = header?.let { portion(rows[it]) }
    val panelRows = rows.drop((header ?: rows.size) + 1)
    val values = if (basis != null) perHundred(panelRows, basis.amount) else emptyMap()
    val plain = PackageReading(source.labelName(), amount = amount, place = storage,
        nutrition = values, liquid = basis?.volume == true)
    return model.readPrinted(source, labelInstructions, 384) { printed, input ->
        with(printed) {
            var name = ""
            var brand = ""
            var aisle: String? = null
            var contents = 0
            var conditions = 0
            var size = 0
            var nutrients = emptyList<Int>()
            fun identity(): String {
                val value = if (input.peek() == JsonToken.NUMBER) input.index().takeIf { it > 0 }?.let(::line).orEmpty()
                    else {
                        require(input.peek() == JsonToken.STRING)
                        input.nextString().trim()
                    }
                if (value.isEmpty()) return ""
                require(!net.containsMatchIn(value) && !serving.containsMatchIn(value) &&
                    !printedRow.matches(value) && ProductParser.storage(value, emptyList()) == null)
                return value.printedName(lines)
            }
            input.fields { field ->
                when (field) {
                    "name" -> name = identity()
                    "brand" -> brand = identity()
                    "category" -> {
                        require(input.peek() == JsonToken.STRING)
                        val value = input.nextString().trim()
                        aisle = categories.single { it.equals(value, ignoreCase = true) }
                    }
                    "net" -> contents = input.index()
                    "storage" -> conditions = input.index()
                    "serving" -> size = input.index()
                    "nutrition" -> nutrients = input.indices(40)
                    else -> error("Unexpected label field")
                }
            }
            require(name.isNotBlank() && !name.equals(brand, ignoreCase = true) && aisle != null)
            val pack = if (contents > 0) packageSize(line(contents)) else null
            val location = if (conditions > 0) ProductParser.storage(line(conditions), emptyList()) else null
            // Reconnect adjacent OCR fragments such as "Protein" and "5 g".
            // Only trust rows under the one printed portion heading.
            val panel = if (basis != null && size == requireNotNull(header) + 1) {
                val joined = nutrients.filter { it > size }.zipWithNext().mapNotNull { (a, b) ->
                    if (b == a + 1 && readNutrient(line(a)) == null && readNutrient(line(b)) == null)
                        "${line(a)} ${line(b)}" else null
                }
                perHundred(panelRows + joined, basis.amount)
            } else values
            plain.copy(name = name, brand = brand, category = aisle, assisted = true,
                amount = pack ?: amount, place = location ?: storage, nutrition = panel)
        }
    } ?: plain
}
