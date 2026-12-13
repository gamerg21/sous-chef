package com.georgevina.souschef

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.graphics.Bitmap
import org.json.JSONObject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ServerCommunityDeviceTest {
    @Test fun linkedServerProfileSocialActionsAndOfflineCopy() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("communityFixture") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val email = "community-${newId().lowercase()}@example.org"
        val client = CompanionClient.authenticate("http://127.0.0.1:18064", email, newId(), true, "Fixture")
        val home = client.homes().single()
        val key = client.session.key(home)
        check(!app.getDatabasePath(key.database).exists())
        val vault = ServerVault(EncryptedAccountFile(app, "fixture-${newId()}"))
        try {
            vault.save(client.session)
            val server = CompanionServer(app, vault)
            var active = true
            val route = ServerCommunity(key, home, client.session.base.toString(), email, { active }) {
                server.checkedWriter(key, home)
            }
            val rules = Placement(app.assets)
            val localId = runBlocking {
                val me = requireNotNull(route.account().profile)
                assertEquals("Sam", me.name)
                assertTrue(runCatching { route.moderatorReports(Publisher(route.origin, me.id)) }.isFailure)
                assertEquals("Sage", route.edit(me.id, "Sage", "Baking").name)
                val browser = route.client(app.cacheDir, me)
                val social = requireNotNull(browser.social)
                assertEquals("dessert", browser.tags().single().first)
                val row = browser.page(Feed(tag = "dessert")).rows.single()
                assertFalse(row.saved)
                val pantry = browser.page(Feed(sort = "pantry", tag = "dessert"))
                assertNull(pantry.cursor)
                assertEquals(listOf("pie", "tart"), pantry.rows.map { it.id })
                assertEquals(CommunityMatch(1, 1, emptyList()), pantry.rows.first().pantry)
                assertEquals(CommunityMatch(1, 2, listOf("Cream")), pantry.rows.last().pantry)
                val actions = CommunityReactions(social, this)
                val cook = browser.cook(row.author.id)
                val follow = requireNotNull(actions.follow(cook, fromProfile = true))
                assertEquals(5, actions.profile(cook).followers)
                assertNull(actions.follow(cook, fromProfile = true))
                follow.join()
                assertNull(actions.notice)
                assertTrue(actions.profile(cook).followed)
                assertEquals(row.id, browser.page(Feed("following")).rows.single().id)
                val like = requireNotNull(actions.like(row))
                assertTrue(actions.listing(row).liked)
                like.join()
                assertNull(actions.notice)
                assertEquals(1, actions.listing(row).likes)
                val detail = browser.detail(row.id)
                assertEquals(pantry.rows.first().pantry, detail.listing.pantry)
                assertEquals("Serve cold.", browser.tips(row.id).tips.single().text)
                val rated = social.rate(detail, Made(5, "Excellent"))
                assertEquals(2, rated.listing.made)
                assertEquals(1, social.rate(rated, null).listing.made)
                KitchenStore(app, key).use { db ->
                    ServerMirror(client, home).refresh(db, rules)
                    val lost = runCatching { route.save(db, rules, detail) }.exceptionOrNull()
                    assertTrue(lost is java.io.IOException)
                    assertTrue(db.recipes().isEmpty())
                }
                val id = KitchenStore(app, key).use { db ->
                    val saved = route.save(db, rules, detail)
                    assertEquals(saved, route.save(db, rules, detail))
                    assertEquals(saved, db.serverRecipeIds()[browser.detail(row.id).serverRecipeId])
                    saved
                }
                assertTrue(browser.page(Feed()).rows.single().saved)
                KitchenStore(app, key).use { db ->
                    val copy = CommunityCopy(route.origin, row.id, 1, id)
                    val recipe = db.recipes().single()
                    val first = route.updates().single()
                    assertEquals(2, first.latest)
                    assertNotNull(first.review)
                    assertNull(route.resolve(db, rules, CopyUpdate(key.database, copy, 2, recipe, first), false))
                    val next = route.updates().single()
                    assertEquals(3, next.latest)
                    val mine = recipe.copy(notes = "Private", favorited = true, caloriesKcal = 411.0)
                    db.saveRecipe(mine)
                    val update = CopyUpdate(key.database, copy, 3, mine, next)
                    assertNotNull(route.resolve(db, rules, update, true))
                    assertTrue(route.updates().isEmpty())
                    assertTrue(runCatching { route.resolve(db, rules, update, true) }.isFailure)
                }
                val sourceId = client.call("recipes:create", JSONObject("""{"title":"Fixture souffle",
                    "sourceUrl":"https://example.org/source","notes":"Secret","caloriesKcal":200,
                    "ingredients":[{"name":"Egg","note":"Whisked","mapping":{"inventoryItemLabel":"Secret stock"}}],
                    "steps":[{"text":"Bake."}]}""").put("householdId", home.id)) as String
                KitchenStore(app, key).use { db ->
                    ServerMirror(client, home).refresh(db, rules)
                    val local = requireNotNull(db.serverRecipeIds()[sourceId])
                    val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
                    val bytes = try { PhotoCodec.encode(bitmap) } finally { bitmap.recycle() }
                    val own = db.recipes().single { it.id == local }.copy(photo = photoDigest(bytes))
                    val first = route.publication(sourceId, own, me.id)
                    assertTrue(first.matches)
                    val draft = ShareDraft(ShareSource(key.database, local), own, ShareVisibility.Unlisted, false, false, false)
                    val lost = runCatching { route.publish(first, draft, { error("unselected photo") }, { true }) }
                    assertTrue(lost.exceptionOrNull() is java.io.IOException)
                    val listed = route.mine(me.id, null).rows.single()
                    assertEquals("unlisted", listed.visibility)
                    assertEquals("https://example.org/r/souffle", listed.link)
                    assertEquals(sourceId, route.source(me.id, listed.listing.id))
                    val again = route.publication(sourceId, own, me.id)
                    assertEquals(ShareVisibility.Unlisted, again.visibility)
                    assertEquals(listed.listing.id, again.remoteId)
                    val posted = route.publish(again, draft.copy(visibility = ShareVisibility.Public,
                        includePhoto = true, includeUrl = true), { bytes }, { true })
                    assertEquals(again.remoteId, posted.id)
                    assertEquals("public", route.mine(me.id, null).rows.single().visibility)
                    route.remove(me.id, posted.id)
                    assertTrue(route.mine(me.id, null).rows.isEmpty())
                    assertNull(route.publication(sourceId, own, me.id).visibility)
                }
                route.hide(true, row.author.id, row.author.name, true)
                assertTrue(route.hidden().getValue(true).containsKey(row.author.id))
                assertTrue(browser.page(Feed()).rows.isEmpty())
                route.hide(true, row.author.id, row.author.name, false)
                assertFalse(route.hidden().getValue(true).containsKey(row.author.id))
                assertEquals(ReportOutcome.Received, route.report(ReportTarget(route.origin, row, detail.tips.single()),
                    me.id, ReportReason.Other, "Fixture"))
                active = false
                assertTrue(runCatching { browser.page(Feed()) }.exceptionOrNull() is CommunityProblem)
                id
            }
            vault.clear()
            KitchenStore(app, key).use { db ->
                assertEquals("Secret", db.recipes().single { it.title == "Fixture souffle" }.notes)
                val offline = db.recipes().single { it.id == localId }
                assertEquals(localId, offline.id)
                assertEquals("Spiced pear pie", offline.title)
                assertEquals("Private", offline.notes)
                assertTrue(offline.favorited)
                assertEquals(411.0, offline.caloriesKcal)
                assertEquals("Pears", offline.ingredients.single().name)
                assertEquals("Add cinnamon, then bake.", offline.steps.single().text)
                val change = serverChanges(db.serverBase(), db.serverRows()).single().op
                assertEquals(setOf("notes", "caloriesKcal"), change.getJSONObject("fields").keys().asSequence().toSet())
                assertTrue(change.getBoolean("favorite"))
            }
        } finally {
            vault.clear()
            app.deleteDatabase(key.database)
        }
    }
}
