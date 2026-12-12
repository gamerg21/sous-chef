package com.georgevina.souschef

import org.json.JSONObject

enum class ServerCookState { None, Unconfirmed, Refreshing }

internal fun KitchenStore.serverCookState(): ServerCookState {
    if (source !is ServerKey) return ServerCookState.None
    val pending = readableDatabase.serverPending()?.let(::JSONObject) ?: return ServerCookState.None
    return when {
        pending.has("refreshCook") -> ServerCookState.Refreshing
        pending.has("cook") -> ServerCookState.Unconfirmed
        else -> ServerCookState.None
    }
}

// Unlinked recipes and meals refer to creations earlier in this same batch.
internal fun KitchenStore.cookRequest(recipe: Recipe, session: CookSession, preview: CookingPlan,
                                      base: Map<String, ServerBase>): JSONObject {
    if (source !is ServerKey || session != cookSession() || !session.showing ||
        session.recipeId != recipe.id || session.added != null || session.serverToken != null ||
        recipes().singleOrNull { it.id == recipe.id } != recipe ||
        planner.plan(recipe.ingredients, items(), session.scale) != preview) throw StalePlan()
    val meal = session.mealId?.let { id ->
        meals().singleOrNull { it.id == id && it.recipeId == recipe.id &&
            it.cookedAt == null && it.scale(recipe) == session.scale } ?: throw StalePlan()
    }
    fun ref(id: String) = base[id]?.remoteId ?: id
    return JSONObject().put("token", newId()).put("recipe", ref(recipe.id))
        .put("meal", meal?.let { ref(it.id) }).put("scale", session.scale).put("addMissing", session.addMissing)
}

// The result and the receipt advance together. A different or dismissed
// cook session must never inherit an old acknowledgement.
internal fun KitchenStore.recordCookReceipt(cook: JSONObject, reply: JSONObject, applied: Boolean): String? {
    val token = cook.required("token")
    val added = if (applied) reply.getInt("shoppingChanges").also { require(it >= 0) } else null
    cookSession()?.takeIf { it.serverToken == token }?.let {
        updateSession(it.copy(added = added, touchedAt = System.currentTimeMillis(),
            serverToken = token.takeIf { applied }))
    }
    // Once the server has committed, only a download remains. Preserve that
    // fact through process death or a failed image download.
    return if (applied) JSONObject().put("refreshCook", token).toString() else null
}
