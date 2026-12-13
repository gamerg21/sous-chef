package com.georgevina.souschef

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LegacyCommunityDeviceTest {
    @Test fun directLegacySearchAndOfflineSave() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val kitchen = HouseholdKey(newId(), newId(), "SousChefAndroidTest", true, "development")
        check(!app.getDatabasePath(kitchen.database).exists())
        val wire = """{"id":"oats","revision":3,"author":{"name":"Ari"},
            "snapshot":{"title":"Baked oats","ingredients":[{"name":"Oats"}],"steps":[{"text":"Bake."}]}}"""
        val browser = CommunityClient("https://legacy.example.org", app.cacheDir) { url ->
            when (url.encodedPath) {
                "/api/v2/recipes" -> throw MissingJsonEndpoint()
                "/api/v1/recipes" -> JSONObject("""{"recipes":[$wire]}""")
                "/api/v1/recipes/oats" -> JSONObject(wire)
                else -> error("Unexpected request")
            }
        }
        try {
            val card = browser.page(Feed(search = "oats")).rows.single()
            val recipe = browser.detail(card.id)
            assertTrue(recipe.legacy)
            val id = KitchenStore(app, kitchen).use { it.copyPublication(recipe) }
            KitchenStore(app, kitchen).use { db ->
                assertEquals(id, db.copyPublication(recipe))
                assertEquals("Ari", db.recipes().single().communityAuthor)
                assertEquals("Bake.", db.recipes().single().steps.single().text)
                assertEquals(3, db.communityCopies().values.single().revision)
            }
        } finally {
            app.deleteDatabase(kitchen.database)
        }
    }

    @Test fun scopedSaveAndLostResponseOnPreviousServer() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("legacyFixture") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val email = "v1-${newId().lowercase()}@example.org"
        val client = CompanionClient.authenticate("http://127.0.0.1:18064", email, newId(), true, "Fixture")
        val homes = client.homes()
        val home = homes.single { !it.current }
        val key = client.session.key(home)
        check(!app.getDatabasePath(key.database).exists())
        var active = true
        val route = ServerCommunity(key, home, client.session.base.toString(), email, { active }) { client }
        val rules = Placement(app.assets)
        try {
            runBlocking {
                val account = route.account()
                assertTrue(account.legacy && account.configured && !account.connected)
                val browser = route.client(app.cacheDir, account.profile, account.legacy)
                val page = browser.page(Feed(search = "  Pear  "))
                assertNull(page.cursor)
                val pie = browser.detail(page.rows.single().id)
                assertNotNull(pie.image)
                assertEquals("Pear pie", pie.recipe.title)
                assertEquals("Bake.", pie.recipe.steps.single().text)
                val id = KitchenStore(app, key).use { db ->
                    ServerSync(client, home).run(db, rules, upload = false)
                    route.save(db, rules, pie)
                }
                val lost = browser.detail("plum")
                val receipt = KitchenStore(app, key).use { db ->
                    assertEquals(id, route.save(db, rules, pie))
                    assertEquals(id, db.communityLinks()[route.origin to "pie"])
                    assertTrue(serverChanges(db.serverBase(), db.serverRows()).isEmpty())
                    (runCatching { route.save(db, rules, lost) }.exceptionOrNull() as UnconfirmedCopy).attempt
                }
                KitchenStore(app, key).use { db ->
                    val retry = runCatching { route.save(db, rules, lost) }.exceptionOrNull() as UnconfirmedCopy
                    assertEquals(receipt, retry.attempt)
                    ServerSync(client, home).run(db, rules, upload = false)
                }
                val original = homes.single { it.current }
                assertEquals(0, client.rows(original, "recipes:list").getJSONArray("recipes").length())
                active = false
                KitchenStore(app, key).use { db ->
                    assertEquals(setOf("Pear pie", "Plum jam"), db.recipes().map { it.title }.toSet())
                    val recipe = db.recipes().single { it.id == id }
                    assertArrayEquals(pie.image, db.photos.read(requireNotNull(recipe.photo)))
                    assertEquals("Ada", recipe.communityAuthor)
                    assertEquals("Ripe", recipe.ingredients.single().note)
                    assertEquals("", recipe.ingredients.single().mappingLabel)
                    assertTrue(runCatching { browser.page(Feed()) }.exceptionOrNull() is CommunityProblem)
                }
            }
        } finally {
            app.deleteDatabase(key.database)
        }
    }
}
