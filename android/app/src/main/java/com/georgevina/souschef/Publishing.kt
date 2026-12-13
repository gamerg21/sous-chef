package com.georgevina.souschef

import android.content.SharedPreferences
import android.graphics.Bitmap
import android.util.Base64
import androidx.core.content.edit
import androidx.core.graphics.scale
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

private fun digest(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
    .joinToString("") { "%02x".format(it) }

internal data class Publisher(val origin: String, val cook: String) {
    val key by lazy { digest("$origin\u0000$cook") }
}

internal val AccountState.publisher get() = profile?.let { Publisher(origin, it.id) }

internal data class ShareSource(val kitchen: String, val recipe: String) {
    val localKey by lazy { digest("$kitchen\u0000$recipe") }
    // Shared CloudKit UUIDs use the same preimage as iOS PublishPayload.
    // Local drafts and development fixtures have separate namespaces.
    fun sourceKey(productionHousehold: Boolean): String =
        if (productionHousehold) digest("sous-chef-ios:${recipe.lowercase()}")
        else digest("sous-chef-android:$localKey")
}

internal enum class ShareVisibility(val label: String, val value: String) {
    Public("Public", "public"), Unlisted("Unlisted", "unlisted")
}

internal data class ShareReceipt(val id: String, val visibility: ShareVisibility, val revision: Int,
                                 val includePhoto: Boolean, val includeUrl: Boolean)
internal data class ShareEvent(val operation: String, val id: String, val visibility: ShareVisibility?)

// Store only opaque references, separately from saved copies and private
// recipe sync. A change of service, cook or kitchen cannot reuse an old ID.
internal class PublicationLinks(private val prefs: SharedPreferences) {
    private fun prefix(owner: Publisher) = "publishing.${owner.key}."
    private fun rules(owner: Publisher) = "rules-v1.${owner.key}"
    fun agreed(owner: Publisher) = prefs.getBoolean(rules(owner), false)
    fun agree(owner: Publisher) = prefs.edit { putBoolean(rules(owner), true) }

    fun lookup(owner: Publisher, source: ShareSource): ShareReceipt? {
        val value = prefs.getString(prefix(owner) + source.localKey, null) ?: return null
        return runCatching {
            val row = JSONObject(value)
            ShareReceipt(row.id(), ShareVisibility.valueOf(row.required("visibility")), row.getInt("revision"),
                row.getBoolean("photo"), row.getBoolean("url"))
        }.getOrNull()
    }

    fun record(owner: Publisher, source: ShareSource, receipt: ShareReceipt) {
        val row = JSONObject().put("id", receipt.id).put("visibility", receipt.visibility.name)
            .put("revision", receipt.revision).put("photo", receipt.includePhoto).put("url", receipt.includeUrl)
        prefs.edit { putString(prefix(owner) + source.localKey, row.toString()) }
    }

    fun forget(owner: Publisher, id: String? = null) {
        val all = prefs.all
        prefs.edit {
            for ((key, value) in all) {
                if (key.startsWith(prefix(owner)) &&
                    (id == null || runCatching { JSONObject(value.toString()).id() }.getOrNull() == id)) remove(key)
            }
            if (id == null) remove(rules(owner))
        }
    }
}

private fun communityJpeg(bytes: ByteArray): String {
    // Re-encode just the pixels. Never send the original file's metadata.
    val original = runCatching { PhotoCodec.decode(bytes, 1200) }.getOrNull()
        ?: throw CommunityProblem("Couldn’t load this photo. Replace it or share without a photo.")
    try {
        for ((limit, quality) in listOf(1200 to 75, 900 to 65, 640 to 55)) {
            val scale = minOf(1.0, limit.toDouble() / maxOf(original.width, original.height))
            val image = if (scale == 1.0) original else original.scale(
                (original.width * scale).roundToInt().coerceAtLeast(1),
                (original.height * scale).roundToInt().coerceAtLeast(1), true)
            val output = ByteArrayOutputStream()
            try {
                if (!image.compress(Bitmap.CompressFormat.JPEG, quality, output)) continue
                val url = "data:image/jpeg;base64," + Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
                if (url.length <= 500_000) return url
            } finally { if (image !== original) image.recycle() }
        }
    } finally { original.recycle() }
    throw CommunityProblem("This photo is too large. Choose a smaller photo or share without it.")
}

internal fun Recipe.publicSourceUrl(): String? = sourceURL.trim().takeIf {
    (it.startsWith("https://") || it.startsWith("http://")) && RecipeWeb.link(it) != null
}

// Build the documented v1 fields explicitly. RecipeCodec includes private
// notes, stock mappings, local IDs, timestamps and nutrition.
internal fun publicSnapshot(recipe: Recipe, photo: ByteArray?, includeUrl: Boolean): JSONObject = with(recipe) {
    val heading = title.trim()
    if (heading.length !in 1..200 || steps.size > 200 || ingredients.size > 200 || tags.size > 30)
        throw CommunityProblem("Use a title of up to 200 characters, 30 tags, 200 ingredients and 200 steps.")
    JSONObject().apply {
        put("version", 1)
        put("title", heading)
        if (summary.isNotBlank()) put("description", summary.trim())
        put("tags", JSONArray(tags.map { it.trim() }.filter { it.isNotEmpty() }))
        servings?.takeIf { it in 1..100000 }?.let { put("servings", it) }
        totalTimeMinutes?.takeIf { it in 1..1000000 }?.let { put("totalTimeMinutes", it) }
        if (includeUrl) publicSourceUrl()?.let { put("sourceUrl", it) }
        if (photo != null) put("photoDataUrl", communityJpeg(photo))
        val lines = JSONArray()
        for (part in ingredients) if (part.name.isNotBlank()) {
            lines.put(JSONObject().apply {
                put("name", part.name.trim())
                part.quantity?.takeIf { it.isFinite() && it > 0 && it <= 1e9 }?.let { put("quantity", it) }
                if (part.unit.isNotBlank()) put("unit", part.unit.trim())
                if (part.note.isNotBlank()) put("note", part.note.trim())
            })
        }
        put("ingredients", lines)
        val directions = JSONArray()
        for (step in steps) if (step.text.isNotBlank()) directions.put(JSONObject().put("text", step.text.trim()))
        put("steps", directions)
        if (toString().length > 750_000) throw CommunityProblem("Shorten the recipe or share without a photo.")
    }
}

internal data class ShareDraft(
    val source: ShareSource, val recipe: Recipe, val visibility: ShareVisibility,
    val includePhoto: Boolean, val includeUrl: Boolean, val productionHousehold: Boolean
) {
    fun payload(previous: ShareReceipt?, photo: ByteArray?): JSONObject {
        require(source.recipe == recipe.id)
        if (includePhoto && recipe.photo != null && (photo == null || photoDigest(photo) != recipe.photo))
            throw CommunityProblem("Couldn’t load the recipe photo. Try again or share without it.")
        val body = JSONObject().put("sourceKey", source.sourceKey(productionHousehold))
            .put("visibility", visibility.value)
            .put("snapshot", publicSnapshot(recipe, photo.takeIf { includePhoto }, includeUrl))
        if (previous != null) body.put("id", previous.id)
        if (body.toString().toByteArray().size > 800_000)
            throw CommunityProblem("Shorten the recipe or share without a photo.")
        return body
    }
}

internal data class OwnedRecipe(val listing: Publication, val visibility: String, val removed: Boolean,
                                val review: Boolean) {
    val status get() = when {
        removed -> "Removed by a moderator"
        review -> "Under review"
        visibility == "public" -> "Public"
        visibility == "unlisted" -> "Unlisted"
        else -> "Not shared"
    }
    val canRemove get() = !removed && visibility != "private"
    val visible get() = canRemove && !review
    val link get() = listing.shareUrl.takeIf { visible }
}

internal data class OwnedPage(val rows: List<OwnedRecipe>, val cursor: String?)

internal suspend fun CommunityAccount.myRecipes(owner: Publisher, cursor: String?): OwnedPage {
    val result = post(owner.origin, owner.cook, "v2/me/recipes", JSONObject().apply {
        if (cursor != null) put("cursor", cursor)
    })
    return result.ownedPage(owner.cook, cursor)
}

internal fun JSONObject.ownedPage(cook: String, cursor: String?): OwnedPage {
    val rows = rows("recipes", 100) {
        val item = it.listing()
        require(item.author.id == cook)
        val visibility = it.required("visibility")
        require(visibility in setOf("public", "unlisted", "private"))
        OwnedRecipe(item, visibility, it.getBoolean("removed"), it.getBoolean("underReview"))
    }
    return OwnedPage(rows.filter { it.visibility != "private" || it.removed || it.review }, nextCursor(cursor))
}
