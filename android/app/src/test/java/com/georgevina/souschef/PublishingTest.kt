package com.georgevina.souschef

import android.app.Application
import java.io.IOException
import javax.crypto.KeyGenerator
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PublishingTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val owner = Publisher("https://publish-test.convex.site", "cook")
    private val recipe = Recipe(id = "12345678-1234-1234-1234-123456789ABC", title = "  Tomato soup ",
        summary = " ", tags = listOf("quick", " "), servings = 4, totalTimeMinutes = 0,
        sourceURL = "javascript:alert(1)", notes = "private", favorited = true,
        caloriesKcal = 100.0, lastCookedAt = 123L, communityAuthor = "private",
        ingredients = listOf(Ingredient("Tomatoes", 800.0, "g", "ripe", "private"), Ingredient(" ")),
        steps = listOf(RecipeStep("Simmer."), RecipeStep("")))
    private val source = ShareSource("test-household", recipe.id)
    private val draft = ShareDraft(source, recipe, ShareVisibility.Unlisted, false, false, false)
    private val receipt = ShareReceipt("remote", ShareVisibility.Unlisted, 1, false, false)
    private val config by lazy { CommunityConfig(app).apply { select(owner.origin) } }
    private val key = KeyGenerator.getInstance("AES").generateKey()
    private fun account(scope: CoroutineScope, wire: CommunityTransport): CommunityAccount {
        val vault = CommunityVault(app, newId()) { key }
        vault.save(CommunityConnection(owner.origin, "b".repeat(64), PublicCook(owner.cook, "Baker"), false))
        return CommunityAccount(config, vault, scope, wire)
    }
    private suspend fun CommunityAccount.ready() = withTimeout(5000) { state.first { !it.busy } }

    @Test fun iosPublishFixtureAndStableSourceKeyExcludeAllPrivateFields() {
        val payload = draft.copy(productionHousehold = true, includeUrl = true).payload(null, null)
        assertEquals(setOf("snapshot", "sourceKey", "visibility"), payload.keys().asSequence().toSet())
        assertEquals("77bc7e198bf2263b00a4d0e82a4d334d013394e33eaf56555b715fc291ad3aa6", payload.getString("sourceKey"))
        assertEquals("unlisted", payload.getString("visibility"))
        assertFalse(payload.toString().contains("private"))
        assertFalse(payload.toString().contains(recipe.id))
        val snapshot = payload.getJSONObject("snapshot")
        assertEquals(setOf("title", "version", "tags", "servings", "ingredients", "steps"), snapshot.keys().asSequence().toSet())
        assertEquals("Tomato soup", snapshot.getString("title"))
        assertEquals("""["quick"]""", snapshot.getJSONArray("tags").toString())
        val ingredients = snapshot.getJSONArray("ingredients")
        assertEquals(1, ingredients.length())
        val part = ingredients.getJSONObject(0)
        assertEquals(setOf("name", "quantity", "unit", "note"), part.keys().asSequence().toSet())
        assertEquals("ripe", part.getString("note"))
        assertEquals(800, part.getInt("quantity"))
        assertEquals("""[{"text":"Simmer."}]""", snapshot.getJSONArray("steps").toString())
        assertEquals("remote", draft.payload(receipt, null).getString("id"))
        assertNotEquals(source.sourceKey(false), source.copy(kitchen = "other").sourceKey(false))
        assertNotEquals(source.sourceKey(true), source.sourceKey(false))
    }

    @Test fun oversizedRecipesMissingPhotosAndCredentialsInLinksNeverLeak() {
        val photoRecipe = recipe.copy(photo = "missing")
        assertTrue(runCatching { draft.copy(recipe = photoRecipe, includePhoto = true).payload(null, null) }.isFailure)
        assertTrue(runCatching { draft.copy(recipe = photoRecipe, includePhoto = true).payload(null, byteArrayOf(8)) }.isFailure)
        assertFalse(draft.copy(recipe = photoRecipe).payload(null, byteArrayOf(8)).toString().contains("photo"))
        assertNull(recipe.copy(sourceURL = "https://user:pass@example.com/pie").publicSourceUrl())
        val source = recipe.copy(sourceURL = "https://example.com/pie")
        assertEquals(source.sourceURL, publicSnapshot(source, null, true).getString("sourceUrl"))
        assertFalse(publicSnapshot(source, null, false).has("sourceUrl"))
        assertTrue(runCatching { draft.copy(recipe = recipe.copy(title = "x".repeat(201))).payload(null, null) }.isFailure)
        assertTrue(runCatching { draft.copy(recipe = recipe.copy(summary = "茶".repeat(280000))).payload(null, null) }.isFailure)
    }

    @Test fun sharedReferencesAreScopedByAccountOriginAndKitchen() {
        val links = config.publications
        links.agree(owner)
        links.record(owner, source, receipt)
        val another = owner.copy(cook = "other")
        val moved = owner.copy(origin = "https://other.convex.site")
        for (other in listOf(another, moved)) {
            assertFalse(links.agreed(other))
            assertNull(links.lookup(other, source))
        }
        assertNull(links.lookup(owner, source.copy(kitchen = "other")))
        val restored = CommunityConfig(app).publications
        assertEquals(receipt, restored.lookup(owner, source))
        restored.record(another, source, receipt)
        restored.forget(owner, receipt.id)
        assertNull(links.lookup(owner, source))
        assertEquals(receipt, links.lookup(another, source))
        assertTrue(links.agreed(owner))
        links.forget(owner)
        assertFalse(links.agreed(owner))
    }

    @Test fun noUnapprovedOrStalePostAndNoFalseSuccessAfterOutage() = runBlocking {
        val requests = mutableListOf<JSONObject>()
        val account = account(this) { request ->
            val body = Buffer()
            requireNotNull(request.body).writeTo(body)
            requests.add(JSONObject(body.readUtf8()))
            when (requests.size) {
                1 -> throw IOException()
                2 -> CommunityReply(200, JSONObject("""{"id":"remote","revision":1}"""))
                3 -> CommunityReply(200, JSONObject("""{"id":"different","revision":2}"""))
                4 -> CommunityReply(200, JSONObject().put("success", false))
                else -> CommunityReply(200, JSONObject().put("success", true))
            }
        }
        account.ready()
        account.publish(owner, "rules", draft, { null }) { true }
        assertNotNull(account.ready().message)
        account.links.agree(owner)
        account.publish(owner.copy(cook = "other"), "wrong account", draft, { null }) { true }
        account.ready()
        account.publish(owner, "changed recipe", draft, { null }) { false }
        assertNotNull(account.ready().message)
        assertTrue(requests.isEmpty())
        account.publish(owner, "offline", draft, { null }) { true }
        assertNotNull(account.ready().message)
        assertNull(account.share.value)
        assertNull(account.links.lookup(owner, source))
        account.publish(owner, "retry", draft, { null }) { true }
        assertNull(account.ready().message)
        assertEquals(requests[0].getString("sourceKey"), requests[1].getString("sourceKey"))
        assertEquals(receipt, account.links.lookup(owner, source))
        account.publish(owner, "edit", draft, { null }) { true }
        assertNotNull(account.ready().message)
        assertEquals("remote", requests[2].getString("id"))
        assertEquals("retry", account.share.value?.operation)
        account.unpublish(owner, "refused", receipt.id)
        assertNotNull(account.ready().message)
        assertEquals(receipt, account.links.lookup(owner, source))
        account.unpublish(owner, "removed", receipt.id)
        assertNull(account.ready().message)
        assertEquals(ShareEvent("removed", "remote", null), account.share.value)
        assertNull(account.links.lookup(owner, source))
    }

    @Test fun moderationOutranksVisibilityAndPrivatePagesCanAdvance() = runBlocking {
        fun row(id: String, visibility: String, removed: Boolean = false, review: Boolean = false) =
            """{"id":"$id","revision":1,"title":"Soup","author":{"id":"cook","name":"Baker"},
            "visibility":"$visibility","removed":$removed,"underReview":$review,"shareUrl":"javascript:bad"}"""
        val account = account(this) { request ->
            val body = Buffer()
            requireNotNull(request.body).writeTo(body)
            val recipes = if (!JSONObject(body.readUtf8()).has("cursor")) row("first", "private")
                else listOf(row("removed", "private", true, true), row("held", "unlisted", review = true),
                    row("listed", "public"), row("link", "unlisted")).joinToString()
            CommunityReply(200, JSONObject("""{"recipes":[$recipes],"cursor":"next"}"""))
        }
        account.ready()
        val first = account.myRecipes(owner, null)
        assertTrue(first.rows.isEmpty())
        assertEquals("next", first.cursor)
        val next = account.myRecipes(owner, first.cursor)
        assertNull(next.cursor)
        assertEquals(listOf("Removed by a moderator", "Under review", "Public", "Unlisted"), next.rows.map { it.status })
        assertEquals(listOf(false, true, true, true), next.rows.map { it.canRemove })
        assertEquals(listOf(false, false, true, true), next.rows.map { it.visible })
        assertTrue(next.rows.all { it.link == null })
    }
}
