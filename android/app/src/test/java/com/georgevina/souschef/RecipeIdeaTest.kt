package com.georgevina.souschef

import java.io.IOException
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
class RecipeIdeaTest {
    private val home = ServerHome("home", "Kitchen", "member", false)
    private val session = ServerSession(serverAddress("https://example.org")!!, "cook@example.org", "a".repeat(43))
    private val key = session.key(home)
    private fun preview() = JSONObject().put("name", "Kitchen").put("householdId", "home")
        .put("provider", "openai").put("model", "fixture").put("count", 1).put("revision", "a".repeat(64))
    private val info get() = IdeaPreview.read(key, home, preview())
    private fun reply() = preview().put("draft", JSONObject("""{
        "title":"Rice", "servings":2, "totalTimeMinutes":25,
        "ingredients":[{"name":"Rice","quantity":0.5,"unit":"cup"}],
        "steps":[{"text":"Steam"}],"id":"overwrite","sourceURL":"https://example.org","photo":"external","caloriesKcal":700
    }"""))

    @Test fun sendsOnlyReviewAndTrimmedPromptAndProjectsOnlyDraftFields() {
        assertEquals(setOf("householdId", "revision", "preferences"), info.request("  ").keys().asSequence().toSet())
        assertEquals("Quick", info.request(" Quick ").getString("preferences"))
        assertThrows(IllegalArgumentException::class.java) { info.request("x".repeat(1001)) }
        val draft = info.draft(reply())
        assertNotEquals("overwrite", draft.id)
        assertNull(draft.photo)
        assertNull(draft.caloriesKcal)
        assertEquals("", draft.sourceURL)
        assertEquals(0.5, draft.ingredients.single().quantity!!, 0.0)
        assertTrue(draft.notes.contains("OpenAI (fixture)"))
    }

    @Test fun rejectsUnreviewedOrMalformedProviderData() {
        for (field in listOf("householdId", "provider", "model", "revision")) {
            assertThrows(IllegalArgumentException::class.java) { info.draft(reply().put(field, "other")) }
        }
        assertThrows(IllegalArgumentException::class.java) { IdeaPreview.read(key, home, preview().put("count", 101)) }
        for (amount in listOf(0, -1, 100001, "10")) {
            val bad = reply()
            bad.getJSONObject("draft").getJSONArray("ingredients").getJSONObject(0).put("quantity", amount)
            assertThrows(IllegalArgumentException::class.java) { info.draft(bad) }
        }
        val empty = reply()
        empty.getJSONObject("draft").getJSONArray("steps").remove(0)
        assertThrows(IllegalArgumentException::class.java) { info.draft(empty) }
        assertFalse(ideaProblem("Private input").explanation.contains("Private input"))
        assertFalse(ideaError(IOException("Private input")).contains("Private input"))
    }

    @Test fun changedServerAccountCannotUsePreviousPreview() {
        val app = RuntimeEnvironment.getApplication()
        val secret = javax.crypto.KeyGenerator.getInstance("AES").generateKey()
        val vault = ServerVault(EncryptedAccountFile(app, newId()) { secret })
        vault.save(ServerSession(session.base, "other@example.org", "b".repeat(43)))
        val server = CompanionServer(app, vault) { error("Must not contact a different kitchen") }
        assertThrows(ServerIssue::class.java) { server.previewIdea(key, home) }
        assertThrows(ServerIssue::class.java) { runBlocking { server.generateIdea(info, "") } }
        vault.clear()
        assertThrows(ServerSessionEnded::class.java) { server.previewIdea(key, home) }
    }
}
