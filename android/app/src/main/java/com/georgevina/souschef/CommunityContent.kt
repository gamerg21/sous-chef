package com.georgevina.souschef

import java.text.Normalizer

// Same whole words as iOS CommunityModeration.swift. Never run this against
// private kitchen content, the cook's own publication manager or report notes.
internal object CommunityContent {
    private val encoded = "shpx shpxrq shpxre shpxvat zbgureshpxre fuvg fuvggl ohyyfuvg phag ovgpu nffubyr onfgneq juber fyhg " +
        "avttre avttn snttbg snt xvxr fcvp puvax genaal"
    internal val terms = encoded.split(' ').mapTo(mutableSetOf()) { word ->
        word.map { 'a' + ((it - 'a' + 13) % 26) }.joinToString("")
    }
    private val marks = Regex("\\p{M}+")
    private val words = Regex("[\\p{L}\\p{N}]+")

    fun matches(text: String): Boolean {
        val folded = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD).replace(marks, "")
        return words.findAll(folded).any { token ->
            val word = token.value
            word in terms || word.length > 3 && word.endsWith('s') && word.dropLast(1) in terms
        }
    }

    fun hidden(row: Publication) = matches(row.title) || matches(row.description) || matches(row.author.name) ||
        row.tags.any(::matches) || row.ingredients.any(::matches)

    fun hidden(recipe: Recipe) = matches(recipe.title) || matches(recipe.summary) || recipe.tags.any(::matches) ||
        recipe.ingredients.any { matches(it.name) || matches(it.note) } || recipe.steps.any { matches(it.text) }

    fun hidden(tip: PublicTip) = matches(tip.author.name) || matches(tip.text)
}

// Advance through at most five pages containing only filtered or duplicate
// items. Keep the next cursor for a manual "Load more" after that limit.
internal suspend fun CommunityClient.visiblePage(feed: Feed, cursor: String?, previous: Set<String>,
                                                 blocked: Set<String>, hidden: Set<String>): CommunityPage {
    val seen = previous.toMutableSet()
    val visited = mutableSetOf<String?>()
    var position = cursor
    repeat(5) {
        visited.add(position)
        val page = page(feed, position)
        val rows = page.rows.filter {
            seen.add(it.id) && it.id !in hidden && it.author.id !in blocked && !CommunityContent.hidden(it)
        }
        position = page.cursor?.takeUnless { it in visited }
        if (rows.isNotEmpty() || position == null) return CommunityPage(rows, position)
    }
    return CommunityPage(emptyList(), position)
}

internal class FilteredPublication : java.io.IOException()
