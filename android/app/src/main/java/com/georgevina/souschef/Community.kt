package com.georgevina.souschef

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Base64
import androidx.core.content.edit
import androidx.core.database.sqlite.transaction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.HttpUrl
import org.json.JSONObject
import java.io.File
import java.time.Instant
import kotlin.math.roundToInt

internal const val COMMUNITY = "https://silent-gerbil-530.convex.site"

internal fun communityOrigin(raw: String): String? {
    val text = raw.trim().ifEmpty { COMMUNITY }
    if (!text.startsWith("https://", true) || '#' in text || '?' in text) return null
    val url = RecipeWeb.link(text) ?: return null
    if (url.host.contains(':') || url.host.all { it.isDigit() || it == '.' }) return null
    return url.toString().trimEnd('/')
}

internal class CommunityConfig(context: Context, preferences: String = "community") {
    private val prefs = context.getSharedPreferences(preferences, Context.MODE_PRIVATE)
    val publications = PublicationLinks(prefs)
    fun accepted(service: String) = prefs.getBoolean("browsing-v1|$service", false)
    fun accept(service: String) = prefs.edit { putBoolean("browsing-v1|$service", true) }

    fun clientKey(service: String, purpose: String): String = synchronized(CommunityConfig::class.java) {
        require(purpose == "save" || purpose == "report")
        val seed = prefs.getString("install", null) ?: newId().also { prefs.edit { putString("install", it) } }
        val input = "sous-chef-android:$seed:$purpose:$service".toByteArray()
        java.security.MessageDigest.getInstance("SHA-256").digest(input).joinToString("") { "%02x".format(it) }
    }

    val origin get() = prefs.getString("origin", COMMUNITY) ?: COMMUNITY
    fun select(value: String) {
        prefs.edit { putString("origin", requireNotNull(communityOrigin(value))) }
    }
    fun reportedTips(service: String): Set<String> {
        val ids = org.json.JSONArray(prefs.getString("reported-tips|$service", "[]"))
        return (0 until ids.length()).mapTo(linkedSetOf()) { ids.getString(it) }
    }

    fun hideReported(target: ReportTarget) = synchronized(CommunityConfig::class.java) {
        val service = target.origin
        val tip = target.tip
        if (tip == null) {
            prefs.edit { putString("$service|false|${target.listing.id}", target.listing.title) }
        } else {
            val recent = (reportedTips(service) + tip.id).toList().takeLast(500)
            prefs.edit { putString("reported-tips|$service", org.json.JSONArray(recent).toString()) }
        }
    }

    fun hidden(cooks: Boolean, service: String = origin): Map<String, String> {
        val prefix = "$service|$cooks|"
        val all = prefs.all
        fun matches(p: String) = all.filterKeys { it.startsWith(p) }.mapKeys { it.key.removePrefix(p) }
            .mapValues { it.value.toString() }
        return matches("remote|$prefix") + matches(prefix)
    }

    // Keep failed or interrupted hides on this device until acknowledged.
    fun serverFilters(service: String, filters: Map<Boolean, Map<String, String>>) {
        require(service.startsWith("companion-"))
        val old = prefs.all.keys.filter { it.startsWith("remote|$service|") }
        prefs.edit {
            old.forEach { remove(it) }
            filters.forEach { (cooks, rows) -> rows.forEach { (id, name) ->
                putString("remote|$service|$cooks|$id", name)
                remove("$service|$cooks|$id")
            } }
        }
    }

    fun serverFilter(service: String, cooks: Boolean, id: String, label: String?) {
        require(service.startsWith("companion-"))
        val key = "$service|$cooks|$id"
        prefs.edit {
            remove(key)
            if (label == null) remove("remote|$key") else putString("remote|$key", label)
        }
    }
    fun hide(cooks: Boolean, id: String, label: String?, service: String = origin) {
        val key = "$service|$cooks|$id"
        prefs.edit { if (label == null) remove(key) else putString(key, label) }
    }
}

internal data class PublicCook(val id: String, val name: String, val bio: String = "",
                               val recipes: Int = 0, val followers: Int = 0, val follows: Int = 0,
                               val followed: Boolean = false, val own: Boolean = false, val hasViewer: Boolean = false)
internal data class Publication(val id: String, val revision: Int, val author: PublicCook, val title: String,
    val description: String, val tags: List<String>, val ingredients: List<String>, val photo: String,
    val likes: Int, val saves: Int, val made: Int, val minutes: Int?, val rating: Double?, val liked: Boolean = false,
    val shareUrl: String? = null, val saved: Boolean = false, val pantry: CommunityMatch? = null,
    val hasLike: Boolean = false)
internal data class PublicTip(val author: PublicCook, val rating: Int, val text: String, val id: String = "",
                             val createdAtMillis: Long? = null)
internal data class PublishedRecipe(val origin: String, val listing: Publication, val recipe: Recipe,
                                    val image: ByteArray?, val tips: List<PublicTip>, val viewer: RecipeViewer? = null,
                                    val hasPhoto: Boolean = listing.photo.isNotEmpty() || image != null,
                                    val serverRecipeId: String? = null, val legacy: Boolean = false)
internal data class RecipeViewer(val following: Boolean, val own: Boolean, val made: Made?)
internal data class Made(val rating: Int, val tip: String)

// The Community API counts code points. Keep the accepted prefix of a
// paste, ending at a whole character even for a joined emoji.
internal fun limitedTip(value: String): String {
    if (value.characters() <= 280) return value
    val limit = value.offsetByCodePoints(0, 280)
    val breaks = android.icu.text.BreakIterator.getCharacterInstance()
    breaks.setText(value)
    return value.take(if (breaks.isBoundary(limit)) limit else breaks.preceding(limit))
}

internal data class TipPage(val tips: List<PublicTip>, val cursor: String?)
internal data class CommunityPage(val rows: List<Publication>, val cursor: String?)
internal data class Feed(val sort: String = "new", val search: String = "", val author: String = "", val tag: String = "")

private fun JSONObject.text(key: String, limit: Int = 4096) =
    (opt(key) as? String).orEmpty().trim().also { require(it.length <= limit && '\u0000' !in it) }
internal fun JSONObject.required(key: String, limit: Int = 256) = text(key, limit).also { require(it.isNotEmpty()) }
private fun JSONObject.number(key: String) = if (isNull(key)) null else getDouble(key).also {
    require(it.isFinite() && it > 0 && it <= 1e9)
}
internal fun JSONObject.id() = required("id").also { require(it.matches(Regex("[A-Za-z0-9_-]+"))) }
private fun JSONObject.strings(key: String): List<String> {
    val a = optJSONArray(key) ?: return emptyList()
    require(a.length() <= 200)
    return List(a.length()) { a.getString(it).also { s -> require(s.length <= 500) } }
}
internal fun <T> JSONObject.rows(key: String, limit: Int, decode: (JSONObject) -> T): List<T> {
    val a = getJSONArray(key)
    require(a.length() <= limit)
    return List(a.length()) { decode(a.getJSONObject(it)) }
}
internal fun JSONObject.cook() = PublicCook(id(), required("name"), text("bio"), optInt("recipeCount"),
    optInt("followerCount"), optInt("followingCount"), optJSONObject("viewer")?.optBoolean("following") == true,
    optJSONObject("viewer")?.optBoolean("own") == true, optJSONObject("viewer")?.opt("following") is Boolean)
internal fun JSONObject.listing() = Publication(id(), getInt("revision"), getJSONObject("author").cook(),
    required("title", 500), text("description", 10000), strings("tags"), strings("ingredientNames"), text("photoUrl"),
    optInt("likeCount"), optInt("saveCount"), optInt("madeCount"), number("totalTimeMinutes")?.roundToInt(),
    optDouble("rating").takeIf { it in 1.0..5.0 },
    (optJSONObject("viewer")?.opt("liked") as? Boolean) ?: optBoolean("liked"),
    optString("shareUrl").takeIf { it.startsWith("https://") && RecipeWeb.link(it) != null }, optBoolean("saved"),
    hasLike = optJSONObject("viewer")?.opt("liked") is Boolean || opt("liked") is Boolean)

// A v1 companion flattens the snapshot and repeats the inline data URI
// in photoUrl. Never treat that URI as a remote image or retain it per row.
private fun JSONObject.legacySnapshot(): JSONObject {
    require(!optBoolean("removed") && !optBoolean("underReview"))
    return getJSONObject("snapshot").apply {
        put("id", this@legacySnapshot.id())
        put("revision", this@legacySnapshot.optInt("revision", 0))
        put("author", this@legacySnapshot.getJSONObject("author"))
    }
}

private fun JSONObject.legacyListing(): Publication {
    val author = optJSONObject("author")
    val cook = PublicCook(if (author == null || author.isNull("id")) "" else author.id(),
        author?.text("name", 256).orEmpty().ifBlank { "Community cook" })
    return Publication(id(), optInt("revision", 0).coerceAtLeast(0), cook, required("title", 500), text("description", 10000),
        strings("tags"), rows("ingredients", 200) { it.required("name", 500) }, "",
        0, 0, 0, number("totalTimeMinutes")?.roundToInt(), null)
}

private fun JSONObject.tipRows() = rows("tips", 100) {
    PublicTip(it.getJSONObject("author").cook(), it.getInt("rating").also { n -> require(n in 1..5) },
        it.text("tip"), it.text("id", 256), (it.opt("createdAt") as? String)?.let { date ->
            // Missing or invalid dates on older servers must not hide an otherwise usable tip.
            if (date.length in 20..40 && date.first().isDigit())
                runCatching { Instant.parse(date).toEpochMilli() }.getOrNull()
            else null
        })
}
internal fun JSONObject.nextCursor(previous: String?) = text("cursor", 16384).takeIf { it.isNotEmpty() && it != previous }
private fun JSONObject.page(cursor: String?) = CommunityPage(rows("recipes", 50) { it.listing() }, nextCursor(cursor))

internal class CommunitySocial(val viewer: String, private val post: suspend (String, JSONObject) -> JSONObject) {
    suspend fun following(cursor: String?) = post("v2/feed/following", JSONObject().put("limit", 20)
        .apply { if (cursor != null) put("cursor", cursor) }).page(cursor)

    suspend fun follow(cook: PublicCook, following: Boolean): PublicCook {
        require(!cook.own && cook.id != viewer)
        val result = post("v2/follow", JSONObject().put("userId", cook.id).put("following", following))
        return cook.copy(followed = result.getBoolean("following"), followers = result.getInt("followerCount"))
    }

    suspend fun like(listing: Publication): Publication {
        val result = post("v2/like", JSONObject().put("id", listing.id).put("liked", !listing.liked))
        return listing.copy(liked = result.getBoolean("liked"), likes = result.getInt("likeCount"))
    }

    suspend fun rate(data: PublishedRecipe, made: Made?): PublishedRecipe {
        val current = requireNotNull(data.viewer)
        require(!current.own && data.listing.author.id != viewer)
        val body = JSONObject().put("id", data.listing.id)
        if (made != null) {
            require(made.rating in 1..5 && made.tip.characters() <= 280)
            body.put("rating", made.rating)
            if (made.tip.isNotBlank()) body.put("tip", made.tip.trim())
        } else require(current.made != null)
        val result = post(if (made == null) "v2/made/delete" else "v2/made", body)
        val updated = data.listing.copy(made = result.getInt("madeCount"),
            rating = result.optDouble("rating").takeIf { it in 1.0..5.0 })
        // Drop the old tip immediately even if the subsequent refresh fails.
        return data.copy(listing = updated, viewer = current.copy(made = made),
            tips = data.tips.filterNot { it.author.id == viewer })
    }
}

// The transport may add the selected Community account. No household data
// or local matching results are included in requests.
internal class CommunityClient(val origin: String, private val cache: File, val social: CommunitySocial? = null,
    private val publicTransport: CommunityTransport? = null,
    val server: ServerCommunity? = null,
    legacy: Boolean = false,
    private val get: suspend (HttpUrl) -> JSONObject = { JSONObject(RecipeWeb.json(it)) }) {
    private val mode = MutableStateFlow(legacy)
    val compatibility = mode.asStateFlow()
    val legacy get() = mode.value
    @Volatile private var modern = false

    private val base = if (server == null) {
        requireNotNull(RecipeWeb.link(origin)).also { require(communityOrigin(origin) == origin) }
    } else {
        require(origin == server.origin && publicTransport == null)
        null
    }
    private fun path(vararg components: String) = checkNotNull(base).newBuilder().addPathSegments("api/v2").apply {
        components.forEach {
            require(it.matches(Regex("[A-Za-z0-9_-]+")))
            addPathSegment(it)
        }
    }
    // A missing cook, tag or recipe is not evidence of an old API.
    // Probe an unfiltered feed before switching. Never fall back on denial,
    // bad JSON, rate limits, timeout or a transient service failure.
    private suspend fun missingFeed(): Boolean {
        if (server != null || modern) return false
        return try {
            get(path("recipes").addQueryParameter("limit", "1").build()).getJSONArray("recipes")
            modern = true
            false
        } catch (_: MissingJsonEndpoint) { !modern }
    }

    private fun v1() = checkNotNull(base).newBuilder().addPathSegments("api/v1/recipes")

    suspend fun revisions(ids: Collection<String>): Map<String, Int> {
        if (legacy) return emptyMap()
        val found = mutableMapOf<String, Int>()
        for (batch in ids.distinct().sorted().chunked(100)) {
            require(batch.all { it.matches(Regex("[A-Za-z0-9_-]{1,256}")) })
            val result = try {
                get(path("revisions").addQueryParameter("ids", batch.joinToString(",")).build()).getJSONObject("revisions")
            } catch (e: MissingJsonEndpoint) {
                if (missingFeed()) return emptyMap()
                throw e
            }
            for (id in batch) {
                require(result.has(id))
                if (result.isNull(id)) continue
                val revision = result.get(id) as Number
                val number = revision.toInt()
                require(number > 0 && number.toDouble() == revision.toDouble())
                found[id] = number
            }
        }
        return found
    }

    fun countSave(id: String, config: CommunityConfig): Int? {
        if (legacy) return null
        val transport = publicTransport ?: return null
        if (config.origin != origin || !config.accepted(origin)) return null
        return CommunityAccess(origin, transport).recordSave(id, config.clientKey(origin, "save"))
    }

    suspend fun page(feed: Feed, cursor: String? = null, limit: Int = 20): CommunityPage {
        require(limit in 1..50)
        if (feed.sort == "pantry") {
            if (feed.search.isNotBlank() || feed.author.isNotBlank()) return page(feed.copy(sort = "new"), cursor, limit)
            return if (cursor == null) pantryCandidates(feed.tag) else CommunityPage(emptyList(), null)
        }
        if (legacy) {
            if (cursor != null) return CommunityPage(emptyList(), null)
            val page = server?.legacyFeed(feed) ?: get(v1().addQueryParameter("search", feed.search.trim())
                .addQueryParameter("limit", "50").build())
            val rows = page.rows("recipes", 50) {
                (if (server == null) it.legacySnapshot() else it).legacyListing()
            }.filter {
                when {
                    feed.search.isNotBlank() -> true
                    feed.author.isNotBlank() -> it.author.id == feed.author
                    feed.tag.isNotBlank() -> it.tags.any { tag -> tag.equals(feed.tag, ignoreCase = true) }
                    else -> true
                }
            }
            return CommunityPage(rows, null)
        }
        if (feed.sort == "following") {
            require(feed.search.isEmpty() && feed.author.isEmpty() && feed.tag.isEmpty())
            return requireNotNull(social).following(cursor)
        }
        server?.let { return it.feed(feed, cursor).page(cursor) }
        val url = path("recipes").addQueryParameter("limit", limit.toString())
        if (feed.search.isNotBlank()) url.addQueryParameter("search", feed.search.trim())
        else {
            url.addQueryParameter("sort", feed.sort)
            if (feed.author.isNotBlank()) url.addQueryParameter("author", feed.author)
            else if (feed.tag.isNotBlank()) url.addQueryParameter("tag", feed.tag)
        }
        if (!cursor.isNullOrEmpty()) url.addQueryParameter("cursor", cursor)
        return try {
            get(url.build()).page(cursor).also { modern = true }
        } catch (e: MissingJsonEndpoint) {
            if (cursor != null || !missingFeed()) throw e
            mode.value = true
            page(feed)
        }
    }
    suspend fun tips(id: String, cursor: String? = null): TipPage {
        server?.let {
            val response = it.tips(id, cursor)
            return TipPage(response.tipRows(), response.nextCursor(cursor))
        }
        val url = path("recipes", id, "tips").addQueryParameter("limit", "50")
        if (cursor != null) url.addQueryParameter("cursor", cursor)
        val response = get(url.build())
        return TipPage(response.tipRows(), response.nextCursor(cursor))
    }
    suspend fun tags() = (server?.tags() ?: get(path("tags").build())).rows("tags", 100) { it.required("tag") to it.getInt("count") }
    suspend fun cook(id: String) = (server?.cook(id) ?: get(path("cooks", id).build())).cook().also { require(it.id == id) }

    suspend fun detail(id: String): PublishedRecipe {
        require(CommunityLink.validId.matches(id))
        val response = if (legacy) server?.legacyDetail(id) ?: get(v1().addPathSegment(id).build()).legacySnapshot()
            else try {
                server?.detail(id) ?: get(path("recipes", id).addQueryParameter("photo", "inline").build())
            } catch (e: MissingJsonEndpoint) {
                if (!missingFeed()) throw e
                mode.value = true
                return detail(id)
            }
        val listing = if (legacy) response.legacyListing() else response.listing().copy(
            pantry = if (server != null) response.serverPantry() else null)
        require(listing.id == id && !response.optBoolean("removed"))
        val snap = if (legacy) response else response.getJSONObject("snapshot")
        require((legacy && !snap.has("version")) || snap.getInt("version") == 1)
        val recipe = Recipe(title = snap.required("title", 500), summary = snap.text("description", 10000),
            servings = snap.number("servings")?.roundToInt()?.coerceAtLeast(1),
            totalTimeMinutes = snap.number("totalTimeMinutes")?.roundToInt(), tags = snap.strings("tags"),
            sourceURL = snap.text("sourceUrl").takeIf { RecipeWeb.link(it) != null }.orEmpty(),
            communityAuthor = listing.author.name,
            ingredients = snap.rows("ingredients", 200) {
                Ingredient(it.required("name", 500), it.number("quantity"), it.text("unit", 128), it.text("note", 1000))
            }, steps = snap.rows("steps", 200) { RecipeStep(it.required("text", 8000)) })
        require(RecipeCodec.encode(recipe).toByteArray().size <= 500_000)
        if ((legacy || social?.viewer != listing.author.id) && (CommunityContent.hidden(listing) || CommunityContent.hidden(recipe)))
            throw FilteredPublication()
        val image = (snap.opt("photoDataUrl") as? String)?.let {
            try {
                require(it.startsWith("data:image/") && it.substringBefore(',').endsWith(";base64"))
                val bytes = Base64.decode(it.substringAfter(','), Base64.DEFAULT)
                PhotoCodec.fromStream(bytes.inputStream(), cache)
            } catch (_: Exception) { null }
        }
        val serverId = if (!legacy && server != null && response.getBoolean("saved")) response.required("savedRecipeId") else null
        val tips = if (legacy || response.isNull("tips")) emptyList() else response.tipRows()
        val viewer = response.optJSONObject("viewer")?.takeUnless { legacy }?.let { flags ->
            RecipeViewer(flags.getBoolean("following"), flags.getBoolean("own"),
                flags.optJSONObject("made")?.let {
                    Made(it.getInt("rating").also { n -> require(n in 1..5) }, it.text("tip"))
                })
        }
        return PublishedRecipe(origin, listing, recipe, image, tips, viewer,
            listing.photo.isNotEmpty() || !snap.isNull("photoDataUrl"), serverId, legacy)
    }
}

internal fun SQLiteDatabase.addCommunityLinks() {
    execSQL("""CREATE TABLE community_links (origin TEXT NOT NULL, remote TEXT NOT NULL,
        revision INTEGER NOT NULL, recipe TEXT NOT NULL UNIQUE, PRIMARY KEY(origin, remote))""")
    execSQL("""CREATE TRIGGER unlink_community AFTER DELETE ON recipes BEGIN
        DELETE FROM community_links WHERE recipe=OLD.id; END""")
}

internal fun KitchenStore.communityLinks(): Map<Pair<String, String>, String> =
    readableDatabase.rawQuery("SELECT origin,remote,recipe FROM community_links", null).use {
        buildMap { while (it.moveToNext()) put(it.getString(0) to it.getString(1), it.getString(2)) }
    }

// Local attribution survives edits. Repeated saves open that copy, even if a
// later community revision is available. Only the recipe enters sync.
internal fun KitchenStore.copyPublication(detail: PublishedRecipe): String = writableDatabase.transaction {
    val entry = detail.listing
    val existing = communityLinks()[detail.origin to entry.id]
    if (existing != null) return@transaction existing
    val copy = detail.recipe.copy(id = newId(), photo = detail.image?.let { photos.stage(it) })
    importRecipe(copy, null)
    execSQL("INSERT INTO community_links(origin,remote,revision,recipe,author) VALUES(?,?,?,?,?)",
        arrayOf<Any>(detail.origin, entry.id, entry.revision, copy.id, entry.author.id))
    copy.id
}
