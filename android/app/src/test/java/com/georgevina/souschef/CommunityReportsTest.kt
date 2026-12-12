package com.georgevina.souschef

import android.app.Application
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CommunityReportsTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val config by lazy { CommunityConfig(app) }
    private val origin = COMMUNITY
    private val cook = PublicCook("cook", "Orchard")
    private val listing = Publication("jam", 1, cook, "Jam", "", emptyList(), listOf("Pears"),
        "", 0, 0, 0, null, null)
    private val recipe = ReportTarget(origin, listing)
    private val tip = recipe.copy(tip = PublicTip(PublicCook("tipper", "Helper"), 5, "Try ginger", "tip"))
    private val guest = object : CommunityStorage {
        override fun load(): CommunityConnection? = null
        override fun save(value: CommunityConnection) = error("No sign-in")
        override fun clear() = error("No sign-out")
    }

    @Test fun onlyConfirmedReportsAndExplicitFallbacksHideTheTarget() = runBlocking {
        var status = 200
        var data = JSONObject()
        var calls = 0
        val account = CommunityAccount(config, guest, this) { req ->
            calls++
            assertNull(req.header("Authorization"))
            assertEquals("$origin/api/v2/report", req.url.toString())
            CommunityReply(status, data)
        }
        withTimeout(5000) { account.state.first { !it.busy } }
        suspend fun send(target: ReportTarget = recipe) = account.report(target, null, ReportReason.Spam, "Test")
        assertTrue(runCatching { send() }.isFailure)
        config.accept(origin)
        assertTrue(runCatching { send(recipe.copy(origin = "https://example.com")) }.isFailure)
        assertEquals(0, calls)
        for (code in listOf(200, 301, 400, 401, 404, 429, 500)) {
            status = code
            assertTrue(runCatching { send() }.exceptionOrNull() is IOException)
            assertTrue(config.hidden(false).isEmpty())
        }
        status = 200
        data = JSONObject().put("success", true)
        assertEquals(ReportOutcome.Received, send(tip))
        assertTrue(config.hidden(false).isEmpty())
        assertEquals(setOf("tip"), CommunityConfig(app).reportedTips(origin))
        status = 501
        assertEquals(ReportOutcome.Email, send())
        assertEquals(mapOf("jam" to "Jam"), CommunityConfig(app).hidden(false))
        config.hide(false, "jam", null)
        assertTrue(config.hidden(false).isEmpty())
        assertEquals(setOf("tip"), config.reportedTips(origin))
    }

    @Test fun tipHistoryOnlyContainsLast500PerService() {
        val reported = requireNotNull(tip.tip)
        for (i in 1..501) config.hideReported(tip.copy(tip = reported.copy(id = "tip-$i")))
        config.hideReported(tip.copy(tip = reported.copy(id = "tip-100")))
        val stored = CommunityConfig(app).reportedTips(origin)
        assertEquals(500, stored.size)
        assertFalse("tip-1" in stored)
        assertTrue("tip-501" in stored)
        config.select("https://example.com")
        assertTrue(config.reportedTips(config.origin).isEmpty())
        config.hideReported(recipe)
        assertTrue(config.hidden(false).isEmpty())
    }

    @Test fun reportContractIsBoundToTargetAndNoteLimit() {
        val key = config.clientKey(origin, "report")
        val reasons = listOf("offensive", "harassment", "sexual", "spam", "dangerous", "copyright", "other")
        assertEquals(reasons, ReportReason.entries.map { recipe.payload(null, it, "", key).getString("reason") })
        assertEquals(setOf("recipeId", "reason", "clientKey"),
            recipe.payload("tipper", ReportReason.Other, "  ", key).keys().asSequence().toSet())
        val note = "🍎".repeat(250)
        assertEquals(note, tip.payload("cook", ReportReason.Other, note, key).getString("note"))
        assertTrue(runCatching { tip.payload(null, ReportReason.Other, note + "a", key) }.isFailure)
        assertTrue(runCatching { tip.payload("tipper", ReportReason.Other, "", key) }.isFailure)
        assertTrue(runCatching { recipe.payload("cook", ReportReason.Other, "", key) }.isFailure)
        val draft = tip.mail(ReportReason.Spam, "Review this")
        assertTrue(listOf("Try ginger", "Helper", "Review this", origin, "Spam or scam").all { it in draft })
        assertFalse(draft.contains(key))
        assertTrue(runCatching { reportResult(CommunityReply(401, JSONObject()), true) }
            .exceptionOrNull() is ConnectionExpired)
    }

    @Test fun moderatorActionsRequireMatchingAccountAndOpenReport() = runBlocking {
        val owner = Publisher(origin, "moderator")
        val calls = mutableListOf<Pair<String, JSONObject>>()
        suspend fun connect(allowed: Boolean): CommunityAccount {
            val storage = object : CommunityStorage by guest {
                override fun load() = CommunityConnection(origin, "c".repeat(64), PublicCook(owner.cook, "Chef"), allowed)
            }
            val account = CommunityAccount(config, storage, this) { request ->
                val bytes = okio.Buffer()
                requireNotNull(request.body).writeTo(bytes)
                val body = JSONObject(bytes.readUtf8())
                assertNotNull(request.header("Authorization"))
                val path = request.url.encodedPath
                calls.add(path to body)
                val result = when (path) {
                    "/api/v2/mod/reports" -> JSONObject("""{"reports":[{
                        "id":"report","status":"open","createdAt":"2026-02-01T12:00:00Z",
                        "reason":"dangerous","reportCount":2,"note":"Check",
                        "recipe":{"id":"jam","title":"Jam","author":{"id":"writer","name":"Chef"},
                            "visibility":"public","underReview":false},
                        "tip":{"id":"tip","author":{"id":"cook","name":"Fruit"},"rating":4,"tip":"Ginger"}
                    }],"cursor":"next"}""")
                    "/api/v2/mod/resolve" -> JSONObject().put("success", true)
                    else -> error("Unexpected request")
                }
                CommunityReply(200, result)
            }
            withTimeout(5000) { account.state.first { !it.busy } }
            return account
        }
        val ordinary = connect(false)
        assertTrue(runCatching { ordinary.moderatorReports(owner) }.isFailure)
        val mod = connect(true)
        assertTrue(runCatching { mod.moderatorReports(owner.copy(cook = "other")) }.isFailure)
        assertTrue(calls.isEmpty())
        val page = mod.moderatorReports(owner, cursor = "first")
        assertEquals("first", calls.single().second.getString("cursor"))
        assertEquals("next", page.cursor)
        val row = page.reports.single()
        assertEquals("Jam", row.recipe?.title)
        assertEquals(ReportReason.Dangerous, row.reason)
        assertEquals("tip", row.tip?.id)
        suspend fun blocked(report: ModeratorReport, account: CommunityAccount = mod) {
            assertTrue(runCatching { account.resolveReport(owner, report, ModeratorAction.RemoveTip) }.isFailure)
        }
        blocked(row, ordinary)
        blocked(row.copy(tip = null))
        blocked(row.copy(status = ReportStatus.Dismissed))
        blocked(row.copy(owner = owner.copy(origin = "https://other.example")))
        assertEquals(1, calls.size)
        for (action in ModeratorAction.entries) mod.resolveReport(owner, row, action, " Test ")
        assertEquals(listOf("dismiss", "remove_recipe", "remove_tip", "ban_user"),
            calls.drop(1).map { it.second.getString("action") })
        for ((_, body) in calls.drop(1)) {
            assertEquals("Test", body.getString("reason"))
            assertEquals("report", body.getString("reportId"))
        }
    }
}
