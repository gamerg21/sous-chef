package com.georgevina.souschef

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

internal data class ServerPublication(
    val key: ServerKey, val owner: Publisher, val service: String, val recipeId: String, val recipe: Recipe,
    val review: String, val remoteId: String?, val visibility: ShareVisibility?, val matches: Boolean
)

// Compare the exact values that the kitchen will send, including ingredient
// notes. Private edits, pantry links, timestamps and local UUIDs are irrelevant.
internal fun JSONObject.publicationReview(server: ServerCommunity, recipeId: String, recipe: Recipe,
                                         viewer: String): ServerPublication {
    val service = requireNotNull(communityOrigin(required("service", 2048)))
    val proof = required("review", 64).also { require(it.matches(Regex("[a-f0-9]{64}"))) }
    val id = if (isNull("remoteId")) null else required("remoteId").also { require(it.matches(Regex("[a-zA-Z0-9_-]+"))) }
    val level = if (id == null) null else when (optString("visibility", "public")) {
        "private" -> null
        "public" -> ShareVisibility.Public
        "unlisted" -> ShareVisibility.Unlisted
        else -> error("Unknown visibility")
    }
    val s = getJSONObject("snapshot")
    require(s.getInt("version") == 1 && !s.has("photoDataUrl"))
    fun JSONObject.string(name: String) = (opt(name) as? String).orEmpty()
    fun JSONObject.amount(name: String) = if (isNull(name)) null else getDouble(name)
    val tags = s.getJSONArray("tags")
    val ingredients = s.getJSONArray("ingredients")
    val steps = s.getJSONArray("steps")
    val same = s.getString("title") == recipe.title && s.string("description") == recipe.summary &&
        s.string("sourceUrl") == recipe.sourceURL && s.amount("servings") == recipe.servings?.toDouble() &&
        s.amount("totalTimeMinutes") == recipe.totalTimeMinutes?.toDouble() &&
        tags.length() == recipe.tags.size && recipe.tags.indices.all { tags.getString(it) == recipe.tags[it] } &&
        steps.length() == recipe.steps.size && recipe.steps.indices.all {
            steps.getJSONObject(it).getString("text") == recipe.steps[it].text
        } && ingredients.length() == recipe.ingredients.size && recipe.ingredients.indices.all {
            val line = ingredients.getJSONObject(it)
            val local = recipe.ingredients[it]
            line.getString("name") == local.name && line.amount("quantity") == local.quantity &&
                line.string("unit") == local.unit && line.string("note") == local.note
        }
    return ServerPublication(server.key, Publisher(server.origin, viewer), service, recipeId, recipe, proof, id, level, same)
}

internal data class ServerShareState(
    val key: ServerKey? = null, val owner: Publisher? = null, val operation: String = "",
    val busy: Boolean = false, val result: ShareEvent? = null, val message: String? = null
)

// Keep the operation alive across rotation. Neither the recipe nor image
// bytes are kept in the result. A restart never resends a publication.
internal class ServerPublishing(private val scope: CoroutineScope, private val config: CommunityConfig) {
    private val mutable = MutableStateFlow(ServerShareState())
    val state = mutable.asStateFlow()

    private fun start(route: ServerCommunity, owner: Publisher, operation: String,
                      action: suspend () -> ShareEvent) {
        if (mutable.value.busy) return
        require(owner.origin == route.origin && config.accepted(route.origin))
        val pending = ServerShareState(route.key, owner, operation)
        mutable.value = pending.copy(busy = true)
        scope.launch {
            try {
                val event = action()
                mutable.value = pending.copy(result = event.copy(operation = operation))
            } catch (e: CancellationException) {
                mutable.value = pending
                throw e
            } catch (e: Exception) {
                val message = when (e) {
                    is CommunityProblem -> e.reason
                    is ServerIssue -> e.explanation
                    else -> "Couldn’t confirm sharing. Check My shared recipes before trying again."
                }
                mutable.value = pending.copy(message = message)
            }
        }
    }

    fun publish(route: ServerCommunity, operation: String, review: ServerPublication, draft: ShareDraft,
                read: (String) -> ByteArray?, current: () -> Boolean) {
        require(config.publications.agreed(review.owner))
        start(route, review.owner, operation) { route.publish(review, draft, read, current) }
    }

    fun remove(route: ServerCommunity, operation: String, owner: Publisher, id: String) =
        start(route, owner, operation) { route.remove(owner.cook, id) }
}
