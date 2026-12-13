package com.georgevina.souschef

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl
import org.json.JSONObject

internal data class AccountState(
    val origin: String, val profile: PublicCook? = null, val moderator: Boolean = false,
    val busy: Boolean = false, val message: String? = null, val revision: Int = 0, val apple: AppleCommunity? = null
)

internal class CommunityAccount(
    private val config: CommunityConfig,
    private val vault: CommunityStorage,
    private val scope: CoroutineScope,
    private val transport: CommunityTransport = CommunityHttp
) {
    val links = config.publications
    private val lastShare = MutableStateFlow<ShareEvent?>(null)
    val share = lastShare.asStateFlow()
    private val mutex = Mutex()
    private val status = MutableStateFlow(AccountState(config.origin, busy = true))
    val state = status.asStateFlow()
    @Volatile private var connection: CommunityConnection? = null
    private val api get() = CommunityAccess(config.origin, transport)

    init {
        scope.launch(Dispatchers.IO) {
            mutex.withLock {
                try {
                    val restored = vault.load()
                    if (restored != null && restored.origin != config.origin) vault.clear()
                    else connection = restored
                    show()
                } catch (_: Exception) {
                    show("Can’t open the saved Community account. Sign in again.")
                }
            }
        }
    }

    private fun show(message: String? = null, changed: Boolean = false, apple: AppleCommunity? = null) {
        val active = connection
        status.value = AccountState(config.origin, active?.profile, active?.moderator == true,
            message = message, apple = apple, revision = status.value.revision + if (changed) 1 else 0)
    }

    private fun forget(message: String? = null) {
        lastShare.value = null
        connection = null
        try {
            vault.clear()
            show(message, true)
        } catch (_: Exception) {
            show("Couldn’t fully clear the saved account on this device.", true)
        }
    }

    private fun keep(value: CommunityConnection) {
        val previous = connection
        require(value.origin == config.origin && (previous == null || previous.profile.id == value.profile.id))
        try { vault.save(value) }
        catch (_: Exception) { throw CommunityProblem("Couldn’t save the connection on this device. Try again.") }
        connection = value
        show(changed = true)
    }

    // Account operations outlive a screen rotation. Only one may commit at a
    // time. The origin check also covers a click from an obsolete screen.
    private fun change(expected: String, pending: AppleCommunity? = null, action: () -> Unit) {
        val before = status.value
        if (expected != before.origin || before.busy || pending != null && pending !== before.apple) return
        if (!status.compareAndSet(before, before.copy(busy = true, message = null, apple = null))) return
        scope.launch(Dispatchers.IO) {
            mutex.withLock {
                if (expected != config.origin || before.revision != status.value.revision) {
                    show()
                    return@withLock
                }
                try {
                    action()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: ConnectionExpired) {
                    forget("Your Community sign-in expired. Sign in again.")
                } catch (e: CommunityProblem) {
                    show(e.reason)
                } catch (_: Exception) {
                    show("Couldn’t reach the community. Check your connection and try again.")
                }
            }
        }
    }

    fun acceptGuidelines(owner: Publisher) {
        if (owner != state.value.publisher) return
        config.accept(owner.origin)
        links.agree(owner)
    }

    fun select(origin: String, address: String) = change(origin) {
        check(connection == null)
        config.select(address)
        show(changed = true)
    }

    fun signIn(origin: String, email: String, password: String, newName: String?) = change(origin) {
        check(connection == null)
        keep(api.login(email, password, newName))
    }

    private val appleLock = Any()
    private var appleGeneration = 0L

    fun beginApple(origin: String) {
        val generation = synchronized(appleLock) { appleGeneration }
        change(origin) {
            check(connection == null)
            val pending = AppleCommunity.start(api)
            synchronized(appleLock) {
                show(apple = pending.takeIf { generation == appleGeneration })
            }
        }
    }

    // A dialog can close while the start request is still in flight. Don't
    // unexpectedly launch its browser when the dialog is reopened.
    fun dismissApple() = synchronized(appleLock) {
        appleGeneration++
        status.value.apple?.let { cancelApple(it) }
    }

    fun cancelApple(pending: AppleCommunity, message: String? = null) {
        val current = status.value
        if (current.apple === pending) status.compareAndSet(current, current.copy(apple = null, message = message))
    }

    fun returnFromApple(callback: String): Boolean {
        val pending = status.value.apple ?: return false
        val ticket = pending.ticket(callback) ?: return false
        if (ticket == "cancel") cancelApple(pending, "Apple sign-in was canceled.")
        else change(pending.origin, pending) {
            check(connection == null)
            keep(pending.finish(api, ticket))
        }
        return true
    }

    fun reset(origin: String, email: String) = change(origin) {
        check(connection == null)
        api.reset(email)
        show("Check your email for the Community password reset link.")
    }

    fun refresh(origin: String) = change(origin) {
        keep(api.profile(requireNotNull(connection).token))
    }

    fun edit(origin: String, name: String, bio: String) = change(origin) {
        keep(api.edit(requireNotNull(connection), name, bio))
    }

    fun signOut(origin: String) = change(origin) { forget() }

    fun delete(origin: String) = change(origin) {
        val result = api.post(requireNotNull(connection), "v1/account/delete", JSONObject())
        if (result.opt("success") != true) throw CommunityProblem("Account deletion wasn’t confirmed. Try again.")
        links.forget(Publisher(origin, requireNotNull(connection).profile.id))
        forget("Community account deleted. Recipes on this device are unchanged.")
    }

    private fun publisher(owner: Publisher): CommunityConnection =
        requireNotNull(connection).also { require(it.origin == owner.origin && it.profile.id == owner.cook) }

    // Run in the account scope so rotation cannot interrupt the receipt
    // after the server committed the write. Never enqueue an offline post.
    fun publish(owner: Publisher, operation: String, draft: ShareDraft, readPhoto: (String) -> ByteArray?,
                current: () -> Boolean) = change(owner.origin) {
        val active = publisher(owner)
        if (!links.agreed(owner)) throw CommunityProblem("Agree to the Community guidelines before sharing.")
        val previous = links.lookup(owner, draft.source)
        val image = draft.recipe.photo?.takeIf { draft.includePhoto }?.let(readPhoto)
        val body = draft.payload(previous, image)
        if (!current()) throw CommunityProblem("This recipe changed. Reopen it before sharing.")
        val reply = api.post(active, "v1/publish", body)
        val id = reply.id()
        val revision = reply.getInt("revision")
        require(revision > 0 && (previous == null || previous.id == id))
        links.record(owner, draft.source, ShareReceipt(id, draft.visibility, revision,
            draft.includePhoto, draft.includeUrl))
        lastShare.value = ShareEvent(operation, id, draft.visibility)
        show(changed = true)
    }

    fun unpublish(owner: Publisher, operation: String, id: String) = change(owner.origin) {
        val reply = api.post(publisher(owner), "v1/unpublish", JSONObject().put("id", id))
        if (reply.opt("success") != true) throw CommunityProblem("Removal wasn’t confirmed. Check My shared recipes.")
        links.forget(owner, id)
        lastShare.value = ShareEvent(operation, id, null)
        show(changed = true)
    }

    private suspend fun <T> authenticated(origin: String, block: (CommunityAccess, CommunityConnection) -> T): T =
        withContext(Dispatchers.IO) {
            val current = connection?.takeIf { it.origin == origin } ?: throw ConnectionExpired()
            try {
                val result = block(CommunityAccess(origin, transport), current)
                if (connection !== current) throw ConnectionExpired()
                result
            } catch (e: ConnectionExpired) {
                mutex.withLock {
                    if (connection === current) forget("Your Community sign-in expired. Sign in again.")
                }
                throw e
            }
        }

    suspend fun report(target: ReportTarget, viewer: String?, reason: ReportReason, note: String): ReportOutcome {
        val origin = target.origin
        require(origin == config.origin && config.accepted(origin) && !state.value.busy)
        val body = target.payload(viewer, reason, note, config.clientKey(origin, "report"))
        val outcome = if (viewer == null) withContext(Dispatchers.IO) {
            require(connection == null && origin == config.origin)
            CommunityAccess(origin, transport).report(body)
        } else authenticated(origin) { service, active ->
            require(active.profile.id == viewer)
            service.report(body, active)
        }
        // A fallback is a draft. Keep the target hidden locally, but never
        // claim a moderator received it without a positive acknowledgement.
        config.hideReported(target)
        return outcome
    }

    suspend fun read(origin: String, url: HttpUrl): JSONObject {
        if (connection?.origin == origin && url.encodedPath.startsWith("/api/v2/")) {
            try { return authenticated(origin) { service, active -> service.get(active, url) } }
            catch (_: ConnectionExpired) { /* Browsing is also available anonymously. */ }
        }
        return JSONObject(RecipeWeb.json(url))
    }

    suspend fun post(origin: String, viewer: String, path: String, body: JSONObject) =
        authenticated(origin) { service, active ->
            require(active.profile.id == viewer)
            service.post(active, path, body)
        }
}
