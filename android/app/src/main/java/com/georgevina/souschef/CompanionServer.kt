package com.georgevina.souschef

import android.content.Context
import java.io.IOException

internal sealed interface ServerCommand {
    class Connect(val address: String, val email: String, val password: String, val create: Boolean,
                  val name: String, val confirmedHttp: String? = null) : ServerCommand
    class Open(val home: ServerHome) : ServerCommand
    class Automatic(val homeId: String, val enabled: Boolean, val background: Boolean = false) : ServerCommand
    class Cook(val recipe: Recipe, val session: CookSession, val plan: CookingPlan) : ServerCommand
    data object ReviewImport : ServerCommand
    class ConfirmImport(val expected: ServerImportReview) : ServerCommand
    data object CancelImport : ServerCommand
    data object CheckCook : ServerCommand
    data object Sync : ServerCommand
    data object Refresh : ServerCommand
    data object Disconnect : ServerCommand
    data object Restore : ServerCommand
}

internal data class ServerStatus(
    val loaded: Boolean = false, val host: String? = null, val email: String? = null,
    val selected: ServerHome? = null, val homes: List<ServerHome> = emptyList(),
    val refreshed: Long? = null, val message: String? = null, val damaged: Boolean = false,
    val automatic: Boolean = false, val syncing: Boolean = false, val needsAttention: Boolean = false,
    val importReview: ServerImportReview? = null, val background: Boolean = false
)

// Called only on the kitchen's serialized I/O path. An active CloudKit
// household cannot be used as either source or destination.
internal class CompanionServer(private val context: Context, private val vault: ServerVault =
    ServerVault(EncryptedAccountFile(context, "kitchen-server-v1")),
    private val writer: (ServerSession) -> ServerWriter = { CompanionClient(it) }) {
    fun restore(store: KitchenStore): ServerStatus {
        val session = try { vault.load() } catch (_: Exception) {
            return ServerStatus(true, damaged = true, message = "Couldn’t unlock the saved session. Disconnect before signing in again.")
        }
        val home = if (store.source is ServerKey) store.serverHome() else null
        if (session != null && home != null && session.key(home) != store.source)
            return ServerStatus(true, damaged = true, message = "The saved session belongs to a different kitchen. Disconnect to continue.")
        return ServerStatus(true, session?.base?.toString(), session?.email, selected = home,
            refreshed = if (store.source is ServerKey) store.lastServerRefresh() else null,
            automatic = session != null && home != null && store.scopeId in session.automatic,
            background = session != null && home != null && store.scopeId in session.background)
    }

    // Listing the account's kitchens never exchanges records or settles an
    // interrupted batch. Discard a response if the account changed meanwhile.
    fun availableHomes(key: ServerKey, selected: ServerHome): List<ServerHome> {
        val api = checkedWriter(key, selected)
        val homes = api.homes()
        val active = vault.load() ?: throw ServerSessionEnded()
        if (active.key(selected) != key || active.token != api.session.token) throw ServerSessionEnded()
        return homes
    }

    fun run(command: ServerCommand, original: KitchenStore, rules: Placement,
            activate: (KitchenStore) -> Unit): ServerStatus {
        require(original.household == null)
        require(command !is ServerCommand.Cook && command != ServerCommand.CheckCook)
        if (command == ServerCommand.Restore) return restore(original)
        if (command is ServerCommand.Automatic) {
            val session = vault.load() ?: throw ServerSessionEnded()
            val home = requireNotNull(original.serverHome())
            require(home.id == command.homeId && original.source == session.key(home))
            val allowed = if (command.enabled) session.automatic + original.scopeId else session.automatic - original.scopeId
            if (command.background) require(command.enabled && original.scopeId in session.automatic && session.base.isHttps)
            val background = if (command.background) session.background + original.scopeId else session.background - original.scopeId
            vault.save(ServerSession(session.base, session.email, session.token, allowed, session.confirmedHttp, background))
            return restore(original)
        }
        if (command == ServerCommand.Disconnect) {
            val old = runCatching { vault.load() }.getOrNull()
            vault.clear()
            val ended = old == null || runCatching { CompanionClient(old).signOut() }.isSuccess
            if (original.source != null) open(KitchenStore(context), activate)
            return ServerStatus(true, message = if (ended) "Disconnected. Your local kitchen is open."
                else "Disconnected on this device. The server couldn’t confirm sign-out.")
        }
        val connecting = command is ServerCommand.Connect
        val client = if (command is ServerCommand.Connect) {
            check(vault.load() == null)
            // After expiry the encrypted session is gone, but the database
            // still identifies the exact server, account and household.
            if (original.source is ServerKey) {
                val cached = original.serverHome()
                val base = serverAddress(command.address)
                if (command.create || cached == null || base == null ||
                    serverKey(base.toString(), command.email.trim().lowercase(), cached) != original.source)
                    throw ServerIssue("Use the original server address and email for this kitchen. Disconnect to use a different account.")
            }
            CompanionClient.authenticate(command.address, command.email, command.password, command.create, command.name,
                command.confirmedHttp)
        } else CompanionClient(vault.load() ?: throw ServerSessionEnded())
        var saved = false
        try {
            val homes = client.homes()
            val session = client.session
            val home = when {
                command is ServerCommand.Open -> homes.singleOrNull { it.id == command.home.id }
                original.source is ServerKey -> homes.singleOrNull { session.key(it) == original.source }
                else -> homes.firstOrNull { it.current } ?: homes.first()
            }
            if (home == null && connecting)
                throw ServerIssue("This account no longer has access to the selected kitchen. Your offline copy is still here. Disconnect to choose another kitchen.")
            if (home == null) return ServerStatus(true, session.base.toString(), session.email, homes = homes,
                message = "The selected kitchen is unavailable. Choose a kitchen you still belong to.")
            val key = session.key(home)
            val target = if (key == original.source) original else KitchenStore(context, key)
            try {
                val upload = command == ServerCommand.Sync
                if (upload) require(target === original && original.source is ServerKey)
                ServerSync(client, home).run(target, rules, upload)
                val result = ServerStatus(true, session.base.toString(), session.email, home, homes, target.lastServerRefresh(),
                    message = if (upload) "Synced with ${home.name}." else null, automatic = key.database in session.automatic,
                    background = key.database in session.background)
                if (connecting) {
                    vault.save(session)
                    saved = true
                }
                activate(target)
                return result
            } catch (error: Exception) {
                if (target !== original) target.close()
                throw error
            }
        } catch (error: Exception) {
            if (connecting) runCatching { client.signOut() }
            if (saved || (!connecting && error is ServerSessionEnded)) vault.clearIfCurrent(client.session)
            throw error
        }
    }

    // Automatic sync never switches databases or signs in. Check the actual
    // saved session and selected kitchen again before using any offline data.
    suspend fun automatic(store: KitchenStore, rules: Placement, background: Boolean = false, publish: ServerPublish) =
        withActiveKitchen(store, automatic = true, background = background) {
            it.exchange(store, rules, true, publish)
        }

    // Reopen the encrypted session per request. A Community screen
    // never retains the kitchen cookie after a disconnect.
    internal fun checkedWriter(key: ServerKey, home: ServerHome): ServerWriter {
        val session = vault.load() ?: throw ServerSessionEnded()
        if (session.key(home) != key) throw ServerIssue("Choose the server kitchen again.")
        return writer(session)
    }

    fun previewIdea(key: ServerKey, home: ServerHome): IdeaPreview {
        val result = checkedWriter(key, home).rows(home, "recipeIdeas:preview")
        return IdeaPreview.read(key, home, result)
    }

    suspend fun generateIdea(preview: IdeaPreview, preferences: String): Recipe {
        val api = checkedWriter(preview.key, preview.home)
        val result = api.generateIdea(preview.request(preferences))
        return preview.draft(result)
    }

    suspend fun importLocal(store: KitchenStore, rules: Placement, command: ServerCommand): ServerStatus {
        var review: ServerImportReview? = null
        var message: String? = null
        val status = withActiveKitchen(store, automatic = false) { sync ->
            KitchenStore(context).use { local ->
                val importer = sync.importer(local, store)
                when (command) {
                    ServerCommand.ReviewImport -> review = importer.review()
                    is ServerCommand.ConfirmImport -> {
                        val batch = command.expected
                        importer.confirm(batch, rules)
                        message = "Import complete in ${batch.home}. ${batch.added} added · ${batch.matched} matched." +
                            if (batch.remaining > 0) " Review the next batch to continue (${batch.remaining} left)." else ""
                    }
                    else -> error("Unexpected import command")
                }
            }
        }
        return status.copy(importReview = review, message = message)
    }

    suspend fun cook(store: KitchenStore, rules: Placement, command: ServerCommand): ServerStatus =
        withActiveKitchen(store, automatic = false) { sync ->
            when (command) {
                is ServerCommand.Cook -> sync.cook(store, rules, command.recipe, command.session, command.plan)
                ServerCommand.CheckCook -> {
                    require(store.serverCookState() != ServerCookState.None)
                    sync.exchange(store, rules, false) { apply -> apply() }
                }
                ServerCommand.Refresh, ServerCommand.Sync -> {
                    require(store.editableCook()?.showing == false && store.serverCookState() == ServerCookState.None)
                    sync.exchange(store, rules, command == ServerCommand.Sync) { apply -> apply() }
                }
                else -> error("Unexpected cooking command")
            }
        }

    private suspend fun withActiveKitchen(store: KitchenStore, automatic: Boolean, background: Boolean = false,
                                          exchange: suspend (ServerSync) -> Unit): ServerStatus {
        val session = vault.load() ?: throw ServerSessionEnded()
        val home = requireNotNull(store.serverHome())
        require(store.source == session.key(home))
        val enabled = store.scopeId in session.automatic
        if (automatic) require(enabled)
        if (background) {
            if (store.scopeId !in session.background || store.serverCookState() != ServerCookState.None ||
                store.cookSession()?.keep == true || store.nextImport() != null ||
                store.amountReviews().isNotEmpty() || store.checkoutReviews().isNotEmpty() || store.recipeReviews().isNotEmpty()) throw ServerDeferred()
        }
        val api = writer(session)
        val client = if (background && api is CompanionClient)
            CompanionClient(session, kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]) else api
        try {
            val homes = client.homes()
            val current = homes.singleOrNull { it.id == home.id }
                ?: throw ServerIssue("This kitchen is no longer available. Choose another kitchen in Settings.")
            exchange(ServerSync(client, current))
            return ServerStatus(true, session.base.toString(), session.email, current, homes,
                store.lastServerRefresh(), automatic = enabled, background = store.scopeId in session.background)
        } catch (error: ServerSessionEnded) {
            vault.clearIfCurrent(session)
            throw error
        }
    }

    private fun open(store: KitchenStore, activate: (KitchenStore) -> Unit) {
        try { activate(store) } catch (error: Exception) { store.close(); throw error }
    }
}

internal fun serverError(error: Exception) = when (error) {
    is StalePlan -> "Your kitchen changed. Review the ingredients and servings again."
    is ServerSessionEnded -> "Your server session ended. Sign in again. Your offline copy is still here."
    is ServerIssue -> error.explanation
    is javax.net.ssl.SSLException -> "Couldn’t verify a secure connection. Check the server address and its HTTPS certificate."
    is IOException -> "Can’t reach this server. Check the address and connection. Your offline data is still here."
    else -> "Couldn’t open this server kitchen. Check that the server is up to date and try again."
}
