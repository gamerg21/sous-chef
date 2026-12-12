package com.georgevina.souschef

// Normalized image coordinates with Android's top-left origin.
internal data class ScanLine(val text: String, val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val height get() = bottom - top
    val mid get() = (top + bottom) / 2
    fun overlaps(other: ScanLine) = minOf(right, other.right) - maxOf(left, other.left) >
        minOf(right - left, other.right - other.left) * .5f
}

internal object ScannedRecipe {
    private enum class Kind { Unknown, Skip, Title, Tags, Meta, Summary, Food, Step, Nutrient, Note, Ingredients, Method, Notes }
    private val orphan = Regex("""(\d{1,2})[.)]?""")
    private val numbered = Regex("""(?i)^(?:step\s*)?(\d{1,2})[.)]\s+""")
    private val misread = Regex("""^[sSlIOoZzBg][.)]\s+(?=[A-Z])""")
    private val note = Regex("""(?i)^(?:notes?|tips?|cook'?s notes?|variations?|make ahead|storage|to store)\b\s*:""")
    private val space = Regex("""\s+""")

    private fun joinMarkers(input: List<ScanLine>): List<ScanLine> {
        val rows = input.map { it.copy(text = it.text.trim().replace(space, " ")) }
            .filter { it.text.isNotEmpty() }.toMutableList()
        val removed = mutableSetOf<Int>()
        for ((index, line) in rows.withIndex()) {
            val n = orphan.matchEntire(line.text)?.groupValues?.get(1) ?: continue
            val next = rows.indices.filter { i ->
                val other = rows[i]
                i != index && i !in removed && other.left >= (line.left + line.right) / 2 &&
                    other.left - line.right < .1f && line.mid in (other.top - line.height / 2)..other.bottom
            }.minByOrNull { rows[it].left } ?: continue
            rows[next] = rows[next].copy(left = line.left, text = "$n. " + rows[next].text)
            removed.add(index)
        }
        var previous = 0
        return rows.filterIndexed { i, _ -> i !in removed }.map { row ->
            val n = numbered.find(row.text)?.groupValues?.get(1)?.toInt()
            if (n != null) previous = n
            if (previous > 0 && misread.containsMatchIn(row.text))
                row.copy(text = row.text.replaceFirst(misread, "${++previous}. ")) else row
        }
    }

    private fun kind(row: ScanLine): Kind {
        val text = row.text
        val heading = text.removeSuffix(":").trim()
        return when {
            text.all(Char::isDigit) -> Kind.Skip
            RecipeText.ingredients.matches(heading) -> Kind.Ingredients
            RecipeText.steps.matches(heading) -> Kind.Method
            RecipeText.notes.matches(heading) -> Kind.Notes
            RecipeText.nutrition.matches(heading) -> Kind.Skip
            RecipeText.nutrient.matches(text) -> Kind.Nutrient
            RecipeText.meta.containsMatchIn(text) -> Kind.Meta
            RecipeText.dietary.containsMatchIn(text) && RecipeText.dietary.replace(text, "").none(Char::isLetterOrDigit) -> Kind.Tags
            numbered.containsMatchIn(text) -> Kind.Step
            note.containsMatchIn(text) -> Kind.Note
            row.mid !in 0.06f..0.94f && text == text.uppercase() -> Kind.Skip
            RecipeText.looksMeasured(text) -> Kind.Food
            else -> Kind.Unknown
        }
    }

    fun arrange(lines: List<ScanLine>, firstPage: Boolean, original: String): String {
        if (lines.size !in 1..500) return original
        val rows = joinMarkers(lines)
        if (rows.isEmpty()) return original
        val kinds = rows.map(::kind).toMutableList()
        val median = rows.map { it.height }.sorted()[rows.size / 2]
        if (firstPage) {
            val title = rows.indices.filter { i ->
                kinds[i] in setOf(Kind.Unknown, Kind.Food) && rows[i].text.any(Char::isLetter) &&
                    rows[i].height >= median * 1.4f && rows[i].text.count { it == ' ' } < 15
            }.maxByOrNull { rows[it].height } ?: rows.indices.firstOrNull {
                kinds[it] == Kind.Unknown && rows[it].mid < .32f && rows[it].text.length < 90 &&
                    rows.indices.any { j -> kinds[j] == Kind.Ingredients && rows[j].mid > rows[it].mid }
            }
            if (title != null) kinds[title] = Kind.Title
        }
        val neighbours = rows.map { row ->
            val column = rows.indices.filter { rows[it].overlaps(row) }
            column.filter { rows[it].mid < row.mid }.maxByOrNull { rows[it].mid } to
                column.filter { rows[it].mid > row.mid }.minByOrNull { rows[it].mid }
        }
        // Propagate short names along the ingredient column. Stop at a heading.
        do {
            var changed = false
            for (i in rows.indices) {
                if (kinds[i] != Kind.Unknown || rows[i].text.count { it == ' ' } >= 14) continue
                val (above, below) = neighbours[i]
                val before = above?.let { kinds[it] }
                if (before == Kind.Ingredients || before == Kind.Food ||
                    (before != Kind.Method && before != Kind.Step && below?.let { kinds[it] } == Kind.Food)) {
                    kinds[i] = Kind.Food
                    changed = true
                }
            }
        } while (changed)
        val method = rows.indices.filter { kinds[it] == Kind.Method || kinds[it] == Kind.Step }
        for (i in rows.indices) if (kinds[i] == Kind.Unknown) {
            val row = rows[i]
            fun follows(other: Int) = rows[other].top < row.mid && rows[other].overlaps(row)
            kinds[i] = when {
                rows.indices.any { kinds[it] == Kind.Notes && follows(it) } -> Kind.Note
                method.any(::follows) -> Kind.Step
                method.isNotEmpty() && method.all { row.mid < rows[it].top } -> Kind.Summary
                method.isNotEmpty() -> Kind.Note
                rows.indices.any { kinds[it] == Kind.Food && rows[it].overlaps(row) && rows[it].mid > row.mid } -> Kind.Summary
                else -> Kind.Step
            }
        }
        fun section(kind: Kind): List<String> {
            val result = mutableListOf<String>()
            var last: ScanLine? = null
            for (i in rows.indices) if (kinds[i] == kind) {
                val row = rows[i]
                val prior = last
                val continued = prior != null && row.overlaps(prior) && row.top - prior.bottom < prior.height &&
                    row.mid > prior.mid && !numbered.containsMatchIn(row.text) &&
                    (prior.text.endsWith('-') || (row.text.first().isLowerCase() &&
                        (kind == Kind.Step && prior.text.last() !in ".!?" || kind == Kind.Food && row.left > prior.left + .018f)))
                if (continued) {
                    val prev = result.removeAt(result.lastIndex)
                    result.add(prev + (if (prev.endsWith('-')) "" else " ") + row.text)
                } else result.add(row.text)
                last = row
            }
            return result
        }
        val sorted = buildList {
            for (kind in listOf(Kind.Title, Kind.Tags, Kind.Meta, Kind.Summary)) addAll(section(kind))
            for ((kind, name) in listOf(Kind.Food to "Ingredients", Kind.Step to "Instructions",
                    Kind.Nutrient to "Nutrition per serving", Kind.Note to "Notes")) {
                val content = section(kind)
                if (content.isNotEmpty()) { add(name); addAll(content) }
            }
        }.joinToString("\n")
        return if (sorted.count(Char::isLetter) < original.count(Char::isLetter) * .7) original else sorted
    }
}
