package com.georgevina.souschef

import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.core.net.toUri
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject

// Keep the nonce in memory. Browser callbacks carry only opaque references.
// Losing the process cancels sign-in. Activity recreation keeps the account.
internal class AppleCommunity private constructor(
    val origin: String, private val nonce: String, private val state: String,
    private val clientId: String, private val started: Long,
) {
    private val launched = AtomicBoolean()
    fun launchOnce(): Uri? {
        if (!launched.compareAndSet(false, true)) return null
        val url = "https://appleid.apple.com/auth/authorize".toHttpUrl().newBuilder()
            .addQueryParameter("client_id", clientId)
            .addQueryParameter("redirect_uri", "$origin/api/v1/apple/android/return")
            .addQueryParameter("response_type", "code")
            .addQueryParameter("response_mode", "form_post")
            .addQueryParameter("scope", "name")
            .addQueryParameter("state", state)
            .addQueryParameter("nonce", digest(nonce))
            .build()
        return url.toString().toUri()
    }

    fun ticket(callback: String): String? {
        if (!launched.get()) return null
        val value = callback.removePrefix("$RETURN$state.")
        return value.takeIf { it != callback && (it == "cancel" || opaque.matches(it)) }
    }

    fun finish(api: CommunityAccess, ticket: String, now: Long = SystemClock.elapsedRealtime()): CommunityConnection {
        require(api.origin == origin && opaque.matches(ticket))
        if (now - started !in 0L until 600_000L) throw CommunityProblem("Sign-in expired. Start again with Apple.")
        val reply = api.apple("finish", JSONObject().put("nonce", nonce).put("ticket", ticket).put("state", state))
        val token = reply.getString("token").also { require(opaque.matches(it)) }
        val owner = reply.getJSONObject("user").id()
        return api.profile(token).also { require(it.profile.id == owner) }
    }

    companion object {
        const val RETURN = "com.georgevina.souschef.auth://apple/return#"
        private val opaque = Regex("[a-f0-9]{64}")
        private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
        private fun digest(text: String) = hex(MessageDigest.getInstance("SHA-256").digest(text.toByteArray()))

        fun start(api: CommunityAccess): AppleCommunity {
            val nonce = hex(ByteArray(32).also { SecureRandom().nextBytes(it) })
            val started = SystemClock.elapsedRealtime()
            val reply = api.apple("start", JSONObject().put("challenge", digest(nonce)))
            val state = reply.getString("state").also { require(opaque.matches(it)) }
            val client = reply.getString("clientId").also { require(it.matches(Regex("[a-zA-Z0-9.-]{3,255}"))) }
            return AppleCommunity(api.origin, nonce, state, client, started)
        }

        fun callback(intent: Intent): String? = intent.dataString?.takeIf {
            intent.action == Intent.ACTION_VIEW && it.length <= 210 && it.startsWith(RETURN)
        }
    }
}
