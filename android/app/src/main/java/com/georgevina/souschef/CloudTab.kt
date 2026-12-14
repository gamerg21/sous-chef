package com.georgevina.souschef

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.browser.customtabs.*
import androidx.core.net.toUri
import java.util.Base64
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import org.json.JSONObject

// Each app variant is bound to exactly one site and one CloudKit zone.
// No URL, deep link, page message or remote property selects the environment.
internal enum class CloudSite(val origin: String, val environment: String, val zone: String) {
    Development("https://icloud-dev.souschefkitchen.app", "development", TEST_ZONE),
    Production("https://icloud.souschefkitchen.app", "production", "Kitchen");

    fun accepts(key: HouseholdKey) = key.environment == environment && key.zone == zone
    companion object {
        val current get() = if (BuildConfig.DEBUG) Development else Production
    }
}

// Binder transactions are shared with other activities. Use small frames
// with backpressure even for multi-megabyte photos. The writer runs on IO,
// and callbacks on the main thread only deposit the next frame in the queue.
internal class TabMessages(private val post: (String) -> Unit) {
    private val queue = ArrayBlockingQueue<String>(2)
    private var outbound = 0
    private var inbound = 0
    @Volatile private var failure: String? = null
    val closed get() = failure != null

    companion object {
        private const val FRAME = 32_768
        private const val LIMIT = 8_388_608
        // This terminal frame can only interrupt a session. It carries no
        // sequence, action or receipt and cannot confirm or reject a write.
        private const val CLOSED = "sc1:closed"
    }

    @Synchronized fun fail(code: String) {
        if (closed) return
        failure = code
        queue.clear()
        queue.offer("")
    }

    @Synchronized fun cancel() {
        if (closed) return
        fail("CANCELLED")
        // A missing service must never hold up cancellation on the phone.
        runCatching { post(CLOSED) }
    }

    fun accept(frame: String) {
        if (frame == CLOSED) return fail("CHANNEL_CLOSED")
        if (!closed && (frame.length > FRAME + 64 || !queue.offer(frame))) fail("INVALID_FRAME")
    }

    private fun next(wait: Long = 30): String {
        failure?.let { throw CloudFailure(it) }
        val frame = queue.poll(wait, TimeUnit.SECONDS) ?: throw CloudFailure("TIMEOUT")
        failure?.let { throw CloudFailure(it) }
        return frame
    }

    fun send(value: JSONObject) {
        failure?.let { throw CloudFailure(it) }
        val bytes = value.toString().toByteArray()
        cloudCheck(bytes.size <= LIMIT, "BATCH_TOO_LARGE")
        val data = Base64.getEncoder().encodeToString(bytes)
        var offset = 0
        var part = 0
        while (offset < data.length) {
            failure?.let { throw CloudFailure(it) }
            val end = minOf(offset + FRAME, data.length)
            val last = end == data.length
            post("sc1:$outbound:$part:${if (last) 1 else 0}:${data.substring(offset, end)}")
            if (!last) cloudCheck(next() == "ok:$outbound:$part", "INVALID_FRAME")
            offset = end
            part++
        }
        outbound++
    }

    fun receive(wait: Long = 90): JSONObject {
        val encoded = StringBuilder()
        var part = 0
        while (true) {
            val frame = next(if (part == 0) wait else 30)
            val prefix = "sc1:$inbound:$part:"
            cloudCheck(frame.startsWith(prefix) && frame.length > prefix.length + 2, "INVALID_FRAME")
            val flag = frame.substring(prefix.length, prefix.length + 2)
            val data = frame.substring(prefix.length + 2)
            cloudCheck((flag == "1:" || (flag == "0:" && data.length == FRAME)) && data.length <= FRAME &&
                data.length % 4 == 0, "INVALID_FRAME")
            encoded.append(data)
            cloudCheck(encoded.length <= (LIMIT + 2) / 3 * 4, "BATCH_TOO_LARGE")
            if (flag == "1:") break
            post("ok:$inbound:$part")
            part++
        }
        inbound++
        val bytes = try { Base64.getDecoder().decode(encoded.toString()) }
            catch (_: IllegalArgumentException) { throw CloudFailure("INVALID_FRAME") }
        cloudCheck(bytes.size <= LIMIT, "BATCH_TOO_LARGE")
        return try {
            JSONObject(bytes.decodeToString(throwOnInvalidSequence = true))
        } catch (_: java.nio.charset.CharacterCodingException) {
            throw CloudFailure("INVALID_FRAME")
        } catch (_: org.json.JSONException) {
            throw CloudFailure("INVALID_FRAME")
        }
    }
}

internal class TabExchange(
    private val site: CloudSite,
    private val current: HouseholdKey?,
    private val messages: TabMessages,
    private val leaving: Boolean = false,
    private val managing: Boolean = false,
    private val preview: Boolean = false,
    override val creating: Boolean = false,
    override val removing: Boolean = false,
    override val restoring: Boolean = false,
    invitation: KitchenInvitation? = null,
    private val disconnect: () -> Unit = {},
) : HouseholdConnection, CloudTransport {
    init {
        require(current == null || site.accepts(current))
        require(invitation == null || current == null && !creating && !restoring && !leaving &&
            !managing && !removing && !preview)
        require(!(creating || restoring) || current == null)
        require(!removing || current?.shared == false && !managing && !preview && !leaving)
        require(!leaving || current?.shared == true)
        require(!managing || current?.shared == false)
        require(!preview || current?.shared == false && !leaving && !managing)
    }
    private val inviting = invitation != null
    @Volatile override var unsentInvitation = invitation
        private set
    override val environment = site.environment
    override var reviewLocal: Boolean? = null
        private set
    private var sequence = 0
    private var connected = false
    private var departure: CloudKitGateway? = null
    private var personalRead: TabExchange? = null

    fun startMessage(): String = JSONObject()
        .put("protocol", "souschef.cloudkit.1")
        .put("environment", environment)
        .put("mode", when {
            removing -> "remove"
            creating -> "create"
            restoring -> "restore"
            preview -> "personal"
            managing -> "manage"
            leaving -> "leave"
            inviting -> "invite"
            current == null -> "connect"
            current.shared -> "guest"
            else -> "owner"
        })
        .toString()

    private fun response(wait: Long): JSONObject {
        val value = messages.receive(wait)
        // Never replay after a browser reply, even if posting the code
        // throws or we lose the subsequent acceptance acknowledgement.
        unsentInvitation = null
        cloudCheck(value.getInt("sequence") == sequence, "INVALID_FRAME")
        connected = true
        if (value.has("error")) throw CloudFailure(value.getString("error"))
        return value
    }

    override fun open(): CloudGateway {
        cloudCheck(!connected && personalRead == null, "INVALID_SESSION")
        // The page requests the code over the verified port only after
        // sign-in. The launch message contains no invitation or account.
        val (invitedAccount, hello) = if (inviting) {
            val invite = unsentInvitation ?: throw CloudFailure("CANCELLED")
            val request = response(300)
            cloudCheck(request.opt("invitation") == true && request.optString("environment") == environment &&
                request.optString("zone") == site.zone && request.length() == 5, "INVALID_INVITATION")
            val account = request.opt("account") as? String
            cloudCheck(!account.isNullOrBlank() && account != "_defaultOwner", "MISSING_IDENTITY")
            // Once posting begins, Apple may accept the share even if the
            // phone never receives the guest handshake. Do not replay it.
            try {
                messages.send(JSONObject().put("invitation", invite.code))
                account to response(300)
            } catch (failure: CloudFailure) {
                when (failure.code) {
                    "TIMEOUT", "CHANNEL_CLOSED", "INVALID_FRAME", "REQUEST_FAILED" ->
                        throw CloudFailure("JOIN_UNCONFIRMED")
                    else -> throw failure
                }
            }
        } else null to response(300)
        cloudCheck(hello.getString("environment") == environment && hello.getString("zone") == site.zone,
            "WRONG_HOUSEHOLD")
        cloudCheck(hello.optBoolean("leaving") == leaving && hello.optBoolean("managing") == managing &&
            hello.optBoolean("personal") == (preview || restoring && !creating) &&
            hello.optBoolean("creating") == creating &&
            hello.optBoolean("removing") == removing && (!hello.has("reopen") || current?.shared == true),
            "WRONG_HOUSEHOLD")
        val account = hello.getString("account")
        cloudCheck(account.isNotBlank() && account != "_defaultOwner", "MISSING_IDENTITY")
        if (current != null) cloudCheck(current.account == account, "ACCOUNT_CHANGED")
        if (invitedAccount != null) {
            cloudCheck(account == invitedAccount, "ACCOUNT_CHANGED")
            cloudCheck(hello.opt("shared") == true && hello.opt("resume") == false, "INVALID_INVITATION")
        }
        val shared = hello.getBoolean("shared")
        val resume = hello.getBoolean("resume")
        if (hello.has("reviewLocal")) {
            cloudCheck(shared && !resume && current == null && !creating && !restoring, "WRONG_HOUSEHOLD")
            reviewLocal = hello.opt("reviewLocal") as? Boolean ?: throw CloudFailure("INVALID_INVITATION")
        }
        val key = if (current?.shared == true) {
            cloudCheck(shared && resume && !hello.has("owner"), "WRONG_HOUSEHOLD")
            current
        } else {
            cloudCheck(!resume && (current == null && !creating && !restoring || !shared), "WRONG_HOUSEHOLD")
            val owner = hello.getString("owner")
            cloudCheck(owner.isNotBlank() && owner != "_defaultOwner" && shared == (owner != account), "WRONG_HOUSEHOLD")
            HouseholdKey(account, owner, site.zone, shared, environment)
        }
        val owner = current?.shared == false && !managing && !preview
        return CloudKitGateway(key, this, leaving, managing, creating, removing, ownerSession = owner,
            returningMember = current?.shared == true && !leaving).also {
            if (current?.shared == true && hello.opt("reopen") == true) departure = it
        }
    }

    override fun openPersonalAfterExit(): CloudGateway? {
        val gateway = departure ?: return null
        cloudCheck(gateway.membershipEnded && connected && personalRead == null, "LEAVE_UNCONFIRMED")
        // End the shared session before receiving a new private handshake.
        // Frame counters stay monotonic on the verified port across the two sessions.
        connected = false
        messages.send(JSONObject().put("done", true).put("success", true).put("reopen", true))
        val read = TabExchange(site, gateway.key.personalKey(), messages, preview = true)
        personalRead = read
        return read.open()
    }

    override fun request(path: String, body: JSONObject): JSONObject {
        cloudCheck(connected && personalRead == null, "INVALID_SESSION")
        if (creating || removing) {
            val action = if (creating) "create" else "remove"
            cloudCheck(path in setOf("public/users/caller", "private/household/$action", "private/changes/zone"),
                "INVALID_REQUEST")
            body.remove("includePeople")
        }
        if (preview || restoring && !creating) {
            cloudCheck(path == "public/users/caller" || path == "private/changes/zone" ||
                path == "private/photos/read", "INVALID_REQUEST")
            body.remove("includePeople")
        }
        messages.send(JSONObject().put("sequence", ++sequence).put("path", path).put("body", body))
        return response(if (managing && sequence == 1) 300 else 120).getJSONObject("response")
    }

    override fun finishReview(review: HouseholdReview) {
        cloudCheck(!leaving && !managing && !preview && !creating && !removing && !restoring &&
            personalRead == null, "INVALID_SESSION")
        finish(false, review)
    }

    override fun finish(success: Boolean) {
        personalRead?.let { it.finish(success); return }
        finish(success, null)
    }

    private fun finish(success: Boolean, review: HouseholdReview?) {
        if (connected && !messages.closed) {
            connected = false
            messages.send(JSONObject().put("done", true).put("success", success).put("review", review?.wire))
        }
    }

    override fun cancel() {
        unsentInvitation = null
        messages.cancel()
        close()
    }

    private var released = false
    @Synchronized override fun close() {
        if (released) return
        released = true
        messages.fail("CANCELLED")
        unsentInvitation = null
        disconnect()
    }
}

internal class CloudTab(context: Context, current: HouseholdKey?, leaving: Boolean = false,
                        managing: Boolean = false, preview: Boolean = false, creating: Boolean = false,
                        removing: Boolean = false, restoring: Boolean = false, invitation: KitchenInvitation? = null) {
    private val app = context.applicationContext
    private val site = CloudSite.current
    private val origin = site.origin.toUri()
    private val main = Handler(Looper.getMainLooper())
    private var bound = false
    private var verified = false
    private var requested = false
    private var ready = false
    @Volatile private var session: CustomTabsSession? = null
    private val messages = TabMessages { data ->
        cloudCheck(session?.postMessage(data, null) == CustomTabsService.RESULT_SUCCESS, "CHANNEL_CLOSED")
    }
    private val exchange = TabExchange(site, current, messages, leaving, managing, preview, creating, removing,
        restoring, invitation) { main.post { release() } }
    private val timeout = Runnable { if (!ready) messages.fail("SITE_UNAVAILABLE") }

    private fun release() {
        main.removeCallbacks(timeout)
        session = null
        if (bound) {
            bound = false
            app.unbindService(connection)
        }
    }

    private val callback = object : CustomTabsCallback() {
        override fun onRelationshipValidationResult(relation: Int, requestedOrigin: Uri, result: Boolean, extras: Bundle?) {
            if (messages.closed || verified) return
            if (!result || relation != CustomTabsService.RELATION_USE_AS_ORIGIN || requestedOrigin != origin) {
                messages.fail("SITE_UNAVAILABLE")
                return
            }
            verified = true
            try {
                val tab = CustomTabsIntent.Builder(session).setShowTitle(true).build()
                tab.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                tab.launchUrl(app, origin.buildUpon().path("/").build())
            } catch (_: RuntimeException) { messages.fail("BROWSER_UNAVAILABLE") }
        }

        override fun onNavigationEvent(navigationEvent: Int, extras: Bundle?) {
            if (messages.closed || !verified || requested) return
            // Switching to the Apple sign-in window can hide a live tab.
            // A failed initial navigation, however, cannot open a channel.
            if (navigationEvent == NAVIGATION_FAILED) return messages.fail("SITE_UNAVAILABLE")
            if (navigationEvent != NAVIGATION_FINISHED) return
            requested = true
            if (session?.requestPostMessageChannel(origin, origin, Bundle()) != true) messages.fail("CHANNEL_CLOSED")
        }

        override fun onMessageChannelReady(extras: Bundle?) {
            if (!requested || ready || messages.closed) return
            ready = true
            if (session?.postMessage(exchange.startMessage(), null) != CustomTabsService.RESULT_SUCCESS)
                messages.fail("CHANNEL_CLOSED")
        }

        override fun onPostMessage(message: String, extras: Bundle?) {
            if (ready) messages.accept(message)
        }
    }

    private val connection = object : CustomTabsServiceConnection() {
        override fun onCustomTabsServiceConnected(name: ComponentName, client: CustomTabsClient) {
            if (messages.closed) return
            client.warmup(0)
            session = client.newSession(callback)
            if (session?.validateRelationship(CustomTabsService.RELATION_USE_AS_ORIGIN, origin, null) != true)
                messages.fail("SITE_UNAVAILABLE")
        }

        override fun onServiceDisconnected(name: ComponentName) { messages.fail("CHANNEL_CLOSED") }
        override fun onBindingDied(name: ComponentName) { messages.fail("CHANNEL_CLOSED") }
        override fun onNullBinding(name: ComponentName) { messages.fail("BROWSER_UNAVAILABLE") }
    }

    fun start(): HouseholdConnection {
        if (!BuildConfig.CLOUD_TAB) {
            messages.fail("SITE_UNAVAILABLE")
            return exchange
        }
        main.postDelayed(timeout, 25_000)
        bound = try {
            CustomTabsClient.bindCustomTabsService(app, "com.android.chrome", connection)
        } catch (_: SecurityException) { false }
        if (!bound) messages.fail("BROWSER_UNAVAILABLE")
        return exchange
    }
}
