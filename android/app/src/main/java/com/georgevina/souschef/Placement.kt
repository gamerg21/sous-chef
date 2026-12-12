package com.georgevina.souschef

import android.content.res.AssetManager
import java.text.Normalizer
import org.json.JSONObject

internal fun words(text: String) = Normalizer.normalize(text, Normalizer.Form.NFD)
    .replace(Regex("\\p{M}+"), "").lowercase().replace("&", " and ")
    .split(Regex("[^\\p{L}\\p{N}%]+")).filter(String::isNotEmpty)

internal fun stem(word: String): String {
    var s = if (word.length > 3 && !word.endsWith("ss")) word.removeSuffix("s") else word
    if (s.length > 4) s = s.removeSuffix("e")
    return if (s.length > 3 && s.endsWith("y")) s.dropLast(1) + "i" else s
}

// Same vocabulary and precedence as src/lib/storage-placement.ts.
class Placement(assets: AssetManager) {
    private data class Term(val place: Place, val parts: List<String>, val exact: Boolean)
    private val modifiers: List<Term>
    private val foods: List<Term>

    init {
        val rules = JSONObject(assets.open("food-storage.json").bufferedReader().use { it.readText() })
        modifiers = terms(rules.getJSONObject("modifiers"))
        foods = terms(rules.getJSONObject("foods"))
    }

    private fun terms(group: JSONObject) = buildList {
        for (place in listOf(Place.Freezer, Place.Fridge, Place.Pantry)) {
            val entries = group.getJSONArray(place.name.lowercase())
            for (i in 0 until entries.length()) {
                val raw = entries.getString(i)
                val parts = words(raw)
                val exact = raw.startsWith("=")
                add(Term(place, if (exact) parts else parts.map(::stem), exact))
            }
        }
    }

    fun suggest(name: String, category: String = ""): Place? {
        val parts = words(name)
        if (parts == listOf("ice")) return Place.Freezer
        val stems = parts.map(::stem)
        fun matches(term: Term, end: Int): Boolean {
            val input = if (term.exact) parts else stems
            val start = end - term.parts.size
            return start >= 0 && term.parts.indices.all { term.parts[it] == input[start + it] }
        }
        modifiers.firstOrNull { term -> (1..parts.size).any { matches(term, it) } }?.let { return it.place }
        fun best(limit: Int): Place? {
            for (end in limit downTo 1) {
                foods.asSequence().filter { matches(it, end) }
                    .maxWithOrNull(compareBy<Term> { it.parts.size }.thenBy { it.exact })
                    ?.let { return it.place }
            }
            return null
        }
        val cut = parts.indexOfFirst { it in listOf("with", "in", "for", "from") }
        return best(cut) ?: best(parts.size) ?: when (normalizeName(category)) {
            "dairy", "meat & seafood", "produce" -> Place.Fridge
            "frozen" -> Place.Freezer
            "pantry", "bakery", "canned goods", "grains & rice", "pasta & noodles",
            "spices & seasonings", "condiments & sauces", "snacks" -> Place.Pantry
            else -> null
        }
    }
}
