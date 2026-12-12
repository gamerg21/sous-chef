package com.georgevina.souschef

import android.util.JsonReader
import android.util.JsonToken
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.parser.Parser
import java.io.IOException
import java.io.StringReader
import kotlin.math.roundToInt

internal object RecipeImporter {
    private val iso = Regex("""(?i)P(?:(\d+(?:\.\d+)?)D)?(?:T(?:(\d+(?:\.\d+)?)H)?(?:(\d+(?:\.\d+)?)M)?(?:\d+(?:\.\d+)?S)?)?""")
    private val digits = Regex("""\d+(?:\.\d+)?""")
    private val blocks = Regex("""(?i)<br\s*/?>|</(?:p|li|div|h\d)>""")
    private val start = Regex("""(?i)^(?:the\s+)?ingredients?\b.{0,30}$""")
    private val stop = Regex("""(?i)^(?:nutrition|comments?|reviews?|leave a (?:comment|reply|review)|related|you (?:may|might) also like|more recipes|about (?:me|the author)|reader interactions)\b.{0,25}$""")
    private val children = listOf("@graph", "mainEntity", "mainEntityOfPage", "itemListElement", "item", "hasPart")

    fun duration(raw: String): Int? {
        val values = iso.matchEntire(raw.trim())?.groupValues ?: return null
        fun part(i: Int) = values[i].toDoubleOrNull() ?: 0.0
        return (part(1) * 1440 + part(2) * 60 + part(3)).roundToInt().takeIf { it in 1 until 20_160 }
    }

    private fun plain(raw: Any?): String {
        if (raw !is String) return ""
        val decoded = Parser.unescapeEntities(raw.take(16_000), false)
        val text = if ('<' in decoded && '>' in decoded)
            Jsoup.parseBodyFragment(decoded.replace(blocks, "\n")).body().wholeText() else decoded
        return text.replace('\u00a0', ' ').lines().joinToString("\n") { it.trim().replace(Regex("[ \t]+"), " ") }.trim()
    }

    private fun values(raw: Any?): List<Any> = when (raw) {
        null, JSONObject.NULL -> emptyList()
        is JSONArray -> List(raw.length()) { raw.get(it) }
        else -> listOf(raw)
    }
    private fun JSONObject.type(name: String) = values(opt("@type")).any {
        it.toString().substringAfterLast('/').substringAfterLast(':').equals(name, true)
    }
    private fun first(raw: Any?) = values(raw).firstNotNullOfOrNull {
        val n = (it as? Number)?.toDouble() ?: digits.find(plain(it))?.value?.toDoubleOrNull()
        n?.takeIf { v -> v > 0 && v < 1e8 }
    }

    // Bound the JSON reader before materializing nested objects from an arbitrary page.
    private fun json(raw: String): Any? {
        val text = raw.trim().removePrefix("<!--").removeSuffix("-->").trim()
        if (text.length > 1_000_000 || text.firstOrNull() !in listOf('{', '[')) return null
        return try {
            JsonReader(StringReader(text)).use { reader ->
                var remaining = 30_000
                fun read(depth: Int): Any {
                    require(depth <= 32 && --remaining >= 0)
                    return when (reader.peek()) {
                        JsonToken.BEGIN_OBJECT -> JSONObject().apply {
                            reader.beginObject()
                            while (reader.hasNext()) put(reader.nextName(), read(depth + 1))
                            reader.endObject()
                        }
                        JsonToken.BEGIN_ARRAY -> JSONArray().apply {
                            reader.beginArray()
                            while (reader.hasNext()) put(read(depth + 1))
                            reader.endArray()
                        }
                        JsonToken.STRING, JsonToken.NUMBER -> reader.nextString()
                        JsonToken.BOOLEAN -> reader.nextBoolean()
                        JsonToken.NULL -> { reader.nextNull(); JSONObject.NULL }
                        else -> error("Invalid recipe data")
                    }
                }
                read(0)
            }
        } catch (_: IOException) { null } catch (_: IllegalArgumentException) { null }
          catch (_: IllegalStateException) { null }
    }

    private fun nodes(value: Any?, depth: Int = 0): Sequence<JSONObject> = sequence {
        if (depth <= 8) for (obj in values(value).filterIsInstance<JSONObject>()) {
            if (obj.type("Recipe")) yield(obj)
            for (key in children) if (obj.has(key)) yieldAll(nodes(obj.opt(key), depth + 1))
        }
    }

    private fun instructions(raw: Any?, depth: Int = 0): List<String> {
        if (depth > 5) return emptyList()
        return values(raw).asSequence().flatMap { step ->
            if (step !is JSONObject) RecipeText.instructions(plain(step))
            else if (step.type("HowToSection") || (step.has("itemListElement") && !step.has("text"))) {
                val title = plain(step.opt("name"))
                instructions(step.opt("itemListElement"), depth + 1).mapIndexed { i, line ->
                    if (i == 0 && title.isNotBlank()) "$title: $line" else line
                }
            } else RecipeText.instructions(sequenceOf("text", "name", "description")
                .map { plain(step.opt(it)) }.firstOrNull(String::isNotBlank).orEmpty())
        }.take(100).toList()
    }

    private fun structured(obj: JSONObject, page: String?): ImportedRecipe? {
        fun lines(key: String) = values(obj.opt(key)).asSequence().map(::plain)
        val ingredients = lines(if (obj.has("recipeIngredient")) "recipeIngredient" else "ingredients")
            .flatMap { it.lineSequence() }.filter(String::isNotBlank).take(100)
            .map(RecipeText::parseIngredient).filter { it.name.isNotBlank() }.toList()
        if (ingredients.isEmpty()) return null
        val steps = instructions(obj.opt("recipeInstructions")).map { RecipeStep(it) }
        val title = plain(obj.opt("name")).ifBlank { plain(obj.opt("headline")) }
        val source = RecipeWeb.link(obj.optString("url"))?.toString() ?: page.orEmpty()
        val base = page?.let(RecipeWeb::link)
        val image = values(obj.opt("image")).firstNotNullOfOrNull {
            val path = ((it as? JSONObject)?.optString("url") ?: it as? String)?.trim().orEmpty()
            if (path.isBlank()) null else RecipeWeb.link(base?.resolve(path)?.toString() ?: path)?.toString()
        }
        val total = duration(obj.optString("totalTime")) ?:
            ((duration(obj.optString("prepTime")) ?: 0) + (duration(obj.optString("cookTime")) ?: 0)).takeIf { it > 0 }
        val tags = (lines("recipeCategory") + lines("recipeCuisine") + lines("keywords").flatMap { it.split(',') })
            .map { it.trim().lowercase() }.filter { it.length in 1..40 }.distinct().take(10).toList()
        val author = values(obj.opt("author")).map { plain((it as? JSONObject)?.opt("name") ?: it) }
            .filter(String::isNotEmpty).joinToString(", ")
        val by = if (author.isBlank()) "" else " (recipe by $author)"
        val origin = base?.let { "Imported from ${it.host.removePrefix("www.")}$by. Check ingredient names, quantities and units before cooking." }
        val tips = (listOfNotNull(origin) + lines("recipeTips")).filter(String::isNotBlank).joinToString("\n")
        fun nutrient(key: String, factor: Int = 10) = first(obj.optJSONObject("nutrition")?.opt(key))
            ?.let { (it * factor).roundToInt().toDouble() / factor }
        return ImportedRecipe(Recipe(title = title, summary = plain(obj.opt("description")).take(2000),
            servings = (first(obj.opt("recipeYield")) ?: first(obj.opt("yield")))?.toInt()?.takeIf { it > 0 },
            ingredients = ingredients, steps = steps, tags = tags, notes = tips, sourceURL = source, totalTimeMinutes = total,
            caloriesKcal = nutrient("calories", 1), proteinGrams = nutrient("proteinContent"),
            carbsGrams = nutrient("carbohydrateContent"), fatGrams = nutrient("fatContent")), image)
    }

    private fun best(json: Sequence<String>, page: String?) = json.take(100).flatMap { nodes(json(it)) }.take(50)
        .mapNotNull { structured(it, page) }.maxByOrNull { it.draft.ingredients.size + it.draft.steps.size }

    private fun scripts(doc: Document) = doc.select("script[type]").asSequence()
        .filter { it.attr("type").substringBefore(';').trim().equals("application/ld+json", true) }.map { it.data() }

    fun paste(raw: String): ImportedRecipe {
        require(raw.length <= MAX_RECIPE_INPUT && raw.isNotBlank())
        val text = raw.trim().removeSurrounding("```").trim().let {
            if (raw.trim().startsWith("```")) it.substringAfter('\n', it).trim() else it
        }
        if (text.startsWith('{') || text.startsWith('['))
            best(sequenceOf(text), null)?.let { return it }
        if ("<script" in text.lowercase()) best(scripts(Jsoup.parse(text)), null)?.let { return it }
        require(!text.startsWith('{') && !text.startsWith("<script", true))
        return ImportedRecipe(RecipeText.read(text), readingText = text)
    }

    fun page(html: String, url: String, allowReading: Boolean = false): ImportedRecipe? {
        val doc = Jsoup.parse(html)
        val title = listOf(doc.selectFirst("meta[property=og:title],meta[name=twitter:title]")?.attr("content"),
            doc.selectFirst("h1")?.text(), doc.title()).firstOrNull { !it.isNullOrBlank() }.orEmpty()
            .substringBefore(" | ").substringBefore(" - ").trim().take(500)
        best(scripts(doc), url)?.let { return it.copy(draft = it.draft.copy(title = it.draft.title.ifBlank { title })) }
        doc.select("script,style,noscript,svg,template,iframe,nav,header,footer,aside,form,button,select").remove()
        doc.select("p,div,section,article,br,tr,h1,h2,h3,h4,h5,h6,ul,ol,li,dt,dd,table").forEach {
            it.prependText("\n").appendText("\n")
        }
        val section = doc.body().wholeText().lineSequence().map(String::trim).filter(String::isNotEmpty)
            .dropWhile { !start.matches(it) }.take(400).takeWhile { !stop.matches(it) }
            .joinToString("\n").take(MAX_RECIPE_INPUT)
        if (section.isBlank()) return null
        val recipe = RecipeText.read(section, title, url)
        return if (!allowReading && recipe.ingredients.isEmpty()) null
            else ImportedRecipe(recipe, fallback = true, readingText = section)
    }
}
