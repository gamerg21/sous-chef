package com.georgevina.souschef

import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CloudTabTest {
    private val dev = CloudSite.Development
    private val prod = CloudSite.Production
    private val guest = HouseholdKey("me", "owner", TEST_ZONE, true, "development")

    private fun expect(reason: String, block: () -> Unit) {
        assertEquals(reason, assertThrows(CloudFailure::class.java) { block() }.code)
    }

    private fun frame(sequence: Int, value: JSONObject): String =
        "sc1:$sequence:0:1:" + Base64.getEncoder().encodeToString(value.toString().toByteArray())

    private fun hello(site: CloudSite = dev, shared: Boolean = true, resume: Boolean = false) =
        JSONObject().put("sequence", 0).put("account", "me").put("environment", site.environment)
            .put("zone", site.zone).put("shared", shared).put("resume", resume)
            .apply { if (!resume) put("owner", if (shared) "owner" else "me") }

    @Test fun closingThePageInterruptsWaitsAndIgnoresLateSuccess() {
        val worker = Executors.newSingleThreadExecutor()
        try {
            val sent = java.util.concurrent.CountDownLatch(1)
            val messages = TabMessages { sent.countDown() }
            val channel = TabExchange(dev, guest, messages)
            messages.accept(frame(0, hello(resume = true)))
            assertEquals(guest, channel.open().key)
            val result = worker.submit<String> {
                assertThrows(CloudFailure::class.java) {
                    channel.request("public/users/caller", JSONObject())
                }.code
            }
            assertTrue(sent.await(2, TimeUnit.SECONDS))
            messages.accept("sc1:closed")
            messages.accept(frame(1, JSONObject().put("sequence", 1).put("response", JSONObject())))
            assertEquals("CHANNEL_CLOSED", result.get(2, TimeUnit.SECONDS))
            expect("CHANNEL_CLOSED") { messages.receive() }
            expect("CHANNEL_CLOSED") { messages.send(JSONObject()) }
            channel.close()
        } finally {
            worker.shutdownNow()
        }
    }

    @Test fun interruptionDuringAFragmentCannotBecomeAReceiptOrASecondInvitation() {
        var writes = 0
        lateinit var sending: TabMessages
        sending = TabMessages {
            writes++
            sending.accept("sc1:closed")
        }
        expect("CHANNEL_CLOSED") { sending.send(JSONObject().put("data", "x".repeat(70_000))) }
        assertEquals(1, writes)
        lateinit var receiver: TabMessages
        receiver = TabMessages {
            assertEquals("ok:0:0", it)
            receiver.accept("sc1:closed")
        }
        receiver.accept("sc1:0:0:0:" + "a".repeat(32_768))
        expect("CHANNEL_CLOSED") { receiver.receive() }
        val malformed = TabMessages {}
        malformed.accept("sc1:closed:success")
        expect("INVALID_FRAME") { malformed.receive() }

        val invite = requireNotNull(KitchenInvitation.parse("https://souschefkitchen.app/join#caseSensitive_12"))
        lateinit var wire: TabMessages
        wire = TabMessages { wire.accept("sc1:closed") }
        val session = TabExchange(dev, null, wire, invitation = invite)
        wire.accept(frame(0, JSONObject().put("sequence", 0).put("invitation", true)
            .put("environment", dev.environment).put("zone", dev.zone).put("account", "me")))
        expect("JOIN_UNCONFIRMED") { session.open() }
        assertNull(session.unsentInvitation)
    }

    @Test fun phoneCancelSendsOneEmptyCloseSignalEvenWhenPostingFails() {
        var releases = 0
        val sent = mutableListOf<String>()
        val wire = TabMessages {
            sent.add(it)
            throw CloudFailure("CHANNEL_CLOSED")
        }
        val session = TabExchange(dev, guest, wire) { releases++ }
        session.cancel()
        session.cancel()
        session.close()
        assertEquals(listOf("sc1:closed"), sent)
        assertEquals(1, releases)
        expect("CANCELLED") { session.open() }
    }

    @Test fun onlyNormalSessionsCanReportAnOfflineReviewAndFinishOnce() {
        for (kind in HouseholdReview.entries) {
            val sent = mutableListOf<String>()
            val wire = TabMessages { sent.add(it) }
            val exchange = TabExchange(dev, null, wire)
            wire.accept(frame(0, hello()))
            assertEquals(guest, exchange.open().key)
            exchange.finishReview(kind)
            exchange.finish(true)
            val receipt = JSONObject(String(Base64.getDecoder().decode(sent.single().substringAfterLast(':'))))
            assertEquals(setOf("done", "success", "review"), receipt.keys().asSequence().toSet())
            assertTrue(receipt.getBoolean("done"))
            assertFalse(receipt.getBoolean("success"))
            assertEquals(kind.wire, receipt.getString("review"))
            exchange.close()
            expect("INVALID_SESSION") {
                TabExchange(dev, guest, TabMessages {}, leaving = true).finishReview(kind)
            }
        }
        val state = KitchenState(checkoutPending = true, recipePending = true, amountPending = true)
        assertEquals(HouseholdReview.Purchase, state.householdReview)
        assertEquals(HouseholdReview.Amount, state.copy(checkoutPending = false).householdReview)
        assertEquals(HouseholdReview.Recipe, KitchenState(recipePending = true).householdReview)
        assertNull(KitchenState().householdReview)
    }

    @Test fun onlyLocalConnectionFailuresBeforeTheFirstReplyCanOfferAnotherReview() {
        val invite = requireNotNull(KitchenInvitation.parse("https://souschefkitchen.app/join#caseSensitive_12"))
        for (reason in listOf("TIMEOUT", "CHANNEL_CLOSED", "BROWSER_UNAVAILABLE", "SITE_UNAVAILABLE",
            "CANCELLED", "INVALID_FRAME", "INVALID_INVITATION", "ACCOUNT_CHANGED", "UNKNOWN")) {
            val messages = TabMessages { fail("Unexpected send") }
            val channel = TabExchange(dev, null, messages, invitation = invite)
            messages.fail(reason)
            expect(reason) { channel.open() }
            val retry = channel.unsentInvitation?.retryAfter(reason)
            if (reason in setOf("TIMEOUT", "CHANNEL_CLOSED", "BROWSER_UNAVAILABLE", "SITE_UNAVAILABLE")) {
                assertEquals(invite.code, retry?.code)
                assertFalse(requireNotNull(retry?.retryMessage).contains(invite.code))
                assertFalse(retry.toString().contains(invite.code))
            } else assertNull(retry)
            channel.close()
            assertNull(channel.unsentInvitation)
        }
        // A remote error or an ambiguous post must never enable replay.
        for (request in listOf(JSONObject().put("sequence", 0).put("error", "TIMEOUT"),
            JSONObject().put("sequence", 0).put("account", "me").put("invitation", true)
                .put("environment", dev.environment).put("zone", dev.zone))) {
            val messages = TabMessages { throw CloudFailure("TIMEOUT") }
            val channel = TabExchange(dev, null, messages, invitation = invite)
            messages.accept(frame(0, request))
            expect(if (request.has("invitation")) "JOIN_UNCONFIRMED" else "TIMEOUT") { channel.open() }
            assertNull(channel.unsentInvitation)
            channel.close()
        }
    }

    @Test fun interruptedJoinAfterSendingCodeNeverSuggestsAnotherAcceptance() {
        val invite = requireNotNull(KitchenInvitation.parse("https://souschefkitchen.app/join#caseSensitive_12"))
        val request = JSONObject().put("sequence", 0).put("account", "me").put("invitation", true)
            .put("environment", dev.environment).put("zone", dev.zone)
        lateinit var messages: TabMessages
        var sent = 0
        messages = TabMessages {
            sent++
            messages.fail("CHANNEL_CLOSED")
        }
        messages.accept(frame(0, request))
        val channel = TabExchange(dev, null, messages, invitation = invite)
        expect("JOIN_UNCONFIRMED") { channel.open() }
        assertNull(channel.unsentInvitation)
        channel.close()
        assertEquals(1, sent)
        val notice = syncMessage(CloudFailure("JOIN_UNCONFIRMED"))
        assertTrue(notice.contains("I already joined"))
        assertFalse(notice.contains(invite.code))
        val pasted = TabMessages {}
        pasted.accept(frame(0, JSONObject().put("sequence", 0).put("error", "JOIN_UNCONFIRMED")))
        expect("JOIN_UNCONFIRMED") { TabExchange(dev, null, pasted).open() }
    }

    @Test fun invitationIsReleasedOnlyAfterSignInAndBindsTheGuestAccount() {
        val invite = requireNotNull(KitchenInvitation.parse("https://souschefkitchen.app/join#caseSensitive_12"))
        val request = JSONObject().put("sequence", 0).put("account", "me").put("invitation", true)
            .put("environment", dev.environment).put("zone", dev.zone)
        for ((first, second, error) in listOf(
            Triple(JSONObject(request.toString()).put("environment", "production"), null, "INVALID_INVITATION"),
            Triple(JSONObject(request.toString()).put("zone", "Kitchen"), null, "INVALID_INVITATION"),
            Triple(hello(), null, "INVALID_INVITATION"),
            Triple(request, hello().put("account", "another"), "ACCOUNT_CHANGED"),
            Triple(request, hello(shared = false), "INVALID_INVITATION"),
            Triple(request, hello(resume = true), "INVALID_INVITATION"),
            Triple(request, JSONObject().put("sequence", 0).put("error", "CANCELLED"), "CANCELLED"),
            Triple(request, JSONObject().put("sequence", 0).put("error", "TIMEOUT"), "JOIN_UNCONFIRMED"),
            Triple(request, JSONObject().put("sequence", 0).put("error", "JOIN_UNCONFIRMED"), "JOIN_UNCONFIRMED"),
            Triple(request, hello(), null)
        )) {
            val sent = mutableListOf<String>()
            val messages = TabMessages { sent.add(it) }
            val channel = TabExchange(dev, null, messages, invitation = invite)
            val start = channel.startMessage()
            assertFalse(start.contains(invite.code))
            assertEquals("invite", JSONObject(start).getString("mode"))
            messages.accept(frame(0, first))
            if (second != null) messages.accept(frame(1, second))
            if (error != null) expect(error) { channel.open() } else assertEquals(guest, channel.open().key)
            assertNull(channel.unsentInvitation)
            if (second == null) assertTrue(sent.isEmpty()) else {
                val reply = JSONObject(String(Base64.getDecoder().decode(sent.single().substringAfterLast(':'))))
                assertEquals(1, reply.length())
                assertEquals(invite.code, reply.getString("invitation"))
            }
            channel.close()
        }
        assertThrows(IllegalArgumentException::class.java) { TabExchange(dev, guest, TabMessages {}, invitation = invite) }
        assertThrows(IllegalArgumentException::class.java) {
            TabExchange(dev, null, TabMessages {}, creating = true, invitation = invite)
        }
    }

    @Test fun localReviewChoiceOnlyAppliesToANewSharedConnection() {
        for (review in listOf(true, false)) {
            val messages = TabMessages {}
            messages.accept(frame(0, hello().put("reviewLocal", review)))
            val channel = TabExchange(dev, null, messages)
            assertEquals(guest, channel.open().key)
            assertEquals(review, channel.reviewLocal)
        }
        val own = TabMessages {}
        own.accept(frame(0, hello(shared = false).put("reviewLocal", true)))
        expect("WRONG_HOUSEHOLD") { TabExchange(dev, null, own).open() }
        val resume = TabMessages {}
        resume.accept(frame(0, hello(resume = true).put("reviewLocal", false)))
        expect("WRONG_HOUSEHOLD") { TabExchange(dev, guest, resume).open() }
        val malformed = TabMessages {}
        malformed.accept(frame(0, hello().put("reviewLocal", "true")))
        expect("INVALID_INVITATION") { TabExchange(dev, null, malformed).open() }
    }

    @Test fun largeMessagesInBothDirectionsRespectFrameSizeAndSequence() {
        lateinit var tab: TabMessages
        var frames = 0
        val phone = TabMessages {
            check(it.length < 33000)
            frames++
            tab.accept(it)
        }
        tab = TabMessages { phone.accept(it) }
        val payload = "🥗芋éSoup".repeat(125000)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val remote = executor.submit {
                repeat(2) {
                    val received = tab.receive(3)
                    assertEquals(it, received.getInt("sequence"))
                    assertEquals(payload, received.getString("text"))
                    tab.send(received)
                }
            }
            repeat(2) {
                phone.send(JSONObject().put("text", payload).put("sequence", it))
                assertEquals(payload, phone.receive(3).getString("text"))
            }
            remote.get(3, TimeUnit.SECONDS)
            assertTrue(frames > 100)
        } finally {
            phone.fail("CANCELLED")
            tab.fail("CANCELLED")
            executor.shutdownNow()
        }
    }

    @Test fun rejectsInvalidAcknowledgementsSequencesAndQueueOverflow() {
        lateinit var phone: TabMessages
        phone = TabMessages { phone.accept("ok:1:0") }
        expect("INVALID_FRAME") { phone.send(JSONObject().put("data", "a".repeat(25000))) }
        for (bad in listOf("sc1:1:0:1:e30=", "sc1:0:2:1:e30=", "sc1:0:0:0:e30=", "sc1:0:0:1:!!!!")) {
            val channel = TabMessages {}
            channel.accept(bad)
            expect("INVALID_FRAME") { channel.receive(0) }
        }
        val queue = TabMessages {}
        expect("TIMEOUT") { queue.receive(0) }
        repeat(3) { queue.accept(frame(0, hello())) }
        expect("INVALID_FRAME") { queue.receive(0) }
        val cancelled = TabMessages {}
        cancelled.fail("CANCELLED")
        expect("CANCELLED") { cancelled.receive(0) }
        expect("CANCELLED") { cancelled.send(hello()) }
    }

    @Test fun refusesCrossEnvironmentWrongIdentityAndSubstitutedOwnerBeforeAnyRequest() {
        val messages = TabMessages { fail("Household request leaked") }
        assertThrows(IllegalArgumentException::class.java) { TabExchange(prod, guest, messages) }
        fun reject(value: JSONObject, reason: String = "WRONG_HOUSEHOLD") {
            val input = TabMessages { fail("Unexpected request") }
            input.accept(frame(0, value))
            expect(reason) { TabExchange(dev, guest, input).open() }
        }
        reject(hello(prod))
        reject(hello().put("zone", "Kitchen"))
        reject(hello().put("account", "other"), "ACCOUNT_CHANGED")
        reject(hello(resume = true).put("owner", "other"))
        reject(hello(shared = false))
        reject(hello().put("sequence", 1), "INVALID_FRAME")
        reject(JSONObject().put("sequence", 0).put("error", "CANCELLED"), "CANCELLED")
    }

    @Test fun anAtomicRejectionRequiresEveryRecordAndNoEvidenceOfSuccess() {
        val marker = CloudRecords.food(Food(name = TEST_MARKER)).copy(tag = "marker")
        val a = CloudRecords.food(Food(name = "Rice")).copy(tag = "a")
        val b = CloudRecords.food(Food(name = "Tea")).copy(tag = "b")
        val changes = listOf(a, b).map { CloudOperation(it, "update", setOf("quantity")) }
        fun failure(row: CloudRecord, code: String) = JSONObject().put("recordName", row.id).put("serverErrorCode", code)
        val stale = failure(a, "CONFLICT")
        val sibling = failure(b, "ATOMIC_ERROR")
        val denied = failure(a, "PERMISSION_FAILURE")
        val unknown = failure(b, "NETWORK_UNAVAILABLE")
        fun checkReply(first: JSONObject, last: JSONObject, reason: String, topError: Boolean = false) {
            for (order in listOf(listOf(first, last), listOf(last, first))) {
                val api = CloudKitGateway(guest, object : CloudTransport {
                    override val environment = guest.environment
                    override fun request(path: String, body: JSONObject) = when (path) {
                        "public/users/caller" -> JSONObject().put("userRecordName", guest.account)
                        "shared/changes/zone" -> {
                            val zone = body.getJSONArray("zones").getJSONObject(0)
                            zone.put("records", JSONArray(listOf(marker.wire(), a.wire(), b.wire()))).put("moreComing", false)
                            JSONObject().put("zones", JSONArray().put(zone))
                        }
                        "shared/records/modify" -> JSONObject().put("records", JSONArray(order)).apply {
                            if (topError) put("serverErrorCode", "CONFLICT")
                        }
                        else -> error("Unexpected bridge request")
                    }
                })
                api.snapshot()
                expect(reason) { api.commit(changes) }
                expect("SNAPSHOT_REQUIRED") { api.commit(changes) }
            }
        }
        checkReply(stale, sibling, "CONFLICT")
        checkReply(denied, sibling, "WRITE_DENIED")
        checkReply(stale, b.wire(), "UNCONFIRMED_WRITE")
        checkReply(a.wire(), b.wire(), "UNCONFIRMED_WRITE", topError = true)
        checkReply(stale, unknown, "UNCONFIRMED_WRITE")
        checkReply(denied, stale, "UNCONFIRMED_WRITE") // Duplicate ID, no receipt for Tea.
        checkReply(denied, b.wire().put("serverErrorCode", "ATOMIC_ERROR"), "UNCONFIRMED_WRITE")
    }

    @Test fun ownerAndGuestSnapshotsUseExpectedZoneAndDevelopmentRequiresMarker() {
        for (site in CloudSite.entries) for (shared in listOf(true, false)) for (resume in listOf(true, false)) {
            val key = HouseholdKey("me", if (shared) "owner" else "me", site.zone, shared, site.environment)
            val scope = if (shared) "shared" else "private"
            lateinit var input: TabMessages
            var finished = false
            val paths = mutableListOf<String>()
            input = TabMessages { frame ->
                val command = JSONObject(String(Base64.getDecoder().decode(frame.substringAfterLast(':'))))
                if (command.optBoolean("done")) finished = true
                else {
                    val index = command.getInt("sequence")
                    paths += command.getString("path")
                    val response = if (index == 1) JSONObject().put("userRecordName", "me")
                    else {
                        val id = command.getJSONObject("body").getJSONArray("zones").getJSONObject(0).getJSONObject("zoneID")
                        assertEquals(site.zone, id.getString("zoneName"))
                        if (shared) assertEquals(key.owner, id.getString("ownerRecordName"))
                        else assertFalse(id.has("ownerRecordName"))
                        JSONObject().put("zones", JSONArray().put(JSONObject().put("zoneID", id)
                            .put("records", JSONArray()).put("moreComing", false)))
                    }
                    input.accept(frame(index, JSONObject().put("sequence", index).put("response", response)))
                }
            }
            val exchange = TabExchange(site, if (resume) key else null, input)
            val start = JSONObject(exchange.startMessage())
            assertEquals(if (!resume) "connect" else if (shared) "guest" else "owner", start.getString("mode"))
            assertFalse(start.has("account"))
            input.accept(frame(0, hello(site, shared, resume && shared)))
            val gateway = exchange.open()
            assertEquals(key, gateway.key)
            if (site == dev) expect("TEST_MARKER_REQUIRED") { gateway.snapshot() }
            else assertTrue(gateway.snapshot().isEmpty())
            assertEquals(listOf("public/users/caller", "$scope/changes/zone"), paths)
            exchange.finish(site == prod)
            exchange.close()
            assertTrue(finished)
        }
    }

    @Test fun removalChecksOwnerModeFreshSnapshotAndExactReceipt() {
        val owner = guest.personalKey()
        for (scenario in listOf("ok", "missing", "wrong", "changed", "unconfirmed", "plain")) {
            val paths = mutableListOf<String>()
            val removing = scenario !in setOf("plain", "missing")
            lateinit var input: TabMessages
            input = TabMessages { raw ->
                val cmd = JSONObject(String(Base64.getDecoder().decode(raw.substringAfterLast(':'))))
                val i = cmd.getInt("sequence")
                val path = cmd.getString("path")
                val body = cmd.getJSONObject("body")
                paths += path
                val id = JSONObject().put("zoneName", TEST_ZONE)
                val answer = when (path) {
                    "public/users/caller" -> JSONObject().put("userRecordName",
                        if (scenario == "changed" && i > 2) "other" else "me")
                    "private/changes/zone" -> {
                        if (scenario == "missing") JSONObject().put("zoneID", id).put("absent", true).put("account", "me")
                        else {
                            val marker = CloudRecords.food(Food(name = TEST_MARKER)).copy(tag = "m")
                            JSONObject().put("zones", JSONArray().put(JSONObject().put("zoneID", id)
                                .put("records", JSONArray().put(marker.wire())).put("moreComing", false)))
                        }
                    }
                    "private/household/remove" -> {
                        assertEquals(JSONObject().put("zoneID", id).toString(), body.toString())
                        JSONObject().put("account", "me").put("removed", scenario != "unconfirmed")
                            .put("zoneID", if (scenario == "wrong") id.put("ownerRecordName", "foreign") else id)
                    }
                    else -> error("Unexpected path")
                }
                input.accept(frame(i, JSONObject().put("sequence", i).put("response", answer)))
            }
            val channel = TabExchange(dev, owner, input, removing = removing)
            assertEquals(if (removing) "remove" else "owner", JSONObject(channel.startMessage()).getString("mode"))
            input.accept(frame(0, hello(dev, false).put("removing", removing)))
            val gateway = channel.open()
            expect("WRONG_HOUSEHOLD") { gateway.removePersonal() }
            if (scenario == "missing") {
                assertThrows(PersonalZoneRemoved::class.java) { gateway.snapshot() }
                assertEquals("public/users/caller", paths.last())
            } else {
                gateway.snapshot()
                when (scenario) {
                    "plain" -> expect("WRONG_HOUSEHOLD") { gateway.removePersonal() }
                    "changed" -> expect("ACCOUNT_CHANGED") { gateway.removePersonal() }
                    "wrong", "unconfirmed" -> expect("REMOVAL_UNCONFIRMED") { gateway.removePersonal() }
                    else -> gateway.removePersonal()
                }
            }
            expect("WRONG_HOUSEHOLD") { gateway.removePersonal() }
            if (removing) expect("INVALID_REQUEST") { channel.request("private/records/modify", JSONObject()) }
            assertEquals(if (removing && scenario != "changed") 1 else 0, paths.count { it.endsWith("/remove") })
            channel.close()
        }
        assertThrows(IllegalArgumentException::class.java) { TabExchange(dev, guest, TabMessages {}, removing = true) }
        assertThrows(IllegalArgumentException::class.java) { TabExchange(dev, null, TabMessages {}, removing = true) }
        val mismatch = TabMessages { error("Unexpected command") }
        mismatch.accept(frame(0, hello(dev, false)))
        expect("WRONG_HOUSEHOLD") { TabExchange(dev, owner, mismatch, removing = true).open() }
    }

    @Test fun setupNeedsExplicitPrivateHandshakeAndOneVerifiedReceiptBeforeRead() {
        for (shared in listOf(false, true)) {
            val messages = TabMessages { error("No request") }
            messages.accept(frame(0, hello(prod, shared).put("creating", shared)))
            expect("WRONG_HOUSEHOLD") { TabExchange(prod, null, messages, creating = true).open() }
        }
        for (scenario in listOf("ok", "account", "zone", "lost", "exists", "changed")) {
            lateinit var input: TabMessages
            val paths = mutableListOf<String>()
            input = TabMessages { raw ->
                val command = JSONObject(String(Base64.getDecoder().decode(raw.substringAfterLast(':'))))
                val i = command.getInt("sequence")
                val path = command.getString("path")
                val body = command.getJSONObject("body")
                paths += path
                val envelope = JSONObject().put("sequence", i)
                val id = JSONObject().put("zoneName", "Kitchen")
                when (path) {
                    "public/users/caller" -> envelope.put("response", JSONObject().put("userRecordName",
                        if (i > 2 && scenario == "changed") "different" else "me"))
                    "private/household/create" -> {
                        assertEquals(JSONObject().put("zoneID", id).toString(), body.toString())
                        if (scenario == "exists") envelope.put("error", "KITCHEN_EXISTS")
                        else envelope.put("response", JSONObject().put("created", scenario != "lost")
                            .put("account", if (scenario == "account") "them" else "me")
                            .put("zoneID", if (scenario == "zone") id.put("ownerRecordName", "other") else id))
                    }
                    "private/changes/zone" -> {
                        assertFalse(body.has("includePeople"))
                        envelope.put("response", JSONObject().put("zones", JSONArray().put(JSONObject()
                            .put("zoneID", id).put("moreComing", false).put("records", JSONArray()))))
                    }
                    else -> error("Unexpected path $path")
                }
                input.accept(frame(i, envelope))
            }
            val tab = TabExchange(prod, null, input, creating = true)
            assertEquals("create", JSONObject(tab.startMessage()).getString("mode"))
            input.accept(frame(0, hello(prod, false).put("creating", true)))
            val gateway = tab.open()
            expect("WRONG_HOUSEHOLD") { gateway.snapshot() }
            when (scenario) {
                "account", "lost" -> expect("SETUP_UNCONFIRMED") { gateway.createPersonal() }
                "zone" -> expect("UNEXPECTED_ZONE") { gateway.createPersonal() }
                "exists" -> expect("KITCHEN_EXISTS") { gateway.createPersonal() }
                else -> {
                    gateway.createPersonal()
                    if (scenario == "changed") expect("ACCOUNT_CHANGED") { gateway.snapshot() }
                    else assertTrue(gateway.snapshot().isEmpty())
                }
            }
            expect("WRONG_HOUSEHOLD") { gateway.createPersonal() }
            expect("INVALID_REQUEST") { tab.request("private/records/modify", JSONObject()) }
            expect("SNAPSHOT_REQUIRED") { gateway.uploadPhoto("anything", byteArrayOf()) }
            assertEquals(1, paths.count { it == "private/household/create" })
            assertEquals(scenario == "ok", "private/changes/zone" in paths)
            tab.close()
        }
    }

    @Test fun managingAccessRequiresTheRightOwnerAndCannotUseASyncOrLeaveChannel() {
        val owner = guest.copy(owner = guest.account, shared = false)
        for (key in listOf(null, guest)) {
            assertThrows(IllegalArgumentException::class.java) {
                TabExchange(dev, key, TabMessages {}, managing = true)
            }
        }
        val plain = TabMessages { fail("Unexpected command") }
        plain.accept(frame(0, hello(shared = false)))
        expect("WRONG_HOUSEHOLD") { TabExchange(dev, owner, plain).open().manage() }
        for (problem in listOf("mode", "account", "guest", "wrong-zone", "unknown", "cancelled", "stale",
            "wrong-action", "lost", "bad-list", "missing", "ok")) {
            lateinit var input: TabMessages
            var requests = 0
            input = TabMessages { data ->
                val command = JSONObject(String(Base64.getDecoder().decode(data.substringAfterLast(':'))))
                val index = command.getInt("sequence")
                assertEquals(++requests, index)
                val body = command.getJSONObject("body")
                assertEquals(index, body.length())
                val zone = body.getJSONObject("zoneID")
                assertEquals(1, zone.length())
                assertEquals(TEST_ZONE, zone.getString("zoneName"))
                val reply = JSONObject().put("sequence", index)
                val response = JSONObject().put("account", owner.account).put("zoneID", zone).put("action", "stop")
                if (index == 1) {
                    assertEquals("private/household/review", command.getString("path"))
                    if (problem == "wrong-zone") zone.put("zoneName", "Kitchen")
                    if (problem == "unknown") response.put("action", "delete")
                    if (problem == "cancelled") reply.put("error", "CANCELLED")
                } else {
                    assertEquals(2, index)
                    assertEquals("private/household/confirm", command.getString("path"))
                    assertEquals("stop", body.getString("action"))
                    if (problem == "stale") reply.put("error", "SHARE_CHANGED")
                    if (problem == "wrong-action") response.put("action", "remove")
                    if (problem == "lost") input.fail("CHANNEL_CLOSED")
                    val people = JSONArray().put(JSONObject().put("owner", true).put("me", problem != "bad-list")
                        .put("invited", false))
                    response.put("people", people).put("confirmed", problem != "missing")
                }
                input.accept(frame(index, reply.put("response", response)))
            }
            val channel = TabExchange(dev, owner, input, managing = true)
            assertEquals("manage", JSONObject(channel.startMessage()).getString("mode"))
            val greeting = hello(shared = problem == "guest").put("managing", problem != "mode")
            if (problem == "account") greeting.put("account", "other")
            input.accept(frame(0, greeting))
            if (problem in listOf("mode", "account", "guest")) {
                expect(if (problem == "account") "ACCOUNT_CHANGED" else "WRONG_HOUSEHOLD") { channel.open() }
                assertEquals(0, requests)
                continue
            }
            val gateway = channel.open()
            expect("WRONG_HOUSEHOLD") { gateway.snapshot() }
            expect("WRONG_HOUSEHOLD") { gateway.leave() }
            when (problem) {
                "ok" -> {
                    assertEquals("stop", gateway.manage())
                    assertEquals("Just you", gateway.people?.kitchenSummary(false))
                }
                "stale" -> expect("SHARE_CHANGED") { gateway.manage() }
                "cancelled" -> expect("CANCELLED") { gateway.manage() }
                "unknown" -> expect("INVALID_REQUEST") { gateway.manage() }
                else -> expect("OWNER_UNCONFIRMED") { gateway.manage() }
            }
            if (problem != "ok") assertNull(gateway.people)
            expect("WRONG_HOUSEHOLD") { gateway.manage() }
            assertEquals(if (problem in listOf("wrong-zone", "unknown", "cancelled")) 1 else 2, requests)
            channel.close()
        }
    }

    @Test fun leaveRequiresExplicitMatchingGuestSessionAndOnlyOneBoundReceipt() {
        val owner = guest.copy(owner = guest.account, shared = false)
        for (key in listOf(null, owner)) {
            assertThrows(IllegalArgumentException::class.java) {
                TabExchange(dev, key, TabMessages {}, leaving = true)
            }
        }
        val wrong = TabMessages { fail("Unexpected command") }
        wrong.accept(frame(0, hello(resume = true)))
        expect("WRONG_HOUSEHOLD") { TabExchange(dev, guest, wrong, leaving = true).open() }
        val normal = TabMessages { fail("Unexpected command") }
        normal.accept(frame(0, hello(resume = true)))
        expect("WRONG_HOUSEHOLD") { TabExchange(dev, guest, normal).open().leave() }

        for (problem in listOf("caller", "account", "owner", "zone", "receipt", "lost", "ok")) {
            lateinit var input: TabMessages
            var requests = 0
            input = TabMessages { frame ->
                val command = JSONObject(String(Base64.getDecoder().decode(frame.substringAfterLast(':'))))
                val index = command.getInt("sequence")
                val response = JSONObject()
                when (command.getString("path")) {
                    "public/users/caller" -> response.put("userRecordName", if (problem == "caller") "other" else guest.account)
                    "shared/household/leave" -> {
                        requests++
                        val body = command.getJSONObject("body")
                        assertEquals(1, body.length())
                        val zone = body.getJSONObject("zoneID")
                        assertEquals(guest.owner, zone.getString("ownerRecordName"))
                        assertEquals(guest.zone, zone.getString("zoneName"))
                        if (problem == "owner") zone.put("ownerRecordName", "other")
                        if (problem == "zone") zone.put("zoneName", "Kitchen")
                        if (problem == "lost") input.fail("CHANNEL_CLOSED")
                        response.put("zoneID", zone).put("left", problem != "receipt")
                            .put("account", if (problem == "account") "wrong" else guest.account)
                    }
                    else -> error("Unexpected request")
                }
                input.accept(frame(index, JSONObject().put("sequence", index).put("response", response)))
            }
            val exchange = TabExchange(dev, guest, input, leaving = true)
            assertEquals("leave", JSONObject(exchange.startMessage()).getString("mode"))
            input.accept(frame(0, hello(resume = true).put("leaving", true)))
            val gateway = exchange.open()
            expect("WRONG_HOUSEHOLD") { gateway.snapshot() }
            when (problem) {
                "ok" -> gateway.leave()
                "caller" -> expect("ACCOUNT_CHANGED") { gateway.leave() }
                else -> expect("LEAVE_UNCONFIRMED") { gateway.leave() }
            }
            if (problem != "caller") expect("WRONG_HOUSEHOLD") { gateway.leave() }
            assertEquals(if (problem == "caller") 0 else 1, requests)
            exchange.close()
        }
    }

    @Test fun missingZoneMustReferToTheSelectedMemberCache() {
        for (who in listOf("owner", "another", "me")) {
            val key = if (who == "me") guest.copy(owner = "me", shared = false) else guest
            val api = CloudKitGateway(key, object : CloudTransport {
                override val environment = key.environment
                override fun request(path: String, body: JSONObject): JSONObject {
                    if (path == "public/users/caller") return JSONObject().put("userRecordName", key.account)
                    val id = JSONObject().put("zoneName", TEST_ZONE).put("ownerRecordName", who)
                    val missing = JSONObject().put("zoneID", id).put("serverErrorCode", "ZONE_NOT_FOUND")
                    return JSONObject().put("zones", JSONArray().put(missing))
                }
            })
            when (who) {
                "owner" -> expect("ACCESS_UNCONFIRMED") { api.snapshot() }
                "another" -> expect("UNEXPECTED_ZONE") { api.snapshot() }
                "me" -> expect("ZONE_NOT_FOUND") { api.snapshot() }
            }
        }
    }

    @Test fun receiptMustMatchReturningMemberAndSurviveASecondIdentityCheck() {
        for (issue in listOf("ok", "legacy", "identity", "switched", "joining", "account", "owner", "zone",
                "extra", "mixed", "string", "missing")) {
            var calls = 0
            val api = CloudKitGateway(guest, object : CloudTransport {
                override val environment = guest.environment
                override fun request(path: String, body: JSONObject): JSONObject {
                    if (path == "public/users/caller") {
                        calls++
                        if (calls > 1 && issue == "identity") throw CloudFailure("ZONE_NOT_FOUND")
                        val switched = calls > 1 && issue == "switched"
                        return JSONObject().put("userRecordName", if (switched) "other" else guest.account)
                    }
                    assertEquals("shared/changes/zone", path)
                    if (issue == "legacy") throw CloudFailure("USER_DELETED_ZONE")
                    val id = body.getJSONArray("zones").getJSONObject(0).getJSONObject("zoneID")
                    val reply = JSONObject().put("membershipEnded", true).put("account", guest.account).put("zoneID", id)
                    when (issue) {
                        "account" -> reply.put("account", "other")
                        "owner" -> id.put("ownerRecordName", "another")
                        "zone" -> id.put("zoneName", "Kitchen")
                        "extra" -> id.put("another", true)
                        "mixed" -> reply.put("zones", JSONArray())
                        "string" -> reply.put("membershipEnded", "true")
                        "missing" -> reply.remove("zoneID")
                    }
                    return reply
                }
            }, returningMember = issue != "joining")
            when (issue) {
                "ok" -> {
                    assertEquals(guest, assertThrows(SharedZoneRemoved::class.java) { api.snapshot() }.household)
                    expect("WRONG_HOUSEHOLD") { api.snapshot() }
                }
                "switched" -> expect("ACCOUNT_CHANGED") { api.snapshot() }
                else -> expect("ACCESS_UNCONFIRMED") { api.snapshot() }
            }
            assertEquals(issue, issue == "ok", api.membershipEnded)
            assertEquals(issue, if (issue in listOf("ok", "identity", "switched")) 2 else 1, calls)
        }
    }

    @Test fun restoreUsesOnlyPrivateReadsOrTheSeparateSetupSession() {
        for (create in listOf(false, true)) {
            val input = TabMessages { error("Unexpected write") }
            val session = TabExchange(dev, null, input, creating = create, restoring = true)
            assertEquals(if (create) "create" else "restore", JSONObject(session.startMessage()).getString("mode"))
            input.accept(frame(0, hello(dev, false).put("personal", !create).put("creating", create)))
            val api = session.open()
            assertEquals(guest.personalKey(), api.key)
            expect("INVALID_REQUEST") { session.request("private/records/modify", JSONObject()) }
            expect("INVALID_REQUEST") { session.request("private/photos/stage", JSONObject()) }
            expect("INVALID_REQUEST") { session.request("shared/changes/zone", JSONObject()) }
            if (!create) expect("INVALID_REQUEST") { session.request("private/household/create", JSONObject()) }
            if (create) expect("INVALID_REQUEST") { session.request("private/photos/read", JSONObject()) }
            expect("WRONG_HOUSEHOLD") { api.removePersonal() }
            session.close()
        }
        for (greeting in listOf(hello(), hello(dev, false), hello().put("personal", true),
            hello(dev, false).put("creating", true), hello(dev, false).put("personal", true).put("owner", "them"))) {
            val input = TabMessages { error("Unexpected command") }
            input.accept(frame(0, greeting))
            expect("WRONG_HOUSEHOLD") { TabExchange(dev, null, input, restoring = true).open() }
        }
    }

    @Test fun personalModeIsPrivateAccountBoundAndCannotForwardAnyMutation() {
        val own = guest.personalKey()
        for (invalid in listOf(null, guest)) {
            assertThrows(IllegalArgumentException::class.java) { TabExchange(dev, invalid, TabMessages {}, preview = true) }
        }
        for (preview in listOf(true, false)) {
            val input = TabMessages { fail("Mismatched channel leaked a request") }
            input.accept(frame(0, hello(shared = false).put("personal", !preview)))
            expect("WRONG_HOUSEHOLD") { TabExchange(dev, own, input, preview = preview).open() }
        }
        val input = TabMessages { fail("Unexpected command") }
        input.accept(frame(0, hello(shared = false).put("personal", true)))
        val preview = TabExchange(dev, own, input, preview = true)
        assertEquals("personal", JSONObject(preview.startMessage()).getString("mode"))
        assertEquals(own, preview.open().key)
        for (path in listOf("private/records/modify", "private/photos/stage", "shared/changes/zone",
                "private/household/review", "shared/household/leave", "public/records/accept")) {
            expect("INVALID_REQUEST") { preview.request(path, JSONObject()) }
        }
    }

    @Test fun personalReadRequiresAConfirmedExitAndFreshSameAccountHandshake() {
        for (scenario in listOf("left", "removed", "unconfirmed", "wrong", "different", "ambiguous", "off")) {
            val leaving = scenario !in listOf("removed", "ambiguous")
            var received = 0
            var restarts = 0
            var ended = false
            lateinit var input: TabMessages
            input = TabMessages { message ->
                val request = JSONObject(String(Base64.getDecoder().decode(message.substringAfterLast(':'))))
                val answer = JSONObject()
                if (request.optBoolean("done")) {
                    if (request.optBoolean("reopen")) {
                        restarts++
                        assertTrue(request.getBoolean("success"))
                        input.accept(frame(++received, hello(shared = false).put("personal", scenario != "wrong")
                            .put("account", if (scenario == "different") "another" else guest.account)))
                    } else ended = true
                } else {
                    val command = request.getString("path")
                    when (command) {
                        "public/users/caller" -> answer.put("userRecordName", guest.account)
                        "shared/household/leave" -> answer.put("left", scenario != "unconfirmed")
                            .put("account", guest.account).put("zoneID", request.getJSONObject("body").getJSONObject("zoneID"))
                        "shared/changes/zone" -> if (scenario == "removed") {
                            val target = request.getJSONObject("body").getJSONArray("zones").getJSONObject(0)
                            answer.put("membershipEnded", true).put("account", guest.account)
                                .put("zoneID", target.getJSONObject("zoneID"))
                        } else answer.put("serverErrorCode", "PERMISSION_FAILURE")
                        else -> error("Unexpected call $command")
                    }
                    input.accept(frame(++received, JSONObject().put("sequence", request.getInt("sequence"))
                        .put("response", answer)))
                }
            }
            val channel = TabExchange(dev, guest, input, leaving = leaving)
            input.accept(frame(0, hello(resume = true).put("reopen", scenario != "off").put("leaving", leaving)))
            val api = channel.open()
            if (scenario != "off") expect("LEAVE_UNCONFIRMED") { channel.openPersonalAfterExit() }
            when (scenario) {
                "removed" -> assertThrows(SharedZoneRemoved::class.java) { api.snapshot() }
                "unconfirmed" -> expect("LEAVE_UNCONFIRMED") { api.leave() }
                "ambiguous" -> expect("PERMISSION_FAILURE") { api.snapshot() }
                else -> api.leave()
            }
            when (scenario) {
                "off" -> assertNull(channel.openPersonalAfterExit())
                "unconfirmed", "ambiguous" -> expect("LEAVE_UNCONFIRMED") { channel.openPersonalAfterExit() }
                "different" -> expect("ACCOUNT_CHANGED") { channel.openPersonalAfterExit() }
                "wrong" -> expect("WRONG_HOUSEHOLD") { channel.openPersonalAfterExit() }
                else -> {
                    assertEquals(guest.personalKey(), channel.openPersonalAfterExit()?.key)
                    expect("INVALID_SESSION") { channel.request("shared/changes/zone", JSONObject()) }
                    expect("LEAVE_UNCONFIRMED") { channel.openPersonalAfterExit() }
                }
            }
            assertEquals(if (scenario in listOf("off", "unconfirmed", "ambiguous")) 0 else 1, restarts)
            channel.finish(scenario == "left" || scenario == "removed")
            assertTrue(ended)
            channel.close()
        }
    }
}
