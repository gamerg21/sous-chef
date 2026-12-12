package com.georgevina.souschef

import java.io.IOException
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

internal const val IDEA_LIMIT = 1000
internal const val IDEA_HINT = "Check amounts, allergens and cooking times before cooking."

internal data class IdeaPreview(
    val key: ServerKey, val home: ServerHome, val revision: String,
    val provider: String, val model: String, val count: Int
) {
    val engine get() = when (provider) {
        "openai" -> "OpenAI"
        "anthropic" -> "Anthropic"
        "google" -> "Google AI"
        else -> error("Unsupported provider")
    }

    fun request(preferences: String): JSONObject {
        require(preferences.length <= IDEA_LIMIT)
        return JSONObject().put("householdId", home.id).put("revision", revision)
            .put("preferences", preferences.trim())
    }

    fun draft(reply: JSONObject): Recipe {
        require(reply.required("householdId") == home.id && reply.required("revision") == revision &&
            reply.required("provider") == provider && reply.required("model", 120) == model)
        val data = reply.getJSONObject("draft")
        val ingredients = data.rows("ingredients", 40) {
            Ingredient(it.required("name", 200), it.amount("quantity", 100000), it.required("unit", 80))
        }
        val steps = data.rows("steps", 40) { RecipeStep(it.required("text", 2000)) }
        require(ingredients.isNotEmpty() && steps.isNotEmpty())
        return Recipe(title = data.required("title", 200),
            summary = if (data.isNull("description")) "" else data.required("description", 2000),
            servings = data.amount("servings", 100).toInt().coerceAtLeast(1),
            totalTimeMinutes = data.amount("totalTimeMinutes", 1440).toInt().coerceAtLeast(1),
            ingredients = ingredients, steps = steps,
            notes = "Drafted by $engine ($model) on your Sous Chef server. Check it before cooking.")
    }

    companion object {
        fun read(key: ServerKey, home: ServerHome, result: JSONObject): IdeaPreview {
            require(result.required("householdId") == home.id)
            val revision = result.required("revision")
            require(revision.matches(Regex("[0-9a-f]{64}")))
            val provider = result.required("provider")
            require(provider in setOf("openai", "anthropic", "google"))
            val count = result.amount("count", 100)
            require(count % 1 == 0.0)
            return IdeaPreview(key, home.copy(name = result.required("name")), revision,
                provider, result.required("model", 120), count.toInt())
        }
    }
}

private fun JSONObject.amount(field: String, max: Int) =
    requireNotNull(opt(field) as? Number).toDouble().also { require(it > 0 && it <= max) }

internal fun ideaError(e: Exception): String = when (e) {
    is CancellationException -> throw e
    is ServerSessionEnded -> "Sign in again under Settings → Companion server."
    is ServerIssue -> e.explanation
    is IOException -> "Can’t reach the server. Check your connection. Saved recipes still work offline."
    else -> "Couldn’t verify this recipe idea. Refresh and try again."
}

// Do not include raw provider responses, preferences or account details in errors.
internal fun ideaProblem(message: String?) = ServerIssue(when (message) {
    "Unknown operation" -> "Update your Sous Chef server to use recipe ideas."
    "Choose a provider, API key, and model in Integrations first." ->
        "Set up a provider, key and model in Integrations on your Sous Chef server."
    "Add a few pantry items first." -> "Add pantry items and sync them to this kitchen first."
    "Pantry ideas currently supports kitchens with up to 100 inventory batches." ->
        "Recipe ideas support up to 100 pantry batches."
    "Your kitchen has requested several drafts. Wait a minute before trying again." ->
        "This kitchen reached its draft limit. Wait a minute and try again."
    "Recipe idea review changed" -> "The pantry or provider changed. Refresh and review the details again."
    "Permission denied" -> "You no longer have access to this kitchen."
    "The provider rejected this key or model. Check Integrations.",
    "The saved provider key cannot be opened. Reconfigure it in Integrations." ->
        "Check the provider key and model in Integrations on your server."
    "The provider rate limit or credit limit was reached. Check your provider account." ->
        "The provider has reached its rate or credit limit."
    else -> "The server couldn’t provide a recipe idea. Check Integrations or try again later."
})
