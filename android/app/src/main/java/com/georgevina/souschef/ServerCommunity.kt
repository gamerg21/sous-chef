package com.georgevina.souschef

import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal data class ServerCommunityAccount(
    val configured: Boolean,
    val connected: Boolean,
    val profile: PublicCook?,
    val moderator: Boolean
)

// Account filters apply across this server user's households. Recipe access
// is narrower and always names the kitchen on screen, even if the server's
// default has changed since the last refresh.
internal class ServerCommunity(
    val key: ServerKey,
    val home: ServerHome,
    val host: String,
    email: String,
    private val current: () -> Boolean,
    private val writer: () -> ServerWriter,
) {
    init { require(serverKey(host, email, home) == key) }
    val origin = "companion-" + photoDigest("$host\u0000$email".toByteArray())

    private fun active() {
        if (!current()) throw CommunityProblem("The active kitchen changed. Reopen Community.")
    }

    // No server credentials or device publisher tokens in arguments.
    // Only allow operations with the corresponding argument shape.
    private suspend fun request(name: String, args: JSONObject = JSONObject()): JSONObject =
        withContext(Dispatchers.IO) {
            active()
            val api = writer()
            require(api.session.key(home) == key && !args.has("householdId"))
            when (name) {
                "feed", "followingFeed", "recipe", "saveRecipe" ->
                    args.put("householdId", home.id)
                "me", "tags", "tips", "cook", "follow", "like", "made", "removeMade", "report",
                "hidden", "hide", "updateProfile" -> Unit
                else -> error("Unsupported server community request")
            }
            active()
            val response = api.community(name, args)
            active()
            if ((name == "feed" || name == "followingFeed") && !response.getBoolean("available"))
                throw CommunityProblem("The server’s community feed is unavailable. Try again later.")
            response
        }

    suspend fun account(): ServerCommunityAccount {
        val reply = request("me")
        val me = reply.optJSONObject("me")
        val configured = reply.getBoolean("configured")
        val connected = reply.getBoolean("connected")
        require(me == null || configured && connected)
        return ServerCommunityAccount(configured, connected, me?.cook(), me?.optBoolean("moderator") == true)
    }

    private suspend fun verify(viewer: String?) {
        val status = account()
        if (!status.configured || status.profile?.id != viewer || (status.connected && status.profile == null))
            throw CommunityProblem("The server’s Community account changed or is unavailable. Refresh before trying again.")
    }

    fun client(cache: File, profile: PublicCook?): CommunityClient {
        val social = profile?.let { cook ->
            CommunitySocial(cook.id) { path, args ->
                val operation = when (path) {
                    "v2/feed/following" -> "followingFeed"
                    "v2/follow" -> "follow"
                    "v2/like" -> "like"
                    "v2/made" -> "made"
                    "v2/made/delete" -> "removeMade"
                    else -> error("Unsupported social action")
                }
                verify(cook.id)
                request(operation, args)
            }
        }
        return CommunityClient(origin, cache, social, server = this)
    }

    suspend fun feed(query: Feed, cursor: String?): JSONObject {
        val args = JSONObject().put("limit", 20).put("cursor", cursor)
        if (query.search.isNotBlank()) args.put("search", query.search.trim())
        else {
            require(query.sort in setOf("new", "top", "hot"))
            args.put("sort", query.sort)
            if (query.author.isNotBlank()) args.put("author", query.author)
            else if (query.tag.isNotBlank()) args.put("tag", query.tag)
        }
        return request("feed", args)
    }

    suspend fun tags() = request("tags")
    suspend fun tips(id: String, cursor: String?) = request("tips", JSONObject().put("id", id).put("cursor", cursor))
    suspend fun cook(id: String) = request("cook", JSONObject().put("id", id))
    suspend fun detail(id: String) = request("recipe", JSONObject().put("id", id))

    suspend fun edit(viewer: String, name: String, bio: String): PublicCook {
        require(name.trim().length in 1..40 && bio.trim().length <= 160)
        verify(viewer)
        return request("updateProfile", JSONObject().put("name", name.trim()).put("bio", bio.trim()))
            .cook().also { require(it.id == viewer) }
    }

    suspend fun report(target: ReportTarget, viewer: String?, reason: ReportReason, note: String): ReportOutcome {
        require(target.origin == origin)
        val args = target.payload(viewer, reason, note, null)
        verify(viewer)
        if (request("report", args).opt("success") != true) throw CommunityProblem("The server didn’t confirm your report.")
        return ReportOutcome.Received
    }

    suspend fun hidden(): Map<Boolean, Map<String, String>> {
        val result = request("hidden")
        fun rows(field: String) = result.rows(field, 2000) {
            val key = it.required("key", 200)
            require('|' !in key)
            key to it.optString("label").take(200).ifBlank { key }
        }.toMap()
        return mapOf(true to rows("authors"), false to rows("recipes"))
    }

    suspend fun hide(cooks: Boolean, id: String, label: String, hide: Boolean) {
        val args = JSONObject().put("kind", if (cooks) "author" else "recipe")
            .put("key", id).put("label", label.take(200)).put("hidden", hide)
        if (request("hide", args).opt("success") != true)
            throw CommunityProblem("The server didn’t confirm the filter change.")
    }

    // Download only. Ordinary sync can replay writes after a lost receipt.
    // Never replay, upload or recreate a locally deleted recipe from Browse.
    suspend fun save(store: KitchenStore, rules: Placement, detail: PublishedRecipe): String =
        withContext(Dispatchers.IO) {
            require(store.source == key && store.serverHome()?.id == home.id)
            if (store.readableDatabase.serverPending() != null || store.serverCookState() != ServerCookState.None)
                throw CommunityProblem("Finish syncing this kitchen before saving.")
            val remote = ensureSaved(detail)
            val mapped = store.readableDatabase.rawQuery("SELECT id FROM server_base WHERE remoteId=?",
                arrayOf(remote)).use { it.moveToFirst() }
            if (!mapped) {
                val publish = ServerMirror(writer(), home).stage(store, rules, prune = false)
                active()
                publish()
            }
            store.serverRecipeIds()[remote] ?: throw CommunityProblem(
                "This recipe is saved on the server. Sync your kitchen and check for a pending deletion.")
        }

    // The server's save endpoint inserts a copy on every call. Check the
    // current mapping first, including after a lost response or a restart.
    suspend fun ensureSaved(detail: PublishedRecipe): String {
        require(detail.origin == origin)
        val item = detail.listing
        val live = this.detail(item.id)
        require(live.id() == item.id && live.getJSONObject("author").id() == item.author.id)
        if (live.getBoolean("saved")) return live.required("savedRecipeId")
        if (live.getInt("revision") != item.revision || item.saved)
            throw CommunityProblem("This recipe changed. Reopen it before saving.")
        return request("saveRecipe", JSONObject().put("recipeId", item.id)).required("savedRecipeId")
    }
}

internal fun KitchenStore.serverRecipeIds(): Map<String, String> {
    if (source !is ServerKey) return emptyMap()
    return readableDatabase.rawQuery(
        "SELECT b.remoteId,b.id FROM server_base b JOIN recipes r ON r.id=b.id", null
    ).use { c -> buildMap { while (c.moveToNext()) put(c.getString(0), c.getString(1)) } }
}
