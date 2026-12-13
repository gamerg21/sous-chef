package com.georgevina.souschef

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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
                assertEquals("Sage", route.edit(me.id, "Sage", "Baking").name)
                val browser = route.client(app.cacheDir, me)
                val social = requireNotNull(browser.social)
                assertEquals("dessert", browser.tags().single().first)
                val row = browser.page(Feed(tag = "dessert")).rows.single()
                assertFalse(row.saved)
                assertTrue(social.follow(browser.cook(row.author.id), true).followed)
                assertEquals(row.id, browser.page(Feed("following")).rows.single().id)
                assertTrue(social.like(row).liked)
                val detail = browser.detail(row.id)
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
                val offline = db.recipes().single()
                assertEquals(localId, offline.id)
                assertEquals("Pear pie", offline.title)
                assertEquals("Pears", offline.ingredients.single().name)
                assertEquals("Bake.", offline.steps.single().text)
                assertTrue(serverChanges(db.serverBase(), db.serverRows()).isEmpty())
            }
        } finally {
            vault.clear()
            app.deleteDatabase(key.database)
        }
    }
}
