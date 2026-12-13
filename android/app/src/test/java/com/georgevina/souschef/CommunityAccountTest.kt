package com.georgevina.souschef

import android.app.Application
import java.io.File
import java.io.IOException
import javax.crypto.KeyGenerator
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okhttp3.Request
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CommunityAccountTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val origin = "https://community-test.convex.site"
    private val other = "https://other.convex.site"
    private val token = "a".repeat(64)
    private val profile = PublicCook("cook", "Test cook", "Pie", 3, 2, 1)
    private val stored = CommunityConnection(origin, token, profile, false)
    private val config by lazy { CommunityConfig(app).apply { select(this@CommunityAccountTest.origin) } }
    private val key = KeyGenerator.getInstance("AES").generateKey()
    private val file = newId()
    private val vault by lazy { CommunityVault(app, file) { key } }
    private fun Request.json(): JSONObject {
        val bytes = Buffer()
        requireNotNull(body).writeTo(bytes)
        return JSONObject(bytes.readUtf8())
    }
    private suspend fun CommunityAccount.ready() = withTimeout(5000) { state.first { !it.busy } }

    @Test fun appleReturnRequiresTheInitiatingCommunityAndOneLiveAttempt() = runBlocking {
        val state = "c".repeat(64)
        val ticket = "d".repeat(64)
        val callback = "${AppleCommunity.RETURN}$state.$ticket"
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val calls = mutableListOf<String>()
        var challenge = ""
        val account = CommunityAccount(config, vault, scope) { req ->
            assertEquals("community-test.convex.site", req.url.host)
            val step = req.url.pathSegments.last()
            calls.add(step)
            val body = req.json()
            val response = when (step) {
                "start" -> {
                    assertNull(req.header("Authorization"))
                    assertEquals(1, body.length())
                    challenge = body.getString("challenge")
                    JSONObject().put("state", state).put("clientId", "test.service")
                }
                "finish" -> {
                    assertNull(req.header("Authorization"))
                    val nonce = body.getString("nonce")
                    val hash = java.security.MessageDigest.getInstance("SHA-256").digest(nonce.toByteArray())
                    assertEquals(challenge, hash.joinToString("") { "%02x".format(it) })
                    assertEquals(ticket, body.getString("ticket"))
                    assertEquals(state, body.getString("state"))
                    JSONObject().put("user", JSONObject().put("id", "cook")).put("token", token)
                }
                "me" -> {
                    assertEquals("Bearer $token", req.header("Authorization"))
                    JSONObject().put("id", "cook").put("name", "Pear").put("moderator", false)
                }
                else -> error("Unexpected endpoint")
            }
            CommunityReply(200, response)
        }
        try {
            account.ready()
            assertFalse(account.returnFromApple(callback))
            account.beginApple(origin)
            val pending = requireNotNull(account.ready().apple)
            assertFalse(account.returnFromApple(callback))
            val url = requireNotNull(pending.launchOnce())
            assertEquals("appleid.apple.com", url.host)
            assertEquals("$origin/api/v1/apple/android/return", url.getQueryParameter("redirect_uri"))
            assertEquals(challenge, url.getQueryParameter("nonce"))
            assertNull(pending.launchOnce())
            assertNull(vault.load())
            assertTrue(runCatching { pending.finish(CommunityAccess(origin), ticket, Long.MAX_VALUE) }.exceptionOrNull() is CommunityProblem)
            for (invalid in listOf(callback + "?other", callback.replace(state, ticket), callback.replace("apple/", "apple.evil/"),
                callback.replace(ticket, "abc"), callback.replace("/return", "/return/"))) assertFalse(account.returnFromApple(invalid))
            assertTrue(account.returnFromApple(callback))
            assertFalse(account.returnFromApple(callback))
            assertEquals("Pear", account.ready().profile?.name)
            assertEquals(token, vault.load()?.token)
            account.signOut(origin)
            assertNull(account.ready().profile)
            assertNull(vault.load())
            account.beginApple(origin)
            requireNotNull(account.ready().apple).launchOnce()
            assertTrue(account.returnFromApple(callback.replace(ticket, "cancel")))
            assertFalse(account.returnFromApple(callback))
            account.beginApple(origin)
            requireNotNull(account.ready().apple).launchOnce()
            account.select(origin, other)
            assertEquals(other, account.ready().origin)
            assertFalse(account.returnFromApple(callback))
            assertEquals(listOf("start", "finish", "me", "start", "start"), calls)
        } finally { scope.cancel(); vault.clear() }
    }

    @Test fun lateAppleStartAfterDismissingAnAccountCannotLaunchOrWrite() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val release = java.util.concurrent.CountDownLatch(1)
        val account = CommunityAccount(config, vault, scope) {
            check(release.await(5, java.util.concurrent.TimeUnit.SECONDS))
            CommunityReply(200, JSONObject().put("state", "e".repeat(64)).put("clientId", "test.web"))
        }
        try {
            account.ready()
            account.beginApple(origin)
            account.dismissApple()
            release.countDown()
            account.ready()
            assertNull(account.state.value.apple)
            assertNull(vault.load())
        } finally { scope.cancel(); vault.clear() }
    }

    @Test fun authOnlyTargetsTheExactDeploymentAndNeverForwardsThePassword() {
        for (bad in listOf("http://cook.convex.site", "https://cook.convex.site.fake.org",
            "https://fake.convex.site@evil.example", "https://cook.convex.site/base", "https://a.b.convex.site",
            "https://other.example", "https://cook.convex.site:443")) assertNull(accountHost(bad))
        val requests = mutableListOf<Request>()
        val service = CommunityAccess(origin) { req ->
            requests.add(req)
            val result = when (requests.size) {
                1 -> JSONObject().put("tokens", JSONObject().put("token", "temporary").put("refreshToken", "unused"))
                2 -> token
                3 -> JSONObject.NULL
                4 -> return@CommunityAccess CommunityReply(200, JSONObject().put("id", "cook").put("name", "Test")
                    .put("moderator", false))
                else -> error("Unexpected request")
            }
            CommunityReply(200, JSONObject().put("status", "success").put("value", result))
        }
        val password = newId()
        val value = service.login(" Test@Example.invalid ", password, " Test ")
        assertTrue(value.token == token)
        assertEquals(listOf("auth:signIn", "hub:issueToken", "auth:signOut"),
            requests.take(3).map { it.json().getString("path") })
        assertTrue(requests.take(3).all { it.url.toString() == "https://community-test.convex.cloud/api/action" })
        val args = requests.first().json().getJSONArray("args").getJSONObject(0)
        assertEquals("password", args.getString("provider"))
        assertEquals("signUp", args.getJSONObject("params").getString("flow"))
        assertEquals("test@example.invalid", args.getJSONObject("params").getString("email"))
        assertNull(requests.first().header("Authorization"))
        assertTrue(requests.drop(1).none { it.json().toString().contains(password) })
        assertTrue(requests.drop(1).take(2).all { it.header("Authorization") == "Bearer temporary" })
        assertEquals("$origin/api/v2/me", requests.last().url.toString())
        assertTrue(requests.last().header("Authorization") == "Bearer $token")
        assertTrue(runCatching { service.get(value, requireNotNull(RecipeWeb.link("$other/api/v2/me"))) }.isFailure)
        assertTrue(runCatching { CommunityAccess(other).post(value, "v2/me", JSONObject()) }.isFailure)
        assertEquals(4, requests.size)
    }

    @Test fun vaultProtectsProfileAndDetectsWrongKeysAndModifiedBytes() {
        vault.save(stored)
        val sealed = File(app.noBackupFilesDir, file)
        val data = sealed.readBytes()
        assertFalse(data.toString(Charsets.ISO_8859_1).contains(token))
        assertFalse(data.toString(Charsets.ISO_8859_1).contains(profile.name))
        assertEquals(profile, vault.load()?.profile)
        assertTrue(runCatching { CommunityVault(app, file) { KeyGenerator.getInstance("AES").generateKey() }.load() }.isFailure)
        data[data.lastIndex] = (data.last().toInt() xor 1).toByte()
        sealed.writeBytes(data)
        assertTrue(runCatching { vault.load() }.isFailure)
        vault.clear()
        assertFalse(sealed.exists())
    }

    @Test fun offlineKeepsTheProfileInvalidSessionClearsItAndOtherOriginsNeverReceiveIt() = runBlocking {
        vault.save(stored)
        var count = 0
        val account = CommunityAccount(config, vault, this) {
            count++
            when (count) {
                1 -> throw IOException("Offline")
                else -> CommunityReply(401, JSONObject())
            }
        }
        assertEquals(profile, account.ready().profile)
        assertEquals(0, count)
        assertTrue(runCatching { account.post(origin, "other", "v2/like", JSONObject()) }.isFailure)
        account.refresh(other)
        assertEquals(0, count)
        account.refresh(origin)
        assertEquals(profile, account.ready().profile)
        assertEquals(profile, vault.load()?.profile)
        account.refresh(origin)
        assertNull(account.ready().profile)
        assertNull(vault.load())
        assertEquals(2, count)
        vault.save(stored)
        config.select(other)
        val changed = CommunityAccount(config, vault, this) { error("Unexpected request") }
        assertNull(changed.ready().profile)
        assertNull(vault.load())
    }

    @Test fun failedChangesAndUnconfirmedDeletionLeaveSavedSessionIntact() = runBlocking {
        vault.save(stored)
        var count = 0
        val account = CommunityAccount(config, vault, this) { request ->
            count++
            if (count == 1) {
                assertEquals("$origin/api/v2/me/profile", request.url.toString())
                assertEquals(setOf("bio"), request.json().keys().asSequence().toSet())
                CommunityReply(400, JSONObject().put("error", "server payload"))
            } else CommunityReply(200, JSONObject().put("success", false))
        }
        account.ready()
        account.edit(origin, profile.name, "new bio")
        assertFalse(account.ready().message.orEmpty().contains("server payload"))
        account.delete(origin)
        assertEquals(profile, account.ready().profile)
        assertEquals(profile, vault.load()?.profile)
        assertEquals(2, count)
        account.signOut(origin)
        assertNull(account.ready().profile)
        assertNull(vault.load())
        assertEquals(2, count)
    }

    @Test fun refusedTokenStillClosesTemporaryLoginAndResetTargetsCommunityRecovery() {
        val requests = mutableListOf<Request>()
        val service = CommunityAccess(origin) {
            requests.add(it)
            when (it.json().getString("path")) {
                "auth:signIn" -> CommunityReply(200, JSONObject("""{"status":"success","value":{"started":true,
                    "tokens":{"token":"temporary"}}}"""))
                "hub:issueToken" -> CommunityReply(560, JSONObject().put("error", "No"))
                "auth:signOut" -> CommunityReply(200, JSONObject().put("status", "success"))
                else -> error("Unexpected request")
            }
        }
        assertTrue(runCatching { service.login("test@example.invalid", newId(), null) }.isFailure)
        assertEquals("auth:signOut", requests.last().json().getString("path"))
        assertEquals("Bearer temporary", requests.last().header("Authorization"))
        service.reset("cook+test@example.invalid")
        val args = requests.last().json().getJSONArray("args").getJSONObject(0).getJSONObject("params")
        assertEquals("reset", args.getString("flow"))
        assertFalse(args.has("password"))
        assertTrue(args.getString("redirectTo").startsWith("/community-account/recovery?email=cook%2Btest"))
    }
}
