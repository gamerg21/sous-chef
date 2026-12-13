package com.georgevina.souschef

import java.util.Base64
import org.json.JSONArray
import org.json.JSONObject

internal const val CLOUD_CONTAINER = "iCloud.com.georgevina.souschef"
internal const val TEST_ZONE = "SousChefAndroidTest"
internal const val TEST_MARKER = "Sous Chef Android Test"

internal interface CloudTransport {
    val environment: String
    fun request(path: String, body: JSONObject): JSONObject
}

private fun JSONObject.checked(): JSONObject {
    if (has("serverErrorCode")) throw CloudFailure(getString("serverErrorCode"))
    return this
}

private fun JSONObject.only(key: String): JSONObject {
    val result = checked().getJSONArray(key)
    cloudCheck(result.length() == 1)
    return result.getJSONObject(0).checked()
}

internal class CloudAccount(private val transport: CloudTransport, private val zone: String) {
    init {
        require(zone == "Kitchen" || (transport.environment == "development" && zone == TEST_ZONE))
    }

    fun identity(): String {
        val caller = transport.request("public/users/caller", JSONObject()).checked()
        return caller.getString("userRecordName").also { cloudCheck(it.isNotBlank(), "MISSING_IDENTITY") }
    }

    fun owner(): HouseholdKey {
        val me = identity()
        return HouseholdKey(me, me, zone, false, transport.environment)
    }

    private fun request(link: String): JSONObject {
        val invitation = KitchenInvitation.parse(link) ?: throw CloudFailure("INVALID_INVITATION")
        return JSONObject().put("shortGUIDs", JSONArray().put(JSONObject().put("value", invitation.code)))
    }

    fun inspect(link: String): HouseholdKey {
        val body = request(link)
        val account = identity()
        val result = transport.request("public/records/resolve", body).only("results")
        val id = result.getJSONObject("zoneID")
        val owner = id.getString("ownerRecordName")
        cloudCheck(result.getString("containerIdentifier") == CLOUD_CONTAINER &&
            result.getString("environment") == transport.environment &&
            result.getString("databaseScope") == "SHARED" &&
            result.getJSONObject("share").getString("recordName") == "cloudkit.zoneshare" &&
            id.getString("zoneName") == zone && owner.isNotBlank() && owner != "_defaultOwner" && owner != account,
            "INVALID_INVITATION")
        return HouseholdKey(account, owner, zone, true, transport.environment)
    }

    fun join(link: String, inspected: HouseholdKey): HouseholdKey {
        cloudCheck(inspect(link) == inspected, "INVITATION_CHANGED")
        transport.request("public/records/accept", request(link)).only("results")
        return inspected
    }
}

internal class CloudKitGateway(
    override val key: HouseholdKey,
    private val transport: CloudTransport,
    private val leaving: Boolean = false,
    private val managing: Boolean = false,
    private val creating: Boolean = false,
    private val removing: Boolean = false,
    private val ownerSession: Boolean = false,
    private val returningMember: Boolean = false,
) : PhotoSnapshotGateway {
    private val scope = if (key.shared) "shared" else "private"
    private fun zoneId() = JSONObject().put("zoneName", key.zone).apply {
        if (key.shared) put("ownerRecordName", key.owner)
    }
    private fun checkZone(id: JSONObject) {
        val owner = id.optString("ownerRecordName")
        cloudCheck(id.getString("zoneName") == key.zone &&
            (owner == key.owner || !key.shared && owner in listOf("", "_defaultOwner")), "UNEXPECTED_ZONE")
    }

    private fun verifyCaller() {
        cloudCheck(transport.environment == key.environment &&
            CloudAccount(transport, key.zone).identity() == key.account, "ACCOUNT_CHANGED")
    }

    private fun decode(record: JSONObject, deferred: Boolean = false): CloudRecord {
        cloudCheck(deferred || !record.has("deferredPhoto"))
        record.optJSONObject("zoneID")?.let(::checkZone)
        val parsed = CloudRecords.fromWire(record.checked())
        cloudCheck(!parsed.tag.isNullOrBlank(), "MISSING_CHANGE_TAG")
        return CloudRecords.canonical(parsed)
    }

    override var people: List<HouseholdPerson>? = null
        private set
    private var verified = false
    private val committed = mutableSetOf<String>()
    // A separate, one-shot member session. Never send a client-selected
    // record operation or a private database request to leave a household.
    private var leaveSent = false
    var membershipEnded = false
        private set
    override fun leave() {
        cloudCheck(leaving && !managing && key.shared && !leaveSent, "WRONG_HOUSEHOLD")
        verifyCaller()
        leaveSent = true
        val receipt = try {
            transport.request("shared/household/leave", JSONObject().put("zoneID", zoneId())).checked()
        } catch (e: CloudFailure) {
            if (e.code in setOf("ACCOUNT_CHANGED", "TEST_MARKER_REQUIRED", "UNEXPECTED_ZONE",
                    "AUTHENTICATION_REQUIRED", "PERMISSION_FAILURE")) throw e
            throw CloudFailure("LEAVE_UNCONFIRMED")
        } catch (_: java.io.IOException) {
            throw CloudFailure("LEAVE_UNCONFIRMED")
        } catch (_: org.json.JSONException) {
            throw CloudFailure("LEAVE_UNCONFIRMED")
        }
        cloudCheck(receipt.opt("left") == true && receipt.optString("account") == key.account &&
            receipt.optJSONObject("zoneID")?.optString("zoneName") == key.zone &&
            receipt.optJSONObject("zoneID")?.optString("ownerRecordName") == key.owner, "LEAVE_UNCONFIRMED")
        membershipEnded = true
    }

    // The owner makes one selection in Chrome. The phone checks the session
    // again after review. No participant identifier, link or raw share record
    // is an input to this channel.
    private var managementStarted = false
    override fun manage(): String {
        cloudCheck(managing && !leaving && !key.shared && !managementStarted &&
            transport.environment == key.environment, "WRONG_HOUSEHOLD")
        managementStarted = true
        fun request(step: String, action: String? = null): JSONObject {
            val body = JSONObject().put("zoneID", zoneId()).put("action", action)
            val answer = transport.request("private/household/$step", body).checked()
            val zone = answer.optJSONObject("zoneID")
            cloudCheck(answer.optString("account") == key.account && zone?.optString("zoneName") == key.zone &&
                zone.length() == 1, "OWNER_UNCONFIRMED")
            return answer
        }
        val action = request("review").optString("action")
        cloudCheck(action in setOf("invite", "resend", "remove", "cancel", "stop"), "INVALID_REQUEST")
        val result = try {
            request("confirm", action)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException ||
                e is CloudFailure && e.code in setOf("ACCOUNT_CHANGED", "SHARE_CHANGED", "ALREADY_INVITED",
                    "TEST_MARKER_REQUIRED")) throw e
            throw CloudFailure("OWNER_UNCONFIRMED")
        }
        val confirmed = householdPeople(result.optJSONArray("people"), key)
        cloudCheck(result.opt("confirmed") == true && result.optString("action") == action && confirmed != null &&
            (action != "stop" || confirmed.size == 1) &&
            (action !in setOf("invite", "resend") || confirmed.any { it.invited }), "OWNER_UNCONFIRMED")
        people = confirmed
        return action
    }

    private var removalSent = false
    override fun removePersonal() {
        cloudCheck(removing && ownerSession && !key.shared && verified && !removalSent, "WRONG_HOUSEHOLD")
        removalSent = true
        verified = false
        verifyCaller()
        val reply = transport.request("private/household/remove", JSONObject().put("zoneID", zoneId())).checked()
        cloudCheck(reply.opt("removed") == true && reply.optString("account") == key.account &&
            reply.getJSONObject("zoneID").toString() == zoneId().toString(), "REMOVAL_UNCONFIRMED")
    }

    private var setupSent = false
    private var created = false

    override fun createPersonal() {
        cloudCheck(creating && !key.shared && !leaving && !managing && !setupSent, "WRONG_HOUSEHOLD")
        setupSent = true
        verifyCaller()
        val reply = transport.request("private/household/create", JSONObject().put("zoneID", zoneId())).checked()
        cloudCheck(reply.opt("created") == true && reply.optString("account") == key.account, "SETUP_UNCONFIRMED")
        checkZone(reply.getJSONObject("zoneID"))
        created = true
    }

    override fun snapshot() = readSnapshot(null)

    override fun snapshotForSync(cache: CloudPhotoCache): Map<String, CloudRecord> {
        cloudCheck(cache.key == key, "WRONG_HOUSEHOLD")
        return readSnapshot(if (creating || removing) null else cache)
    }

    private fun readSnapshot(cache: CloudPhotoCache?): Map<String, CloudRecord> {
        cloudCheck(!membershipEnded && !removalSent && !leaving && !managing && (!creating || created), "WRONG_HOUSEHOLD")
        verified = false
        people = null
        committed.clear()
        verifyCaller()
        val records = mutableMapOf<String, CloudRecord>()
        val deferred = mutableSetOf<String>()
        val cursors = mutableSetOf<String>()
        var token: String? = null
        var participants: JSONArray?
        val types = CloudType.entries.map { it.name }
        do {
            val request = JSONObject().put("zoneID", zoneId()).put("resultsLimit", 10)
                .put("desiredRecordTypes", JSONArray(types)).put("syncToken", token)
            val body = JSONObject().put("zones", JSONArray().put(request)).put("includePeople", true)
            if (cache != null) body.put("deferPhotos", true)
            val response = try {
                val reply = transport.request("$scope/changes/zone", body)
                if (ownerSession && !key.shared && reply.opt("absent") == true) {
                    cloudCheck(!reply.has("zones") && !reply.has("serverErrorCode") &&
                        reply.optString("account") == key.account &&
                        reply.getJSONObject("zoneID").toString() == zoneId().toString())
                    verifyCaller()
                    throw PersonalZoneRemoved()
                }
                // A raw zone error (including one from an earlier bridge)
                // must never authorize discarding offline household edits.
                if (reply.has("membershipEnded")) {
                    val zone = reply.optJSONObject("zoneID")
                    cloudCheck(returningMember && key.shared && reply.length() == 3 &&
                        reply.opt("membershipEnded") == true && reply.opt("account") == key.account &&
                        zone?.length() == 2 && zone.opt("zoneName") == key.zone &&
                        zone.opt("ownerRecordName") == key.owner, "ACCESS_UNCONFIRMED")
                    verifyCaller()
                    membershipEnded = true
                    throw SharedZoneRemoved(key)
                }
                val zones = reply.optJSONArray("zones")
                if (zones?.length() == 1) zones.optJSONObject(0)?.optJSONObject("zoneID")?.let(::checkZone)
                reply.only("zones")
            } catch (e: CloudFailure) {
                if (key.shared && e.code in setOf("ZONE_NOT_FOUND", "USER_DELETED_ZONE"))
                    throw CloudFailure("ACCESS_UNCONFIRMED")
                throw e
            }
            checkZone(response.getJSONObject("zoneID"))
            val page = response.getJSONArray("records")
            for (index in 0 until page.length()) {
                val record = page.getJSONObject(index).checked()
                record.optJSONObject("zoneID")?.let(::checkZone)
                val id = record.getString("recordName")
                if (record.optBoolean("deleted")) {
                    cloudCheck(!record.has("deferredPhoto"))
                    records.remove(id)
                    deferred.remove(id)
                } else if (record.getString("recordType") in types) {
                    val delayed = record.has("deferredPhoto")
                    if (delayed) {
                        cloudCheck(cache != null && record.opt("deferredPhoto") == true &&
                            record.getString("recordType") in listOf("Recipe", "PantryItem") &&
                            !record.getJSONObject("fields").has("photo"))
                        deferred.add(id)
                    } else deferred.remove(id)
                    records[id] = decode(record, delayed)
                }
            }
            if (!response.getBoolean("moreComing")) {
                participants = response.optJSONArray("people")
                break
            }
            token = response.optString("syncToken")
            cloudCheck(token.isNotBlank() && cursors.add(token), "INCOMPLETE_SNAPSHOT")
        } while (true)
        if (key.zone == TEST_ZONE) cloudCheck(records.values.any {
            it.type == CloudType.PantryItem && it.string("name") == TEST_MARKER
        }, "TEST_MARKER_REQUIRED")
        // Resolve only surviving versions, after the final page and marker.
        // Older bridges return inline digests and need no extra protocol.
        if (deferred.isNotEmpty()) {
            val photos = requireNotNull(cache)
            for (id in deferred) {
                val row = records.getValue(id)
                val digest = photos.known(row) ?: fetchPhoto(row, photos)
                records[id] = row.copy(fields = row.fields + ("photo" to digest))
            }
            verifyCaller()
        }
        people = householdPeople(participants, key)
        verified = true
        return records
    }

    private fun fetchPhoto(row: CloudRecord, cache: CloudPhotoCache): String {
        val request = JSONObject().put("recordName", row.id).put("recordType", row.type.name)
            .put("recordChangeTag", row.tag)
        val reply = transport.request("$scope/photos/read", request).checked()
        cloudCheck(reply.opt("recordName") == row.id && reply.opt("recordType") == row.type.name &&
            reply.opt("recordChangeTag") == row.tag, "PHOTO_MISMATCH")
        val digest = reply.getString("digest")
        cloudCheck(digest.matches(Regex("[a-f0-9]{64}")), "PHOTO_MISMATCH")
        cache.receive(digest, photoBytes(reply))
        return digest
    }

    override fun downloadPhoto(digest: String): ByteArray {
        cloudCheck(verified, "SNAPSHOT_REQUIRED")
        val reply = transport.request("$scope/photos/read", JSONObject().put("digest", digest)).checked()
        return photoBytes(reply)
    }

    private fun photoBytes(reply: JSONObject): ByteArray {
        val data = reply.getString("data")
        cloudCheck(data.length <= 2_000_000, "PHOTO_TOO_LARGE")
        cloudCheck(data.isNotEmpty(), "PHOTO_MISMATCH")
        return try {
            Base64.getDecoder().decode(data)
        } catch (_: IllegalArgumentException) {
            throw CloudFailure("PHOTO_MISMATCH")
        }
    }

    override fun uploadPhoto(digest: String, bytes: ByteArray) {
        cloudCheck(verified && !creating && !removing, "SNAPSHOT_REQUIRED")
        val body = JSONObject().put("digest", digest).put("data", Base64.getEncoder().encodeToString(bytes))
        val reply = transport.request("$scope/photos/stage", body).checked()
        cloudCheck(reply.getString("digest") == digest, "PHOTO_MISMATCH")
    }

    override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
        cloudCheck(!creating && !removing && verified && operations.isNotEmpty() && operations.size <= SYNC_BATCH_LIMIT, "SNAPSHOT_REQUIRED")
        verified = false
        cloudCheck(operations.all { committed.add(it.record.id) }, "RECORD_COLLISION")
        verifyCaller()
        val now = System.currentTimeMillis()
        val body = JSONObject().put("zoneID", zoneId()).put("atomic", true)
            .put("operations", JSONArray(operations.map { it.wire(now) }))
        val response = try {
            val reply = transport.request("$scope/records/modify", body)
            // An ambiguous result must keep the page journal. In particular, never
            // classify the whole page by an error that happens to arrive first.
            if (reply.has("records")) cloudCheck(!reply.has("serverErrorCode") && !reply.has("ckErrorCode") &&
                !reply.optBoolean("hasErrors") && (reply.optJSONArray("errors")?.length() ?: 0) == 0,
                "UNCONFIRMED_WRITE")
            reply.checked().getJSONArray("records")
        } catch (e: CloudFailure) {
            if (e.code == "WRITE_CONFLICT") throw CloudWriteConflict()
            throw e
        }
        val expected = operations.associateBy { it.record.id }.toMutableMap()
        val saved = mutableMapOf<String, CloudRecord>()
        val failures = mutableListOf<String>()
        cloudCheck(response.length() == operations.size, "UNCONFIRMED_WRITE")
        for (i in 0 until response.length()) {
            val record = response.getJSONObject(i)
            record.optJSONObject("zoneID")?.let(::checkZone)
            val id = record.optString("recordName")
            val operation = expected.remove(id) ?: throw CloudFailure("UNCONFIRMED_WRITE")
            when {
                record.has("serverErrorCode") || record.has("ckErrorCode") -> {
                    cloudCheck(!record.has("fields") && record.opt("deleted") != true, "UNCONFIRMED_WRITE")
                    failures.add(record.optString("serverErrorCode", record.optString("ckErrorCode")))
                }
                operation.kind == "delete" -> cloudCheck(record.opt("deleted") == true, "UNCONFIRMED_WRITE")
                else -> {
                    cloudCheck(!record.optBoolean("deleted"), "UNCONFIRMED_WRITE")
                    saved[id] = decode(record)
                }
            }
        }
        cloudCheck(expected.isEmpty(), "UNCONFIRMED_WRITE")
        if (failures.isNotEmpty()) {
            val rejected = setOf("CONFLICT", "SERVER_RECORD_CHANGED", "PERMISSION_FAILURE", "ATOMIC_ERROR")
            cloudCheck(failures.size == operations.size && failures.all { it in rejected }, "UNCONFIRMED_WRITE")
            throw CloudFailure(when {
                "PERMISSION_FAILURE" in failures -> "WRITE_DENIED"
                failures.any { it != "ATOMIC_ERROR" } -> "CONFLICT"
                else -> "ATOMIC_REJECTED"
            })
        }
        // Later pages use disjoint IDs from the same complete snapshot.
        // A failed receipt keeps this channel closed to further writes.
        verified = true
        return saved
    }
}
