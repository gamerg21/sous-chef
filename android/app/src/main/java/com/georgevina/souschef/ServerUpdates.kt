package com.georgevina.souschef

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

// Kept separate from the direct publisher. Public IDs can repeat across
// services, and several server recipes can come from the same publication.
internal class ServerUpdates(
    private val scope: CoroutineScope,
    private val config: CommunityConfig,
    private val state: () -> KitchenState,
    private val route: (String) -> ServerCommunity?,
    private val commit: suspend (ServerCommunity, CopyUpdate, Boolean) -> String?
) : RecipeUpdates {
    private val status = MutableStateFlow(UpdateStatus())
    override val changes = status.asStateFlow()
    private var request: Job? = null
    private var lastCheck: Long? = null

    override fun refresh() = check(force = true)

    fun check(force: Boolean = false, now: Long = System.currentTimeMillis()) {
        val current = state()
        val selected = current.selected
        val server = route(selected)
        val origin = server?.origin.orEmpty()
        if (status.value.kitchen != selected || status.value.origin != origin) {
            request?.cancel()
            status.value = UpdateStatus(selected, origin)
            lastCheck = null
        }
        if (server == null || !config.accepted(origin) || status.value.checking || status.value.working != null) return
        val previous = lastCheck
        if (!force && previous != null && now >= previous && now - previous < 900_000L) return
        status.value = status.value.copy(checking = true, message = null, messageRecipe = null)
        request = scope.launch {
            try {
                val offers = server.updates()
                if (state().selected == selected && route(selected)?.origin == origin) {
                    status.value = UpdateStatus(selected, origin, offers = offers)
                    lastCheck = now
                } else status.value = UpdateStatus()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                lastCheck = null
                status.value = status.value.copy(checking = false,
                    message = "Couldn’t check the server for updates. Your saved recipes are still available.")
            }
        }
    }

    override fun resolve(update: CopyUpdate, replace: Boolean) {
        val before = status.value
        if (before.working != null || before.checking) return
        val current = state()
        val server = route(current.selected)
        if (current.busy || server == null || server.origin != before.origin || update !in before.pending(current, config)) {
            status.value = before.copy(message = "Your kitchen changed. Check for updates again.", messageRecipe = update.copy.recipe)
            return
        }
        val working = before.copy(working = update.copy.recipe, message = null, messageRecipe = null)
        status.value = working
        lastCheck = null
        scope.launch {
            try {
                val warning = commit(server, update, replace)
                if (status.value === working) status.value = before.copy(
                    offers = before.offers - requireNotNull(update.offer), message = warning,
                    messageRecipe = update.copy.recipe.takeIf { warning != null })
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (status.value === working) status.value = before.copy(messageRecipe = update.copy.recipe,
                    message = (e as? CommunityProblem)?.reason ?:
                    "Couldn’t confirm this change. Sync the kitchen and check for updates again.")
            }
        }
    }
}
