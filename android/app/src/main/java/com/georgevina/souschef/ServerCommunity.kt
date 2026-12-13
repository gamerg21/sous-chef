package com.georgevina.souschef

import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal data class ServerCommunityAccount(
    val configured: Boolean,
    val connected: Boolean,
    val profile: PublicCook?,
    val moderator: Boolean,
    val legacy: Boolean = false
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
                "feed", "followingFeed", "recipe", "saveRecipe", "updates", "applyUpdate", "dismissUpdate",
                "publication", "publicationSource", "publishReviewed" ->
                    args.put("householdId", home.id)
                "connection", "listRecipes", "getRecipe", "me", "tags", "tips", "cook", "follow", "like", "made", "removeMade", "report",
                "hidden", "hide", "updateProfile", "myRecipes", "unpublish", "modReports", "modResolve" -> Unit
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
        val reply = try { request("me") } catch (e: ServerIssue) {
            if (!e.unknownOperation) throw e
            val old = request("connection")
            return ServerCommunityAccount(old.getBoolean("configured"), old.getBoolean("connected"), null, false, true)
        }
        val me = reply.optJSONObject("me")
        val configured = reply.getBoolean("configured")
        val connected = reply.getBoolean("connected")
        require(me == null || configured && connected)
        return ServerCommunityAccount(configured, connected, me?.cook(), me?.optBoolean("moderator") == true)
    }

    private suspend fun verify(viewer: String?) {
        val status = account()
        if (status.legacy || !status.configured || status.profile?.id != viewer || (status.connected && status.profile == null))
            throw CommunityProblem("The server’s Community account changed or is unavailable. Refresh before trying again.",
                needsConnection = viewer != null && status.configured && !status.legacy && !status.connected)
    }

    suspend fun legacyFeed(feed: Feed): JSONObject {
        val page = request("listRecipes", JSONObject().put("search", feed.search.trim()).put("limit", 50))
        if (page.has("available") && !page.getBoolean("available"))
            throw CommunityProblem("The server’s community feed is unavailable. Try again later.")
        return page
    }

    suspend fun legacyDetail(id: String) = request("getRecipe", JSONObject().put("id", id))

    fun client(cache: File, profile: PublicCook?, legacy: Boolean = false): CommunityClient {
        require(!legacy || profile == null)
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
        return CommunityClient(origin, cache, social, server = this, legacy = legacy)
    }

    suspend fun feed(query: Feed, cursor: String?, pantry: Boolean = false): JSONObject {
        val args = JSONObject().put("limit", 20).put("cursor", cursor)
        if (pantry) {
            require(cursor == null && query.author.isEmpty() && query.search.isEmpty())
            args.put("pantry", true)
        }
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

    suspend fun publication(recipeId: String, recipe: Recipe, viewer: String): ServerPublication {
        verify(viewer)
        val result = request("publication", JSONObject().put("recipeId", recipeId))
        require(result.required("recipeId") == recipeId)
        return result.publicationReview(this, recipeId, recipe, viewer)
    }

    suspend fun publish(review: ServerPublication, draft: ShareDraft, read: (String) -> ByteArray?,
                        current: () -> Boolean): ShareEvent {
        require(review.key == key && review.owner.origin == origin && review.recipe == draft.recipe &&
            draft.source == ShareSource(key.database, draft.recipe.id))
        if (!review.matches || !current()) throw CommunityProblem("This recipe changed. Review it again.")
        val body = withContext(Dispatchers.IO) {
            val photo = draft.recipe.photo?.takeIf { draft.includePhoto }?.let(read)
            val snapshot = draft.payload(null, photo).getJSONObject("snapshot")
            JSONObject().put("recipeId", review.recipeId).put("viewer", review.owner.cook)
                .put("visibility", draft.visibility.value).put("review", review.review)
                .put("includeUrl", snapshot.has("sourceUrl")).put("photoDataUrl", snapshot.opt("photoDataUrl"))
        }
        verify(review.owner.cook)
        if (!current()) throw CommunityProblem("This recipe changed. Review it again.")
        val result = request("publishReviewed", body)
        val id = result.id()
        require((review.remoteId == null || id == review.remoteId) && result.getInt("revision") > 0)
        return ShareEvent(newId(), id, draft.visibility)
    }

    suspend fun mine(viewer: String, cursor: String?): OwnedPage {
        verify(viewer)
        return request("myRecipes", JSONObject().put("cursor", cursor)).ownedPage(viewer, cursor)
    }

    suspend fun source(viewer: String, id: String): String? {
        verify(viewer)
        val reply = request("publicationSource", JSONObject().put("id", id))
        return if (reply.isNull("recipeId")) null else reply.required("recipeId")
    }

    suspend fun remove(viewer: String, id: String): ShareEvent {
        require(id.matches(Regex("[a-zA-Z0-9_-]{1,256}")))
        verify(viewer)
        val result = request("unpublish", JSONObject().put("id", id).put("viewer", viewer))
        if (result.opt("success") != true)
            throw CommunityProblem("Removal wasn’t confirmed. Check My shared recipes.")
        return ShareEvent(newId(), id, null)
    }

    private suspend fun moderator(owner: Publisher) {
        require(owner.origin == origin)
        val status = account()
        require(status.moderator && status.profile?.id == owner.cook)
    }

    suspend fun moderatorReports(owner: Publisher, status: ReportStatus = ReportStatus.Open,
                                 cursor: String? = null): ReportPage {
        require(cursor == null || cursor.length in 1..2000)
        moderator(owner)
        val result = request("modReports", JSONObject().put("status", status.name.lowercase()).put("cursor", cursor))
        return ReportPage(result.rows("reports", 100) { it.moderatorReport(owner, status) }, result.nextCursor(cursor))
    }

    suspend fun resolveReport(owner: Publisher, report: ModeratorReport, action: ModeratorAction, reason: String? = null) {
        require(report.owner == owner)
        val body = report.resolutionBody(action, reason)
        moderator(owner)
        if (request("modResolve", body).opt("success") != true)
            throw CommunityProblem("Couldn’t confirm the action. Refresh the reports.")
    }

    suspend fun updates(): List<ServerOffer> {
        val ids = mutableSetOf<String>()
        val result = try { request("updates") } catch (e: ServerIssue) {
            if (!e.unknownOperation) throw e
            return emptyList()
        }
        return result.rows("updates", 1000) {
            val remote = it.required("remoteId")
            val recipe = it.required("recipeId")
            val saved = it.getInt("savedRevision")
            val latest = it.getInt("latestRevision")
            val review = if (it.isNull("review")) null else it.required("review", 64)
            require(remote.matches(Regex("[a-zA-Z0-9_-]+")) && ids.add(recipe))
            require(saved > 0 && latest > saved && (review == null || review.matches(Regex("[0-9a-f]{64}"))))
            ServerOffer(recipe, remote, saved, latest, review)
        }
    }

    private fun download(store: KitchenStore, rules: Placement) {
        active()
        val publish = ServerMirror(writer(), home).stage(store, rules, prune = false)
        active()
        publish()
    }

    // A write is never replayed after an ambiguous response. Refresh the
    // mirror on a lost reply, and keep the uncertain outcome visible.
    suspend fun resolve(store: KitchenStore, rules: Placement, update: CopyUpdate, replace: Boolean): String? =
        withContext(Dispatchers.IO) {
            val offer = requireNotNull(update.offer)
            val local = update.recipe.id
            require(store.source == key && store.serverHome()?.id == home.id && update.kitchen == key.database &&
                update.copy.origin == origin && update.copy.remote == offer.remote && update.latest == offer.latest &&
                update.copy.revision == offer.saved && update.copy.recipe == local)
            if (store.readableDatabase.serverPending() != null || store.serverCookState() != ServerCookState.None)
                throw CommunityProblem("Finish syncing this kitchen before reviewing updates.")
            if (store.serverRecipeIds()[offer.recipeId] != local || store.recipes().find { it.id == local } != update.recipe)
                throw CommunityProblem("Your saved recipe changed. Check for updates again.")
            if (replace) {
                if (store.cookSession()?.let { it.recipeId == local && it.added == null } == true)
                    throw CommunityProblem("Finish cooking this recipe before replacing it.")
                val base = requireNotNull(store.serverBase()[local]).row.fields
                val mine = CloudRecords.recipe(update.recipe).fields
                val replaced = listOf("title", "summary", "tags", "photo", "servings", "totalTimeMinutes",
                    "ingredientsJSON", "stepsJSON")
                if (replaced.any { base[it] != mine[it] })
                    throw CommunityProblem("Sync your edits to this recipe before replacing it.")
            }
            if (offer !in updates())
                throw CommunityProblem("The server’s update changed. Check for updates again.")
            // The server hides blocked authors and checks content on detail.
            val detail = detail(offer.remote)
            if (detail.id() != offer.remote || detail.getInt("revision") != offer.latest)
                throw CommunityProblem("The cook changed this recipe. Check for updates again.")
            val args = JSONObject().put("recipeId", offer.recipeId).put("review", offer.review)
            val confirmed = try {
                request(if (replace) "applyUpdate" else "dismissUpdate", args).opt("success") == true
            } catch (e: ServerIssue) {
                throw CommunityProblem("The server couldn’t update this copy. Check for updates again.")
            } catch (e: CommunityProblem) { throw e }
            catch (_: java.io.IOException) { false }
            if (replace) download(store, rules)
            if (confirmed) null else "Couldn’t confirm the response. Check for updates before trying again."
        }

    // Only the selected recipe can be saved. Refresh the mirror without
    // uploading unrelated edits or recreating a locally deleted copy.
    suspend fun save(store: KitchenStore, rules: Placement, detail: PublishedRecipe,
                     retryReceipt: String? = null): String =
        withContext(Dispatchers.IO) {
            require(store.source == key && store.serverHome()?.id == home.id)
            if (store.readableDatabase.serverPending() != null || store.serverCookState() != ServerCookState.None)
                throw CommunityProblem("Finish syncing this kitchen before saving.")
            require(detail.origin == origin)
            active()
            val remote = if (detail.legacy) {
                val api = writer()
                require(api.session.key(home) == key)
                store.createLegacyCopy(api, home, detail, retryReceipt, ::active)
            } else ensureSaved(detail)
            active()
            val mapped = store.readableDatabase.rawQuery("SELECT id FROM server_base WHERE remoteId=?",
                arrayOf(remote)).use { it.moveToFirst() }
            if (!mapped) download(store, rules)
            val local = store.serverRecipeIds()[remote] ?: throw CommunityProblem(
                "This recipe is saved on the server. Sync your kitchen and check for a pending deletion.")
            if (detail.legacy) store.linkLegacyCopy(detail, local)
            local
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
