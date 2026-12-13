package com.georgevina.souschef

import android.app.Application
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CommunityPantryTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()

    // Same stock and names as CommunityPantryTests in the iOS suite.
    @Test fun distinctPantryNamesCountOnceAndPreserveOriginalMissingNames() {
        val stock = CommunityPantry.stock(listOf(
            Food(name = "  Olive   Oil "), Food(name = "Eggs", quantity = 0.toBigDecimal()),
            Food(name = "SALT", quantity = 200.toBigDecimal()), Food(name = "Flour", shopping = true),
            Food(name = "Crumbs", quantity = "0.000001".toBigDecimal())
        ))
        assertEquals(setOf("olive oil", "salt"), stock)
        val match = CommunityPantry.match(listOf("olive oil", "Salt", " salt ", "Eggs", " Flour ", ""), stock)
        assertEquals(CommunityMatch(2, 4, listOf("Eggs", "Flour")), match)
        assertEquals(0.5, match.share, 0.0)
        assertFalse(match.ready)
        assertTrue(CommunityPantry.match(listOf("Salt"), stock).ready)
        assertFalse(CommunityPantry.match(emptyList(), stock).ready)
        assertEquals("Missing Eggs and 1 more", match.missingText(1))
        assertEquals("Missing Eggs, Flour", match.missingText(8))
    }

    private fun row(id: String, vararg names: String) = JSONObject().put("id", id).put("revision", 1)
        .put("title", id).put("author", JSONObject().put("name", "Bea").put("id", "u2"))
        .put("ingredientNames", JSONArray(names.toList()))

    @Test fun tiesKeepTheirOriginalOrderAndEmptyNeverMeansReady() {
        fun item(id: String, have: Int, total: Int) = row(id, *Array(total) {
            if (it < have) "stock$it" else "need$it"
        }).listing()
        val ranked = CommunityPantry.rank(listOf(
            item("half-small", 1, 2), item("none", 0, 3), item("all-small", 2, 2), item("half-big", 3, 6),
            item("all-big", 5, 5), item("empty", 0, 0), item("half-small-2", 1, 2)
        ), List(5) { Food(name = "stock$it") })
        assertEquals(listOf("all-big", "all-small", "half-big", "half-small", "half-small-2", "none", "empty"),
            ranked.map { it.id })
    }

    @Test fun directReadsTwoPagesRanksLocallyAndNeverLeaksStock() = runBlocking {
        val calls = mutableListOf<HttpUrl>()
        val client = CommunityClient(COMMUNITY, app.cacheDir) { url ->
            calls.add(url)
            val data = JSONObject()
            val rows = JSONArray()
            if (url.queryParameter("cursor") == null) {
                rows.put(row("none", "Saffron").put("pantry", JSONObject("""{"have":1,"total":1,"missing":[]}""")))
                rows.put(row("half", "Tomatoes", "Cream"))
                data.put("cursor", "c1")
            } else {
                rows.put(row("all", "tomatoes", "salt"))
                rows.put(row("most", "Tomatoes", "Salt", "Basil"))
            }
            data.put("recipes", rows)
        }
        val page = client.visiblePage(Feed(sort = "pantry", tag = "dinner"), null, emptySet(), emptySet(), emptySet())
        assertNull(page.cursor)
        val ranked = CommunityPantry.rank(page.rows, listOf(Food(name = "Tomatoes"), Food(name = "Salt"),
            Food(name = "Basil", quantity = 0.toBigDecimal()), Food(name = "Private stock")))
        assertEquals(listOf("all", "most", "half", "none"), ranked.map { it.id })
        assertEquals(CommunityMatch(2, 3, listOf("Basil")), ranked[1].pantry)
        assertEquals(0, ranked.last().pantry?.have)
        assertEquals("none", CommunityPantry.rank(page.rows, listOf(Food(name = "Saffron"))).first().id)
        assertEquals(2, calls.size)
        for (url in calls) {
            assertEquals("50", url.queryParameter("limit"))
            assertEquals("dinner", url.queryParameter("tag"))
            assertEquals("new", url.queryParameter("sort"))
            assertTrue(url.queryParameterNames.all { it in setOf("sort", "tag", "limit", "cursor") })
        }
    }

    @Test fun capAtOneHundredAndDropDuplicateHiddenAndBlockedCandidates() = runBlocking {
        var calls = 0
        val client = CommunityClient(COMMUNITY, app.cacheDir) {
            val rows = JSONArray()
            repeat(50) { i ->
                val index = calls * 50 + i
                val recipe = row("r$index", "Apple")
                if (index == 2) recipe.getJSONObject("author").put("id", "blocked")
                if (index == 3) recipe.put("id", "r1")
                if (index == 4) recipe.put("title", CommunityContent.terms.first())
                rows.put(recipe)
            }
            JSONObject().put("recipes", rows).put("cursor", "c${++calls}")
        }
        val page = client.visiblePage(Feed(sort = "pantry"), null, emptySet(), setOf("blocked"), setOf("r0"))
        assertEquals(2, calls)
        assertNull(page.cursor)
        assertEquals(96, page.rows.size)
        assertEquals("r1", page.rows.first().id)
        assertEquals("r99", page.rows.last().id)
    }

    @Test fun companionOwnsMatchingAndInvalidCountsAreRejected() = runBlocking {
        val kitchen = CommunityKitchen()
        val route = kitchen.route
        val browser = route.client(app.cacheDir, null)
        val page = browser.page(Feed(sort = "pantry", tag = "baking"))
        assertNull(page.cursor)
        assertEquals("baking", kitchen.pantryTag)
        assertEquals(CommunityMatch(0, 1, listOf("Pears")), page.rows.single().pantry)
        assertEquals(page.rows.single().pantry, browser.detail("pie").listing.pantry)
        for (bad in listOf("""{"have":2,"total":1,"missing":[]}""", """{"have":0,"total":1,"missing":[]}""",
            """{"have":0,"total":1,"missing":[null]}""")) {
            assertTrue(runCatching { JSONObject().put("pantry", JSONObject(bad)).serverPantry() }.isFailure)
        }
        kitchen.active = false
        assertTrue(runCatching { browser.page(Feed(sort = "pantry")) }.exceptionOrNull() is CommunityProblem)
    }
}
