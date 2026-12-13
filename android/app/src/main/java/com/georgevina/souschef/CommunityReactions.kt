package com.georgevina.souschef

import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

// One instance per open browser, kitchen and viewer. A card can leave the
// lazy grid while its write is in flight. Keep only the social fields here,
// never a whole publication that could replace newer ratings or saved flags.
internal class CommunityReactions(private val social: CommunitySocial?, private val scope: CoroutineScope) {
    val viewer get() = social?.viewer
    var prompt by mutableStateOf(false)
    var notice by mutableStateOf<String?>(null)
    private var clock = 0L
    val readVersion get() = clock

    private data class Reaction(val active: Boolean, val count: Int?, val version: Long, val pending: Boolean = false)
    private val likes = mutableStateMapOf<String, Reaction>()
    private val follows = mutableStateMapOf<String, Reaction>()

    fun listing(row: Publication): Publication {
        val like = likes[row.id] ?: return row
        return row.copy(liked = like.active, likes = like.count ?: row.likes)
    }

    fun profile(cook: PublicCook): PublicCook {
        val follow = follows[cook.id] ?: return cook
        return cook.copy(followed = follow.active, followers = follow.count ?: cook.followers)
    }

    fun liking(id: String) = likes[id]?.pending == true
    fun following(id: String) = follows[id]?.pending == true
    fun unfollowed(id: String) = follows[id]?.let { !it.pending && !it.active } == true

    // A response started before the tap or during the write cannot overwrite
    // the newer state. Anonymous listings do not carry a viewer’s decision.
    fun reconcile(rows: List<Publication>, started: Long, followingFeed: Boolean = false) {
        for (row in rows) {
            if (followingFeed) {
                val prior = follows[row.author.id]
                if (prior != null && !prior.active && !prior.pending && prior.version <= started)
                    follows[row.author.id] = Reaction(true, null, ++clock)
            }
            val previous = likes[row.id] ?: continue
            if (row.hasLike && !previous.pending && previous.version <= started)
                likes[row.id] = Reaction(row.liked, row.likes, ++clock)
        }
    }

    fun reconcile(cook: PublicCook, started: Long) {
        val previous = follows[cook.id]
        if (cook.hasViewer && (previous == null || !previous.pending && previous.version <= started))
            follows[cook.id] = Reaction(cook.followed, cook.followers, ++clock)
    }

    fun like(row: Publication): Job? {
        val before = listing(row)
        return toggle(likes, row.id, before.liked, before.likes) { api ->
            val result = api.like(before)
            result.liked to result.likes
        }
    }

    fun follow(cook: PublicCook, fromProfile: Boolean): Job? {
        if (cook.own || cook.id == viewer) return null
        val before = profile(cook)
        val count = if (fromProfile) before.followers else follows[cook.id]?.count
        return toggle(follows, cook.id, before.followed, count) { api ->
            val result = api.follow(before, !before.followed)
            result.followed to result.followers
        }
    }

    private fun toggle(states: MutableMap<String, Reaction>, id: String, active: Boolean, count: Int?,
                       send: suspend (CommunitySocial) -> Pair<Boolean, Int>): Job? {
        val api = social ?: run { prompt = true; return null }
        if (states[id]?.pending == true) return null
        notice = null
        val next = count?.let { (it.toLong() + if (active) -1 else 1).coerceIn(0, Int.MAX_VALUE.toLong()).toInt() }
        states[id] = Reaction(!active, next, ++clock, pending = true)
        return scope.launch {
            try {
                val (confirmed, total) = send(api)
                require(total >= 0)
                states[id] = Reaction(confirmed, total, ++clock)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is ConnectionExpired || e is CommunityProblem && e.needsConnection) prompt = true
                else notice = (e as? CommunityProblem)?.reason
                    ?: "Couldn’t confirm the change. Check your connection and try again."
            } finally {
                if (states[id]?.pending == true) states[id] = Reaction(active, count, ++clock)
            }
        }
    }
}

// Only route IDs are saved. Returning to the original feed keeps the selected
// sort, search, tag and scroll position. A recipe opened from a profile
// returns to that profile even when it was the original entry point.
internal class CommunityRoutes(private val ids: List<String> = emptyList()) {
    val recipe get() = ids.lastOrNull()?.takeIf { it.startsWith("r:") }?.drop(2).orEmpty()
    val cook get() = ids.lastOrNull { it.startsWith("c:") }?.drop(2).orEmpty()
    val active get() = ids.isNotEmpty()
    fun back() = CommunityRoutes(ids.dropLast(1))
    fun openRecipe(id: String) = open("r:$id")
    fun openCook(id: String) = open("c:$id")
    fun removeRecipe(id: String) = CommunityRoutes(ids.filterNot { it == "r:$id" })
    private fun open(route: String) = CommunityRoutes(ids + route)

    companion object {
        val saver = androidx.compose.runtime.saveable.Saver<CommunityRoutes, ArrayList<String>>(
            save = { ArrayList(it.ids) }, restore = { CommunityRoutes(it) })
    }
}
