package com.georgevina.souschef

import android.content.res.AssetManager
import org.json.JSONArray
import org.json.JSONObject

private val spaces = Regex("""\s+""")
internal fun normalizeName(value: String) = value.trim().lowercase().replace(spaces, " ")
internal fun stems(text: String) = words(text).map(::stem)
private fun JSONArray.strings() = List(length()) { getString(it) }
private fun List<String>.phrase() = joinToString(" ")

// Longest phrases win. Run the shared vocabulary locally, including when offline.
private class Phrases(entries: List<Pair<List<String>, List<String>>>) {
    private val byFirst = entries.filter { it.first.isNotEmpty() }
        .sortedByDescending { it.first.size }.groupBy { it.first.first() }
    fun at(input: List<String>, index: Int) = byFirst[input[index]]?.firstOrNull { (parts, _) ->
        index + parts.size <= input.size && parts.indices.all { input[index + it] == parts[it] }
    }
    fun apply(input: List<String>, found: Boolean = false) = buildList {
        var i = 0
        while (i < input.size) {
            val match = at(input, i)
            if (match == null) {
                if (!found) add(input[i])
                i++
            } else {
                if (found) add(match.first.phrase()) else addAll(match.second)
                i += match.first.size
            }
        }
    }
}

class IngredientMatch(assets: AssetManager) {
    private val rules = JSONObject(assets.open("ingredient-words.json").bufferedReader().use { it.readText() })
    private fun list(key: String) = rules.getJSONArray(key).strings()
    private fun groups(key: String) = with(rules.getJSONObject(key)) {
        keys().asSequence().associateWith { getJSONArray(it).strings() }
    }
    private fun drop(names: List<String>) = Phrases(names.map { stems(it) to emptyList() })
    private fun replace(key: String) = Phrases(groups(key).flatMap { (word, names) -> names.map { stems(it) to stems(word) } })
    private fun flags(words: List<String>) = words.map { stems(it).phrase() }.toSet()
    private fun terms(key: String) = list(key).flatMap(::stems).toSet()

    private val prepositions = setOf("with", "in", "for", "from")
    private val descriptors = drop(list("descriptors"))
    private val beforeCut = drop(list("descriptors").filter { stems(it).any(prepositions::contains) })
    private val packaging = drop(list("packaging"))
    private val prep = drop(list("prep"))
    private val sameAs = replace("sameAs")
    private val partOf = replace("partOf")
    private val kinds = groups("kinds").entries.associate { stems(it.key).last() to drop(it.value) }
    private val measures = terms("measures")
    private val dishes = terms("dishes")
    private val different = terms("differentFoods")
    private val notSeparable = terms("notSeparable")
    private val processed = terms("processed")
    private val notFor = groups("notFor").entries.associate { stems(it.key).last() to it.value.flatMap(::stems).toSet() }
    private val oneWay = groups("oneWay").entries.associate { stems(it.key).phrase() to flags(it.value) }
    private val required = flags(list("required"))
    private val named = flags(list("requiredInName"))
    private val separable = flags(list("needsSeparable"))
    private val conflicts = with(rules.getJSONArray("conflicts")) { List(length()) { flags(getJSONArray(it).strings()) } }
    private val phrases = Phrases((conflicts.flatten() + required + named + separable + oneWay.keys +
        oneWay.values.flatten()).distinct().map { it.split(" ") to emptyList() })
    private val number = Regex("""\d+[a-z]*""")

    private fun withoutAmounts(input: List<String>): List<String> {
        val result = mutableListOf<String>()
        var afterNumber = false
        for ((i, word) in input.withIndex()) {
            val next = input.getOrNull(i + 1)
            val amount = next == null || number.matches(next) || next in measures || packaging.at(input, i + 1) != null
            when {
                number.matches(word) && (word.any(Char::isLetter) || amount) -> afterNumber = true
                word in measures && (afterNumber || next in measures) -> afterNumber = true
                else -> { afterNumber = false; result.add(word) }
            }
        }
        return packaging.apply(result)
    }

    private data class Name(val words: List<String>, val flags: Set<String>, val tail: List<String>,
                            val joiner: String, val purpose: List<String>, val noted: Set<String>)
    private fun parse(input: String, stock: Boolean, whole: Boolean = false, noted: Set<String> = emptySet()): Name {
        val raw = sameAs.apply(stems(input))
        val flags = phrases.apply(raw, true).toSet()
        var words = beforeCut.apply(raw)
        val cut = words.indices.firstOrNull { it > 0 && words[it] in prepositions }
        var joiner = ""
        var tail = emptyList<String>()
        var purpose = emptyList<String>()
        if (cut != null) {
            val rest = words.drop(cut + 1)
            val suffix = if (stock) withoutAmounts(rest) else rest
            if (words[cut] == "for") purpose = suffix else {
                joiner = words[cut]
                tail = suffix
            }
            words = words.take(cut)
        }
        if (tail.any(dishes::contains)) return Name(emptyList(), flags, tail, joiner, purpose, noted)
        words = if (stock) withoutAmounts(words) else prep.apply(words)
        if (whole) words = partOf.apply(words)
        words = descriptors.apply(words)
        val head = words.indexOfLast { it in kinds }
        if (head >= 0) words = kinds.getValue(words[head]).apply(words.take(head)) + words.drop(head)
        return Name(words, flags, tail, joiner, purpose, noted)
    }

    private val pantry = android.util.LruCache<String, Name>(5000)
    private val recipes = android.util.LruCache<Pair<String, String>, List<Name>>(5000)
    private fun stock(name: String) = pantry.get(name) ?: parse(name, true).also { pantry.put(name, it) }
    private fun recipe(name: String, note: String = ""): List<Name> {
        val key = name to note
        recipes.get(key)?.let { return it }
        val words = sameAs.apply(stems(note)).takeWhile { it !in listOf("not", "no", "without") }
        val affirmed = words.filterIndexed { i, word ->
            word != "or" && words.getOrNull(i - 1) != "or" && words.getOrNull(i + 1) != "or"
        }
        val extra = phrases.apply(affirmed, true).toSet()
        val part = parse(name, false, noted = extra)
        val whole = parse(name, false, whole = true, noted = extra)
        val result = if (part.words.lastOrNull() == whole.words.lastOrNull()) listOf(part) else listOf(part, whole)
        recipes.put(key, result)
        return result
    }

    private fun flagsAllow(stock: Name, recipe: Name): Boolean {
        val asked = recipe.flags + recipe.noted
        if (asked.any(separable::contains) && (stock.words + stock.tail).any(notSeparable::contains)) return false
        if (asked.any { it in required && it !in stock.flags }) return false
        if (recipe.flags.any { it in named && it !in stock.flags }) return false
        if (asked.any { flag -> flag !in stock.flags &&
                oneWay[flag].orEmpty().any { it in stock.flags && it !in recipe.words } }) return false
        return conflicts.none { group ->
            val theirs = stock.flags.intersect(group)
            val ours = asked.intersect(group)
            (if (group.size == 2) ours.isNotEmpty() else (ours - theirs).isNotEmpty()) && (theirs - ours).isNotEmpty()
        }
    }
    private fun ruledOut(stock: Name, recipe: Name) = recipe.words.any { word ->
        val forbidden = notFor[word] ?: return@any false
        (stock.words + stock.tail).any { it in forbidden && it !in recipe.words && it !in recipe.flags }
    }
    private fun sameFood(stock: Name, recipe: Name) = recipe.words.isNotEmpty() &&
        stock.words.lastOrNull() == recipe.words.last() &&
        stock.words.none { it !in recipe.words && it in different } && !ruledOut(stock, recipe)
    private fun covers(stock: Name, recipe: Name) = sameFood(stock, recipe) && stock.words.containsAll(recipe.words) &&
        (if (recipe.tail.isEmpty()) stock.joiner != "with" else recipe.tail == stock.tail) &&
        (recipe.purpose.isEmpty() || stock.purpose.isEmpty() || recipe.purpose == stock.purpose) &&
        stock.tail.none { it in processed && it !in recipe.tail } && flagsAllow(stock, recipe)

    fun noteAllows(food: String, line: Ingredient): Boolean {
        if (line.note.isBlank()) return true
        val wanted = recipe(line.name, line.note).first()
        return wanted.noted.isEmpty() || flagsAllow(stock(food), wanted)
    }
    fun part(name: String) = recipe(name).takeIf { it.size > 1 }?.first()?.words?.lastOrNull()
    fun asWritten(food: String, line: Ingredient) = covers(stock(food), recipe(line.name, line.note).first())
    fun whole(food: String, line: Ingredient, linked: Boolean = false): Boolean {
        val wanted = recipe(line.name, if (linked) "" else line.note).getOrNull(1) ?: return false
        val item = stock(food)
        return (if (linked) sameFood(item, wanted) else covers(item, wanted)) &&
            (item.words + item.tail).none(notSeparable::contains)
    }
}
