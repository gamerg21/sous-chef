package com.georgevina.souschef

import kotlin.math.roundToInt

internal const val MAX_RECIPE_INPUT = 50_000
internal data class ImportedRecipe(
    val draft: Recipe, val image: String? = null, val fallback: Boolean = false,
    val readingText: String? = null, val assisted: Boolean = false
) {
    init {
        // Keep editable text and the saved-state copy small enough for recreation.
        require(RecipeCodec.encode(draft).length <= 65_000)
    }

    val guidance: String get() = buildList {
        if (assisted) add("Organized by Gemini Nano on this device. Check the original amounts and steps.")
        else if (fallback) add("Read from page text. Check the ingredients and steps.")
        if (draft.title.isBlank()) add("Add a title.")
        if (draft.ingredients.isEmpty()) add("Add ingredients.")
        if (draft.steps.isEmpty()) add("Add instructions.")
        if (draft.ingredients.any { it.quantity == null && (it.name + it.note).any(Char::isDigit) })
            add("Check amounts that couldn’t be read.")
        if (draft.ingredients.size == 100 || draft.steps.size == 100)
            add("Review the original for any lines beyond the first 100.")
    }.joinToString(" ")
}

internal object RecipeText {
    private enum class Part { Intro, Ingredients, Steps, Notes, Nutrition }
    internal val ingredients = Regex("""(?i)(?:the\s+)?ingredients?(?:\s+(?:list|for\b.*))?""")
    internal val steps = Regex("""(?i)(?:the\s+)?(?:instructions?|directions?|method|steps?|preparation|how to make(?: it| them)?)""")
    internal val notes = Regex("""(?i)(?:recipe\s+)?(?:notes?|tips|cook'?s notes)""")
    internal val nutrition = Regex("""(?i)(?:nutrition(?:al)?(?:\s+(?:facts|information|info))?|per serving)(?:\s*\(?per serving\)?)?""")
    internal val nutrient = Regex("""(?i)(calories|energy|protein|total carbohydrates|carbohydrates?|carbs|total fat|fat|saturated fat|fiber|fibre|sugars?|sodium|cholesterol)\s*:?\s*(\d{1,8}(?:\.\d+)?)\s*(?:g|mg|kcal|cal)?""")
    internal val dietary = Regex("""(?i)(?:(?:dairy|gluten|grain|nut|egg|soy|sugar|refined[- ]sugar)[- ]free|vegan|vegetarian|paleo|keto|whole30|low[- ]carb)""")
    private val number = Regex("""(?i)^(?:step\s*\d+\s*[:.)-]?|\d+[.)](?=\s))\s*""")
    private val inline = Regex("""\s+(?=\d{1,3}[.)]\s)""")
    internal val meta = Regex("""(?i)^(?:servings?|serves|yield|makes|prep(?:aration)? time|cook(?:ing)? time|total time|active time)\b""")
    private val serves = Regex("""(?i)^(?:servings?|serves|yield|makes)\s*:?\s*(\d+)""")
    private val hour = Regex("""(?i)(\d{1,4}(?:\.\d{1,4})?)\s*(?:h|hr|hrs|hours?)\b""")
    private val minute = Regex("""(?i)(\d{1,5})\s*(?:m|min|mins|minutes?)\b""")
    private val bullet = Regex("""^\s*(?:[-•*·▢☐□✓✔◻]|\[\s?])\s*""")
    private val hint = Regex("""(?i)\b(to taste|as needed|for (serving|garnish|frying|dusting|greasing)|optional)\b""")
    private val servingNote = Regex("""(?i)(for serving|for garnish|to serve|to garnish|garnish)\s*:\s*(.+)""")

    fun parseIngredient(line: String): Ingredient {
        val match = servingNote.matchEntire(line)?.groupValues ?: return IngredientParser.parse(line)
        val item = IngredientParser.parse(match[2])
        return item.copy(note = listOf(match[1].lowercase(), item.note).filter(String::isNotEmpty).joinToString("; "))
    }

    fun instructions(text: String) = text.lines().flatMap { line ->
        line.split(inline).map { it.trim().replaceFirst(number, "").trim() }
    }.filter { it.any(Char::isLetter) }

    internal fun looksMeasured(line: String): Boolean {
        if (line.length > 140 || number.containsMatchIn(line)) return false
        val words = line.count { it == ' ' } + 1
        return words <= 16 && (line.first().isDigit() || line.first() in "¼½¾⅓⅔⅛⅜⅝⅞" ||
            IngredientParser.startsWithMeasure(line)) || words <= 8 && hint.containsMatchIn(line)
    }

    private fun headingPart(heading: String): Part? = when {
        ingredients.matches(heading) -> Part.Ingredients
        steps.matches(heading) -> Part.Steps
        notes.matches(heading) -> Part.Notes
        nutrition.matches(heading) -> Part.Nutrition
        else -> null
    }

    internal fun isHeading(text: String) =
        headingPart(text.trim().replaceFirst(bullet, "").trim().trim('#', '*').trim().removeSuffix(":").trim()) != null

    fun read(text: String, title: String? = null, source: String = ""): Recipe {
        require(text.isNotBlank() && text.length <= MAX_RECIPE_INPUT)
        var section = Part.Intro
        val intro = mutableListOf<String>()
        val items = mutableListOf<Ingredient>()
        val directions = mutableListOf<RecipeStep>()
        val tips = mutableListOf<String>()
        val tags = linkedSetOf<String>()
        var servings: Int? = null
        var total = 0
        var duration = 0
        var calories: Double? = null
        var fat: Double? = null
        var protein: Double? = null
        var carbs: Double? = null
        var sourceURL = source
        for (raw in text.lineSequence()) {
            val line = raw.trim().replaceFirst(bullet, "").trim().trim('#', '*').trim()
            if (line.isEmpty()) continue
            require(line.length <= 8_000)
            if (line.startsWith("https://", true) && line.none(Char::isWhitespace)) {
                if (sourceURL.isBlank()) sourceURL = RecipeWeb.link(line)?.toString().orEmpty()
                continue
            }
            val heading = line.removeSuffix(":").trim()
            val next = headingPart(heading)
            if (next != null) { section = next; continue }
            if (section != Part.Steps) {
                val row = nutrient.matchEntire(line)?.groupValues
                if (row != null) {
                    val value = row[2].toDouble()
                    when (row[1].lowercase()) {
                        "calories", "energy" -> calories = value
                        "protein" -> protein = value
                        "carbs", "carbohydrate", "carbohydrates", "total carbohydrates" -> carbs = value
                        "fat", "total fat" -> fat = value
                    }
                    continue
                }
                val parts = line.split('•', '·', '|', ';').map(String::trim)
                if (parts.any(meta::containsMatchIn)) {
                    for (part in parts) {
                        serves.find(part)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }?.let { servings = it }
                        val time = ((hour.find(part)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0) * 60 +
                            (minute.find(part)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0)).roundToInt()
                        if (time in 1..20_160) {
                            if (part.startsWith("prep", true) || part.startsWith("cook", true)) duration += time
                            else total = time
                        }
                    }
                    continue
                }
            }
            if (section == Part.Intro) {
                val labels = dietary.findAll(line).map { it.value.lowercase() }.toList()
                if (labels.isNotEmpty() && dietary.replace(line, "").none(Char::isLetterOrDigit)) {
                    tags.addAll(labels)
                    continue
                }
                if (looksMeasured(line)) section = Part.Ingredients
            }
            if (section == Part.Ingredients && (number.containsMatchIn(line) ||
                    (line.count { it == ' ' } >= 7 && !looksMeasured(line)))) section = Part.Steps
            when (section) {
                Part.Intro -> intro.add(line)
                Part.Ingredients -> if (items.size < 100 && !(line.endsWith(':') && line.length <= 50))
                    items.add(parseIngredient(line))
                Part.Steps -> directions.addAll(instructions(line).take(100 - directions.size).map { RecipeStep(it) })
                Part.Notes -> tips.add(line)
                Part.Nutrition -> Unit
            }
        }
        return Recipe(title = title ?: intro.firstOrNull().orEmpty(), sourceURL = sourceURL,
            summary = intro.drop(if (title == null) 1 else 0).joinToString(" ").take(2000),
            servings = servings, totalTimeMinutes = (if (total > 0) total else duration).takeIf { it > 0 },
            ingredients = items.filter { it.name.isNotBlank() }, steps = directions, tags = tags.take(10),
            notes = tips.joinToString("\n"), caloriesKcal = calories, proteinGrams = protein, carbsGrams = carbs, fatGrams = fat)
    }
}
