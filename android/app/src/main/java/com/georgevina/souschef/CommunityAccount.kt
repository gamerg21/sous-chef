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
    val busy: Boolean = false, val message: String? = null, val revision: Int = 0
)

internal class CommunityAccount(
    private val config: CommunityConfig,
    private val vault: CommunityStorage,
    private val scope: CoroutineScope,
    private val transport: CommunityTransport = CommunityHttp
) {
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

    private fun show(message: String? = null, changed: Boolean = false) {
        val active = connection
        status.value = AccountState(config.origin, active?.profile, active?.moderator == true,
            message = message, revision = status.value.revision + if (changed) 1 else 0)
    }

    private fun forget(message: String? = null) {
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
    private fun change(expected: String, action: () -> Unit) {
        val before = status.value
        if (expected != before.origin || before.busy) return
        if (!status.compareAndSet(before, before.copy(busy = true, message = null))) return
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

    fun select(origin: String, address: String) = change(origin) {
        check(connection == null)
        config.select(address)
        show(changed = true)
    }

    fun signIn(origin: String, email: String, password: String, newName: String?) = change(origin) {
        check(connection == null)
        keep(api.login(email, password, newName))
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
        forget("Community account deleted. Recipes on this device are unchanged.")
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

    suspend fun read(origin: String, url: HttpUrl): JSONObject {
        if (connection?.origin == origin) {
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
