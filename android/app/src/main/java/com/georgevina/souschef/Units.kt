package com.georgevina.souschef

import java.math.BigDecimal
import java.math.MathContext
import java.text.NumberFormat
import kotlin.math.abs
import kotlin.math.floor

internal object Units {
    data class Measure(val label: String, val kind: String, val factor: Double?, val labels: List<String>)

    // Match the offline iOS unit catalog, including aliases and base factors.
    val catalog = listOf(
        Measure("each", "count", null, listOf("each", "ea", "count", "piece", "pieces", "pc", "unit")),
        Measure("clove", "count", null, listOf("clove", "cloves")),
        Measure("slice", "count", null, listOf("slice", "slices")),
        Measure("bunch", "count", null, listOf("bunch", "bunches")),
        Measure("sprig", "count", null, listOf("sprig", "sprigs")),
        Measure("stick", "count", null, listOf("stick", "sticks")),
        Measure("tsp", "volume", 4.92892, listOf("teaspoon", "tsp", "tsp.", "ts", "teaspoons", "tea spoon")),
        Measure("tbsp", "volume", 14.7868, listOf("tablespoon", "tbsp", "tbsp.", "T", "tablespoons", "tbl")),
        Measure("cup", "volume", 236.588, listOf("cup", "c", "cups")),
        Measure("fl oz", "volume", 29.5735, listOf("fluid-ounce", "fluid ounce", "fl oz", "floz", "fl", "fluid ounces")),
        Measure("pt", "volume", 473.176, listOf("pint", "pt", "pints")),
        Measure("qt", "volume", 946.353, listOf("quart", "qt", "quarts")),
        Measure("gal", "volume", 3785.41, listOf("gallon", "gal", "gallons")),
        Measure("ml", "volume", 1.0, listOf("milliliter", "ml", "mL", "millilitre", "milliliters", "millilitres")),
        Measure("l", "volume", 1000.0, listOf("liter", "l", "L", "litre", "liters", "litres")),
        Measure("g", "mass", 1.0, listOf("gram", "g", "grams", "gr")),
        Measure("kg", "mass", 1000.0, listOf("kilogram", "kg", "kilograms", "kilo", "kilos")),
        Measure("oz", "mass", 28.3495, listOf("ounce", "oz", "oz.", "ounces")),
        Measure("lb", "mass", 453.592, listOf("pound", "lb", "lbs", "#", "pounds", "lb.")),
        Measure("°F", "temperature", null, listOf("fahrenheit", "Fahrenheit", "°F", "F", "degrees F", "deg F")),
        Measure("°C", "temperature", null, listOf("celsius", "Celsius", "°C", "C", "degrees C", "deg C")),
        Measure("sec", "time", 1.0, listOf("second", "sec", "seconds", "s")),
        Measure("min", "time", 60.0, listOf("minute", "min", "minutes", "mins")),
        Measure("hr", "time", 3600.0, listOf("hour", "hr", "hours", "hrs", "h")),
        Measure("can", "package", null, listOf("can", "cans")),
        Measure("jar", "package", null, listOf("jar", "jars")),
        Measure("bottle", "package", null, listOf("bottle", "bottles")),
        Measure("box", "package", null, listOf("box", "boxes")),
        Measure("bag", "package", null, listOf("bag", "bags")),
        Measure("pkg", "package", null, listOf("package", "pkg", "packages", "pack", "packet")),
        Measure("to taste", "qualitative", null, listOf("to-taste", "to taste", "taste")),
        Measure("as needed", "qualitative", null, listOf("as-needed", "as needed", "needed")),
        Measure("for garnish", "qualitative", null, listOf("for-garnish", "for garnish", "garnish")),
        Measure("optional", "qualitative", null, listOf("optional")),
    )
    val pickerGroups = listOf("Count" to "count", "Weight" to "mass", "Volume" to "volume",
        "Packages" to "package", "Other" to "qualitative").map { (title, kind) ->
        title to catalog.filter { it.kind == kind }
    }

    private fun key(value: String) = normalizeName(value)
    private val byName = buildMap { catalog.forEach { unit -> unit.labels.forEach { put(key(it), unit) } } }
    fun find(label: String) = byName[key(label)]
    fun convert(amount: Double, from: String, to: String): Double? {
        if (key(from) == key(to)) return amount
        val source = find(from) ?: return null
        val target = find(to) ?: return null
        if (source == target) return amount
        if (source.kind != target.kind || source.factor == null || target.factor == null) return null
        return amount * source.factor / target.factor
    }

    private val vulgar = mapOf('¼' to "1/4", '½' to "1/2", '¾' to "3/4", '⅓' to "1/3",
        '⅔' to "2/3", '⅛' to "1/8", '⅜' to "3/8", '⅝' to "5/8", '⅞' to "7/8",
        '⅙' to "1/6", '⅚' to "5/6", '⅕' to "1/5")
    fun expand(text: String) = buildString {
        text.forEach { ch ->
            val f = vulgar[ch]
            if (f == null) append(if (ch == '⁄') '/' else ch) else append(" $f")
        }
    }.trim().replace(Regex("""\s+"""), " ")

    private val decimal = Regex("""\d*\.?\d+""")
    private val fraction = Regex("""(?:(\d+) )?(\d+)\s*/\s*(\d+)""")
    fun parse(text: String): BigDecimal? {
        val clean = expand(text).replace(',', '.')
        if (decimal.matches(clean)) return clean.toBigDecimalOrNull()
        val (whole, top, bottom) = fraction.matchEntire(clean)?.destructured ?: return null
        val denominator = bottom.toBigDecimal()
        if (denominator.signum() == 0) return null
        return (whole.toBigDecimalOrNull() ?: BigDecimal.ZERO) +
            top.toBigDecimal().divide(denominator, MathContext.DECIMAL64)
    }

    fun format(value: Double): String {
        val whole = floor(value)
        val fraction = value - whole
        if (fraction > 0.001) for ((symbol, ratio) in vulgar) {
            if (abs(parse(ratio)!!.toDouble() - fraction) < 0.01) {
                return (if (whole > 0) whole.toLong().toString() else "") + symbol
            }
        }
        return NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 }.format(value)
    }

    fun amount(quantity: Double?, unit: String): String = when {
        quantity == null -> unit
        unit.isBlank() || unit == "each" -> format(quantity)
        else -> "${format(quantity)} $unit"
    }
}

internal object IngredientParser {
    private const val unitPattern = """fl\.?\s*oz|fluid ounces?|tablespoons?|teaspoons?|tbsps?|tbs|tsps?|milliliters?|millilitres?|liters?|litres?|kilograms?|grams?|ounces?|pounds?|lbs?|cups?|quarts?|qts?|pints?|pts?|gallons?|gal|ml|cl|dl|kg|mg|oz|g|l|each|count|cloves?|slices?|cans?|tins?|jars?|bottles?|packages?|packets?|pkgs?|boxes|box|bags?|sticks?|pinch(?:es)?|dash(?:es)?|sprigs?|bunch(?:es)?|heads?|stalks?|handfuls?|pieces?|pcs?|drops?|leaves|leaf|fillets?|sheets?|envelopes?"""
    private const val number = """\d+\s+\d+\s*/\s*\d+|\d+\s*/\s*\d+|\d+(?:[.,]\d+)?"""
    private val range = Regex("""^($number)\s*(?:-|–|—|to|or)\s*($number)\s+(.+)$""", RegexOption.IGNORE_CASE)
    private val measured = Regex("""^($number)\s+(.+)$""")
    private val measuredWords = Regex("""(?i)^(?:(?:a|an|one|two|three|half)\s+(?:$unitPattern|large|medium|small|few|couple)|pinch|dash|handful|sprig)\b""")
    fun startsWithMeasure(line: String) = measuredWords.containsMatchIn(line)
    private val unitPrefix = Regex("""^($unitPattern)\.?(?:\s+of)?(?:\s+|$)(.*)$""", RegexOption.IGNORE_CASE)
    private val attached = Regex("""^(\d+(?:[.,]\d+)?)($unitPattern)\b\.?\s*""", RegexOption.IGNORE_CASE)
    private val prep = Regex("""\b(diced|chopped|minced|sliced|softened|melted|divided|to taste|peeled|room temperature|optional|drained|rinsed|beaten|grated|shredded|crushed|cut|halved|quartered|thinly|finely|roughly|coarsely|packed|sifted|cubed|cooked|uncooked|trimmed|skin[- ]on|skinless|bone[- ]in|boneless|seeded|cored|julienned|torn|zested|juiced|toasted|warmed|cold|chilled|thawed|at room|plus more|or more|for serving|for garnish|to serve|serving|about|such as|like)\b""", RegexOption.IGNORE_CASE)
    private val size = Regex("""^(extra[-\s]large|large|medium|small|jumbo)\s+(.+)$""", RegexOption.IGNORE_CASE)
    private val paren = Regex("""^\(([^)]*)\)\s*(.*)$""")
    private val suffix = Regex("""^(.+?)\s*\(([^()]*)\)$""")

    private val bullet = Regex("""^\s*(?:[-•*·▢☐□✓✔◻]|\[\s?])\s*""")
    private val whitespace = Regex("""[\s\p{Z}]+""")
    private val serving = Regex("""(?i)^(for serving|for garnish|to serve|to garnish|garnish)\s*:\s*(.+)$""")
    private val ofPrefix = Regex("""(?i)^of\s+""")

    private fun clean(line: String) = line.replace(whitespace, " ").replaceFirst(bullet, "").trim()
    private fun List<String>.note() = map(String::trim).filter(String::isNotEmpty).joinToString("; ")

    fun parse(line: String): Ingredient {
        var original = clean(line)
        val prefixes = mutableListOf<String>()
        repeat(8) {
            val match = serving.matchEntire(original)?.groupValues ?: return parseAmount(original, prefixes)
            prefixes.add(match[1].lowercase())
            original = clean(match[2])
        }
        return parseAmount(original, prefixes)
    }

    private fun parseAmount(original: String, prefixes: List<String>): Ingredient {
        val text = Units.expand(original)
            .replace(Regex("""(?i)^(a|an|one)\s+(?=[a-z])"""), "1 ")
            .replace(Regex("""(?i)^half\s+(?:an?\s+)?"""), "1/2 ")
            .replace(Regex("""(?i)^(pinch|dash|handful|sprig)\b"""), "1 $1")
            .replace(Regex("""(?i)^(\d+)\s+(?:and|&|\+)\s+(\d+\s*/\s*\d+)"""), "$1 $2")
            .replace(Regex("""^(\d+)\("""), "$1 (")
            .replace(attached, "$1 $2 ").trim()
        val ranged = range.matchEntire(text)?.groupValues
        val single = measured.matchEntire(text)?.groupValues
        val quantity = if (ranged != null) null else single?.get(1)?.let(Units::parse)
            ?.toDouble()?.takeIf { it.isFinite() && it > 0 }
        if (quantity == null && ranged == null) return unmeasured(original, prefixes)

        val notes = mutableListOf<String>()
        var name = ranged?.get(3) ?: requireNotNull(single)[2]
        fun leadingNotes() {
            repeat(4) {
                val parts = paren.matchEntire(name)?.groupValues ?: return
                notes.add(parts[1])
                name = parts[2]
            }
        }
        leadingNotes()
        var unit = ""
        unitPrefix.matchEntire(name)?.groupValues?.let {
            unit = it[1].lowercase().trim('.')
            name = it[2]
            leadingNotes()
        }
        if (name.isBlank()) return Ingredient(original, note = prefixes.note())
        val raw = name
        name = name.replaceFirst(ofPrefix, "").replace('*', ' ').replace(whitespace, " ").trim()
        suffix.matchEntire(name)?.groupValues?.let {
            name = it[1]
            notes.add(it[2])
        }
        name = splitPreparation(name, notes)
        size.matchEntire(name)?.groupValues?.let {
            notes.add(0, it[1].lowercase())
            name = it[2]
        }
        if (ranged != null) {
            notes.add(0, "${ranged[1]}–${ranged[2]} $unit".trim())
            unit = ""
        } else if (unit.isEmpty()) unit = "each"
        return Ingredient(name.ifBlank { raw }, quantity, unit, (prefixes + notes).note())
    }

    private fun splitPreparation(name: String, notes: MutableList<String>): String {
        if (name.indexOf(',') <= 0 || !prep.containsMatchIn(name.substringAfter(','))) return name
        notes.add(name.substringAfter(','))
        return name.substringBefore(',').trim()
    }

    private fun unmeasured(original: String, prefixes: List<String>): Ingredient {
        // Embedded numbers can identify the product. Keep the whole label in that case.
        if (original.any(Char::isDigit)) return Ingredient(original, note = prefixes.note())
        var name = original
        val trailing = mutableListOf<String>()
        for (i in 0 until 8) {
            val match = suffix.matchEntire(name)?.groupValues ?: break
            name = match[1]
            trailing.add(match[2])
        }
        val notes = prefixes.toMutableList()
        name = splitPreparation(name, notes)
        return Ingredient(name, note = (notes + trailing.asReversed()).note())
    }
}
