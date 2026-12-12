package com.georgevina.souschef

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CommunityContentTest {
    private val cache get() = RuntimeEnvironment.getApplication().cacheDir
    private val term = CommunityContent.terms.sorted().first()

    @Test fun wholeWordsIncludeDiacriticsAndPluralsAndExcludePrivateFields() {
        for (word in CommunityContent.terms) {
            assertTrue(CommunityContent.matches("A ${word.uppercase()} recipe!"))
            assertTrue(CommunityContent.matches("${word}s everywhere"))
            assertTrue(CommunityContent.matches(word.first() + "\u0301" + word.drop(1)))
            assertFalse(CommunityContent.matches("${word}xyz"))
        }
        assertFalse(CommunityContent.matches("Scunthorpe shiitake cocktail"))
        val recipe = Recipe(title = "Jam", notes = term, ingredients = listOf(Ingredient("Pears", mappingLabel = term)))
        assertFalse(CommunityContent.hidden(recipe))
        assertTrue(CommunityContent.hidden(recipe.copy(ingredients = listOf(Ingredient("Pears", note = term)))))
        assertTrue(CommunityContent.hidden(recipe.copy(steps = listOf(RecipeStep("Stir, then $term.")))))
        assertTrue(CommunityContent.hidden(PublicTip(PublicCook("a", term), 4, "Tip")))
        assertTrue(CommunityContent.hidden(PublicTip(PublicCook("a", "Chef"), 5, term)))
    }

    @Test fun hiddenBlockedAndDuplicatePagesAdvanceAndStopAfterFive() = runBlocking {
        fun row(id: String, cook: String = "cook", title: String = "Jam") =
            """{"id":"$id","revision":1,"author":{"id":"$cook","name":"Chef"},"title":"$title"}"""
        val calls = mutableListOf<String?>()
        val client = CommunityClient(COMMUNITY, cache) { url ->
            val cursor = url.queryParameter("cursor")
            calls.add(cursor)
            val rows = when (cursor) {
                null -> row("hidden")
                "1" -> row("blocked", "blocked")
                "2" -> row("duplicate")
                "3" -> row("filtered", title = "A $term pie")
                "4" -> row("ok") + "," + row("ok")
                else -> row("hidden")
            }
            JSONObject("""{"recipes":[$rows],"cursor":"${(cursor?.toInt() ?: 0) + 1}"}""")
        }
        suspend fun read(cursor: String?) =
            client.visiblePage(Feed(), cursor, setOf("duplicate"), setOf("blocked"), setOf("hidden"))
        assertEquals("ok", read(null).rows.single().id)
        assertEquals(listOf(null, "1", "2", "3", "4"), calls)
        val empty = read("5")
        assertTrue(empty.rows.isEmpty())
        assertEquals("10", empty.cursor)
        assertEquals(10, calls.size)
    }

    @Test fun hiddenStepStopsDetailDownloadForBrowsingAndRevisionChecks() = runBlocking {
        val client = CommunityClient(COMMUNITY, cache) {
            JSONObject("""{"id":"jam","title":"Jam","revision":2,"author":{"id":"cook","name":"Chef"},
                "snapshot":{"title":"Jam","version":1,"ingredients":[],"steps":[{"text":"Stir $term."}]}}""")
        }
        assertTrue(runCatching { client.detail("jam") }.exceptionOrNull() is FilteredPublication)
    }
}
