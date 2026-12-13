package com.georgevina.souschef

import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CommunityReactionsTest {
    private val cook = PublicCook("ada", "Ada", "Baker", 12, 34, 5, hasViewer = true)
    private val pie = Publication("pie", 1, cook, "Pear pie", "", listOf(), listOf(), "", 6, 1, 3, 90, 4.5,
        hasLike = true)

    @Test fun oneWritePerIdIgnoresStaleReadsAndKeepsAllOtherFields() = runBlocking {
        val replies = CompletableDeferred<Unit>()
        val requests = mutableListOf<String>()
        val reactions = CommunityReactions(CommunitySocial("me") { path, body ->
            requests.add(path)
            replies.await()
            if (path.endsWith("like")) {
                assertTrue(body.getBoolean("liked"))
                JSONObject("""{"liked":true,"likeCount":9}""")
            } else {
                assertTrue(body.getBoolean("following"))
                JSONObject("""{"following":true,"followerCount":40}""")
            }
        }, this)
        val before = reactions.readVersion
        val like = requireNotNull(reactions.like(pie))
        assertNull(reactions.like(pie))
        val follow = requireNotNull(reactions.follow(cook, true))
        assertNull(reactions.follow(cook, false))
        val during = reactions.readVersion
        reactions.reconcile(listOf(pie), during)
        reactions.reconcile(cook, during)
        assertEquals(7, reactions.listing(pie).likes)
        assertEquals(35, reactions.profile(cook).followers)
        assertTrue(reactions.profile(cook).followed)
        replies.complete(Unit)
        joinAll(like, follow)
        assertEquals(listOf("v2/like", "v2/follow"), requests)
        for (version in listOf(before, during)) {
            reactions.reconcile(cook, version)
            reactions.reconcile(listOf(pie), version)
        }
        val next = pie.copy(saved = true, revision = 3, rating = 5.0)
        assertEquals(next.copy(liked = true, likes = 9), reactions.listing(next))
        assertEquals(cook.copy(followed = true, followers = 40), reactions.profile(cook))
        reactions.reconcile(listOf(pie.copy(hasLike = false)), reactions.readVersion)
        reactions.reconcile(cook.copy(hasViewer = false), reactions.readVersion)
        assertTrue(reactions.listing(pie).liked)
        assertTrue(reactions.profile(cook).followed)
        reactions.reconcile(listOf(pie), reactions.readVersion)
        reactions.reconcile(cook, reactions.readVersion)
        assertFalse(reactions.listing(pie).liked)
        assertFalse(reactions.profile(cook).followed)
    }

    @Test fun failedUnlikeAndUnfollowRollBackAndCanRetry() = runBlocking {
        var fail = true
        val reactions = CommunityReactions(CommunitySocial("me") { _, _ ->
            if (fail) throw CommunityProblem("Offline")
            JSONObject("""{"liked":false,"likeCount":0,"following":false,"followerCount":0}""")
        }, this)
        val original = pie.copy(liked = true, likes = 1)
        val author = cook.copy(followed = true, followers = 1)
        val like = requireNotNull(reactions.like(original))
        val follow = requireNotNull(reactions.follow(author, true))
        assertEquals(0, reactions.listing(original).likes)
        assertFalse(reactions.unfollowed(author.id))
        joinAll(like, follow)
        assertEquals(original, reactions.listing(original))
        assertEquals(author, reactions.profile(author))
        assertEquals("Offline", reactions.notice)
        fail = false
        requireNotNull(reactions.like(original)).join()
        requireNotNull(reactions.follow(author, false)).join()
        assertNull(reactions.notice)
        assertTrue(reactions.unfollowed(author.id))
        assertFalse(reactions.listing(original).liked)
        assertEquals(0, reactions.profile(author).followers)
    }

    @Test fun guestAndDifferentViewerCannotInheritActionsOrFollowSelf() = runBlocking {
        val guest = CommunityReactions(null, this)
        assertNull(guest.like(pie))
        assertTrue(guest.prompt)
        guest.prompt = false
        assertNull(guest.follow(cook, true))
        assertTrue(guest.prompt)
        val own = CommunityReactions(CommunitySocial("ada") { _, _ -> throw ConnectionExpired() }, this)
        assertNull(own.follow(cook, true))
        assertFalse(own.prompt)
        val job = requireNotNull(own.like(pie))
        assertTrue(own.listing(pie).liked)
        assertFalse(guest.listing(pie).liked)
        job.join()
        assertTrue(own.prompt)
        assertFalse(own.listing(pie).liked)
    }

    @Test fun disconnectedServerPromptsBeforeWritingOrUsingADeviceAccount() = runBlocking {
        val api = CommunityKitchen()
        val cache = org.robolectric.RuntimeEnvironment.getApplication().cacheDir
        val client = api.route.client(cache, api.route.account().profile)
        val actions = CommunityReactions(client.social, this)
        api.viewer = null
        requireNotNull(actions.like(pie)).join()
        assertTrue(actions.prompt)
        assertFalse(actions.listing(pie).liked)
        assertFalse("like" in api.calls)
        actions.prompt = false
        api.viewer = "new-account"
        requireNotNull(actions.follow(cook, true)).join()
        assertFalse(actions.prompt)
        assertNotNull(actions.notice)
        assertFalse(actions.profile(cook).followed)
        assertFalse("follow" in api.calls)
    }

    @Test fun summaryIncludesTimeAndMissingNamesAndSupportsLegacy() {
        val card = pie.copy(pantry = CommunityMatch(1, 2, listOf("Eggs")))
        assertEquals("Pear pie, by Ada, 1 hr 30 min, rated 4.5 out of 5, saved to your recipes, You have 1 of 2, Missing Eggs",
            card.cardSummary(false, true, true))
        assertEquals("Pear pie, by Ada, 1 hr 30 min", card.cardSummary(true, false, false))
        assertEquals("1 hr", communityTime(60))
        assertEquals("4", communityRating(4.0))
    }
}
