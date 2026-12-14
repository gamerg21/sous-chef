package com.georgevina.souschef

import android.content.ContentValues
import androidx.core.database.sqlite.transaction
import java.io.IOException
import kotlin.math.roundToLong
import org.json.JSONObject

private const val CLOUD_PAGE_BYTES = 7_000_000

internal open class CloudFailure(val code: String) : IOException(code)
// Only a rejected atomic record batch can authorize a new full snapshot
// in this browser session. A missing receipt must go through recover().
internal class CloudWriteConflict : CloudFailure("WRITE_CONFLICT")
internal class PersonalZoneRemoved : CloudFailure("PERSONAL_ZONE_REMOVED")
internal class SharedZoneRemoved(val household: HouseholdKey) : CloudFailure("SHARED_ZONE_REMOVED")
internal fun cloudCheck(condition: Boolean, code: String = "INVALID_RESPONSE") {
    if (!condition) throw CloudFailure(code)
}

internal data class CloudOperation(val record: CloudRecord, val kind: String, val keys: Set<String>) {
    fun wire(now: Long): JSONObject {
        val wire = record.wire(keys)
        if (kind == "delete") wire.remove("fields")
        else if (record.type in setOf(CloudType.PantryItem, CloudType.ShoppingItem)) {
            wire.getJSONObject("fields").put("updatedAt", JSONObject().put("type", "TIMESTAMP").put("value", now))
        }
        return JSONObject().put("operationType", kind).put("record", wire)
    }
}

internal interface CloudGateway {
    val key: HouseholdKey
    val people: List<HouseholdPerson>? get() = null
    // Return the whole zone or throw. Partial pages must never become deletions.
    fun snapshot(): Map<String, CloudRecord>
    fun removePersonal(): Unit = throw CloudFailure("WRONG_HOUSEHOLD")
    fun createPersonal(): Unit = throw CloudFailure("WRONG_HOUSEHOLD")
    fun manage(): String = throw CloudFailure("WRONG_HOUSEHOLD")
    fun leave(): Unit = throw CloudFailure("WRONG_HOUSEHOLD")
    fun downloadPhoto(digest: String): ByteArray = throw CloudFailure("PHOTO_UNAVAILABLE")
    fun uploadPhoto(digest: String, bytes: ByteArray): Unit = throw CloudFailure("PHOTO_UNAVAILABLE")
    fun commit(operations: List<CloudOperation>): Map<String, CloudRecord>
}

internal interface PhotoSnapshotGateway : CloudGateway {
    fun snapshotForSync(cache: CloudPhotoCache): Map<String, CloudRecord>
}

private fun CloudGateway.pull(cache: CloudPhotoCache) =
    if (this is PhotoSnapshotGateway) snapshotForSync(cache) else snapshot()

// A single snapshot of one household. Never send local photo identities
// to the browser to discover cache hits. A local edit can have a different
// photo from the last accepted CloudKit version.
internal class CloudPhotoCache(private val store: KitchenStore) {
    val key = requireNotNull(store.household)
    private val checked = mutableSetOf<String>()
    private val unverified = mutableSetOf<String>()

    fun needsConfirmation(id: String) = id in unverified

    private fun present(digest: String): Boolean {
        if (digest in checked) return true
        val bytes = store.photos.read(digest) ?: return false
        cloudCheck(photoDigest(bytes) == digest, "PHOTO_MISMATCH")
        checked.add(digest)
        return true
    }

    fun known(row: CloudRecord): String? {
        if (row.tag.isNullOrBlank()) return null
        val saved = store.writableDatabase.rawQuery(
            "SELECT fields FROM cloud_base WHERE id=? AND type=? AND tag=?",
            arrayOf(row.id, row.type.name, row.tag)
        ).use { cursor ->
            if (cursor.moveToFirst()) JSONObject(cursor.getString(0)) else null
        } ?: return null
        val version = CloudRecords.fromCache(saved)
        if (version.id != row.id || version.type != row.type || version.tag != row.tag) return null
        // Older baselines and recovered writes can contain the sent fields
        // with a later server tag. Require a confirmed photo for this tag.
        val digest = version.fields["photo"] as? String
        if (digest == null || saved.opt("verifiedPhoto") != digest) {
            unverified.add(row.id)
            return null
        }
        return digest.takeIf(::present)
    }

    fun ensure(digest: String, fetch: () -> ByteArray) {
        if (!present(digest)) receive(digest, fetch())
    }

    fun receive(digest: String, bytes: ByteArray) {
        cloudCheck(photoDigest(bytes) == digest, "PHOTO_MISMATCH")
        if (present(digest)) return
        PhotoCodec.decode(bytes, 200).recycle()
        store.photos.stage(bytes)
        checked.add(digest)
    }
}

internal object CloudMerge {
    fun reconcile(
        base: CloudRecord?, local: CloudRecord?, remote: CloudRecord?, consumed: Boolean = false,
        reviewingAmount: Boolean = false, onAmountConflict: () -> Unit = { throw AmountConflict() },
    ): CloudRecord? {
        val types = listOfNotNull(base, local, remote).map { it.type }.distinct()
        cloudCheck(types.size <= 1, "RECORD_TYPE_CHANGED")
        if (base == null) {
            if (local != null && remote != null) cloudCheck(local.fields == remote.fields, "RECORD_COLLISION")
            return remote ?: local
        }
        if (remote == null) return null
        // Only depletion by a cook represents a quantity delta. A deliberate
        // deletion still wins, including deletions queued by older versions.
        val cooked = consumed && base.type == CloudType.PantryItem
        val replaced = cooked && !sameLot(base, remote)
        if (local == null) return when {
            !cooked -> null
            replaced -> remote
            else -> afterConsumption(base, remote)
        }
        // The field merge must never label a number from one side with
        // the other side's unit. A cook on a replaced lot still yields
        // to the replacement, as it did before amount review.
        val replacedCook = replaced && sameLot(base, local)
        val unitChanged = local.fields["unit"] != base.fields["unit"] ||
            remote.fields["unit"] != base.fields["unit"]
        val holdAmount = (base.type == CloudType.PantryItem || base.type == CloudType.ShoppingItem) &&
            !local.sameAmount(remote) &&
            (reviewingAmount || (!local.sameAmount(base) && !replacedCook && unitChanged && !remote.sameAmount(base)))
        val fields = remote.fields.toMutableMap()
        if (holdAmount) {
            val quantity = remote.number("quantity")?.toDouble()
            cloudCheck(if (remote.type == CloudType.ShoppingItem) quantity == null || quantity > 0.0
                else quantity != null && quantity >= 0.0 && remote.string("unit").isNotBlank())
            onAmountConflict()
        }
        val selectedPackage = base.packageChoice(local, remote)
        for (key in base.fields.keys + local.fields.keys + remote.fields.keys) {
            if (selectedPackage != null && key in packageFields) {
                val value = selectedPackage.fields[key]
                if (value == null) fields.remove(key) else fields[key] = value
                continue
            }
            if (holdAmount && (key == "quantity" || key == "unit")) {
                val value = local.fields[key]
                if (value == null) fields.remove(key) else fields[key] = value
                continue
            }
            val original = base.fields[key]
            val mine = local.fields[key]
            val theirs = remote.fields[key]
            if (mine == original || mine == theirs) continue
            // A rejected refill update can race a unit change on retry.
            // Keep the replacement amount and still merge independent edits.
            if (replacedCook && key == "quantity") continue
            val value = when {
                theirs == original -> mine
                key == "quantity" && base.type == CloudType.PantryItem &&
                    local.fields["unit"] == remote.fields["unit"] && remote.fields["unit"] == base.fields["unit"] &&
                    original is Double && mine is Double && theirs is Double ->
                    ((theirs + mine - original).coerceAtLeast(0.0) * 1000).roundToLong() / 1000.0
                key == "updatedAt" && mine is Long && theirs is Long -> maxOf(mine, theirs)
                else -> mine
            }
            if (value == null) fields.remove(key) else fields[key] = value
        }
        return remote.copy(fields = fields)
    }

    private fun sameLot(base: CloudRecord, row: CloudRecord) =
        base.fields["createdAt"] == row.fields["createdAt"] &&
            base.fields["unit"] == row.fields["unit"] &&
            normalizeName(base.string("name")) == normalizeName(row.string("name"))

    private fun afterConsumption(base: CloudRecord, remote: CloudRecord): CloudRecord? {
        val original = base.number("quantity")?.toDouble() ?: return remote
        val current = remote.number("quantity")?.toDouble() ?: return remote
        if (current <= original) return null
        val remaining = ((current - original) * 1000).roundToLong() / 1000.0
        return remote.copy(fields = remote.fields + ("quantity" to remaining))
    }

    // Mirror ShoppingDuplicates on iOS. A second open line for the same
    // normalized food and unit means a duplicate request, not a second lot.
    // Keep the oldest identity, preserving its recipe link and local placement.
    fun collapseShopping(rows: MutableMap<String, CloudRecord>): Map<String, List<CloudRecord>> {
        val originals = mutableMapOf<String, List<CloudRecord>>()
        val groups = rows.values.filter {
            it.type == CloudType.ShoppingItem && it.number("checked")?.toLong() != 1L
        }.groupBy { normalizeName(it.string("name")) to normalizeName(it.string("unit")) }
        for (group in groups.values) {
            if (group.size < 2) continue
            val sorted = group.sortedWith(compareBy<CloudRecord> { it.number("createdAt")?.toLong() ?: 0L }
                .thenBy { it.id.uppercase() })
            val keep = sorted.first()
            originals[keep.id] = sorted
            val fields = keep.fields.toMutableMap()
            sorted.mapNotNull { it.number("quantity")?.toDouble() }.maxOrNull()?.let { fields["quantity"] = it }
            for (key in listOf("category", "note")) {
                val value = sorted.firstOrNull { it.string(key).isNotBlank() }?.string(key)
                if (value == null) fields.remove(key) else fields[key] = value
            }
            rows[keep.id] = keep.copy(fields = fields)
            sorted.drop(1).forEach { rows.remove(it.id) }
        }
        return originals
    }

    fun changes(remote: Map<String, CloudRecord>, local: Map<String, CloudRecord>) =
        (remote.keys + local.keys).mapNotNull { id ->
            val base = remote[id]
            val row = local[id]
            when {
                row == null -> CloudOperation(requireNotNull(base), "delete", emptySet())
                base == null -> CloudOperation(row.forUpload(null), "create", row.fields.keys)
                else -> {
                    cloudCheck(base.type == row.type, "RECORD_TYPE_CHANGED")
                    val changed = (row.fields.keys + base.fields.keys).filterTo(mutableSetOf()) {
                        row.fields[it] != base.fields[it]
                    }
                    if (changed.isEmpty()) null else CloudOperation(row.copy(tag = base.tag).forUpload(base), "update", changed)
                }
            }
        }
}

internal fun android.database.sqlite.SQLiteDatabase.cloudBaseline() = rawQuery("SELECT fields FROM cloud_base", null).use { cursor ->
    buildMap {
        while (cursor.moveToNext()) {
            val record = CloudRecords.fromCache(JSONObject(cursor.getString(0)))
            put(record.id, record)
        }
    }
}

// The durable queue is the difference between this household's SQLite data
// and the last fetched projection. A local transaction never needs a second
// successful write to enqueue its edits. Run under Kitchen's single writer.
internal class CloudSync(private val store: KitchenStore, private val placement: Placement) {
    private val database get() = store.writableDatabase
    init { require(store.household != null) }

    private fun requireActive() = cloudCheck(!store.isDetached(), "OFFLINE_KITCHEN")

    private fun local(): Map<String, CloudRecord> = buildMap {
        fun include(record: CloudRecord) {
            cloudCheck(put(record.id, record) == null, "RECORD_COLLISION")
        }
        store.items().forEach { include(CloudRecords.food(it)) }
        store.recipes().forEach { include(CloudRecords.recipe(it)) }
        store.meals().forEach { include(CloudRecords.meal(it)) }
        store.outcomes().forEach { include(CloudRecords.outcome(it)) }
    }

    private fun baseline() = database.cloudBaseline()

    internal fun pendingOperations() = CloudMerge.changes(baseline(), local())

    fun pending() = pendingOperations().size

    fun lastConfirmed(): Long? = database.rawQuery("SELECT confirmed FROM cloud_status WHERE id=1", null)
        .use { if (it.moveToFirst()) it.getLong(0) else null }

    // Individual page receipts can survive a later failure. Only mark the
    // whole exchange complete along with its final group cleanup.
    private fun confirm(batches: SyncBatches<*>) {
        check(database.inTransaction())
        batches.confirmed(database)
        database.execSQL("INSERT OR REPLACE INTO cloud_status(id,confirmed) VALUES (1,?)",
            arrayOf(System.currentTimeMillis()))
    }

    // Reverting a local edit can make the diff empty while its previous
    // upload still lacks a receipt. A sync must reconcile that write first.
    fun awaitingReceipt() = database.rawQuery("SELECT 1 FROM cloud_attempt LIMIT 1", null)
        .use { it.moveToFirst() }

    fun createPersonal(gateway: CloudGateway) {
        requireActive()
        cloudCheck(!gateway.key.shared && gateway.key == store.household, "WRONG_HOUSEHOLD")
        // A failed initial connection may have initialized SQLite. Only a
        // pristine cache may be used to open a newly created zone.
        val tables = listOf("food", "recipes", "meals", "outcomes", "cloud_base", "cloud_attempt",
            "household_imports", "cook", "recipe_inbox", "photos", "community_links", "sync_groups")
        cloudCheck(tables.none { table ->
            database.rawQuery("SELECT 1 FROM $table LIMIT 1", null).use { it.moveToFirst() }
        }, "PREVIOUS_KITCHEN")
        gateway.createPersonal()
        cloudCheck(restorePersonal(gateway), "SETUP_UNCONFIRMED")
    }

    fun removePersonal(gateway: CloudGateway, retain: () -> Unit) {
        requireActive()
        cloudCheck(!gateway.key.shared && gateway.key == store.household, "WRONG_HOUSEHOLD")
        cloudCheck(!awaitingReceipt() && pending() == 0, "UNSENT_CHANGES")
        val snapshot = gateway.snapshot()
        val saved = baseline()
        val unchanged = snapshot.size == saved.size && snapshot.all { (id, row) ->
            row.keepKnownDay(saved[id]) == saved[id]
        }
        cloudCheck(unchanged && !awaitingReceipt() && pending() == 0, "KITCHEN_CHANGED")
        for (digest in snapshot.values.mapNotNull { it.fields["photo"] as? String }.distinct()) {
            val bytes = store.photos.read(digest) ?: throw CloudFailure("PHOTO_UNAVAILABLE")
            cloudCheck(photoDigest(bytes) == digest, "PHOTO_MISMATCH")
            PhotoCodec.decode(bytes, 200).recycle()
        }
        // Detach before the destructive request. A dropped receipt must
        // never allow another sync to erase this phone's last good copy.
        retain()
        try {
            gateway.removePersonal()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            throw CloudFailure("REMOVAL_UNCONFIRMED")
        }
    }

    fun leave(gateway: CloudGateway) {
        cloudCheck(gateway.key.shared && store.household == gateway.key, "WRONG_HOUSEHOLD")
        cloudCheck(!awaitingReceipt() && pending() == 0, "UNSENT_CHANGES")
        cloudCheck(store.cookSession()?.keep != true && store.nextImport() == null, "KITCHEN_IN_USE")
        gateway.leave()
    }

    private fun saveBase(
        record: CloudRecord, observed: CloudRecord = record, attempted: String? = null,
        attemptedRecipe: JSONObject? = null,
    ) {
        cloudCheck(!record.tag.isNullOrEmpty(), "MISSING_CHANGE_TAG")
        database.replaceOrThrow("cloud_base", null, ContentValues().apply {
            put("id", record.id)
            put("type", record.type.name)
            put("tag", record.tag)
            put("fields", record.cached().apply {
                if (attempted != null) put("attemptedAmount", attempted)
                if (attemptedRecipe != null) put("attemptedRecipe", attemptedRecipe)
                val photo = record.fields["photo"] as? String
                if (photo != null && observed.fields["photo"] == photo) put("verifiedPhoto", photo)
            }.toString().also {
                // Leave the original journal intact if adding the receipt
                // would make the cached row too large for a cursor window.
                if (attemptedRecipe != null) cloudCheck(it.toByteArray().size <= 1_800_000, "UNCONFIRMED_WRITE")
            })
        })
    }

    private fun apply(row: CloudRecord, food: Food?) {
        store.photos.attach(row.fields["photo"] as? String)
        when (row.type) {
            CloudType.PantryItem, CloudType.ShoppingItem -> store.save(CloudRecords.toFood(row, food, placement))
            CloudType.Recipe -> store.saveRecipe(CloudRecords.toRecipe(row))
            CloudType.PlannedMeal -> store.saveMeal(CloudRecords.toMeal(row))
            CloudType.PantryOutcome -> store.recordOutcome(CloudRecords.toOutcome(row))
        }
    }

    // Keep all open lines until CloudKit accepts the tagged merge. Otherwise
    // a rejected duplicate delete becomes a user delete on the next fetch,
    // even when someone else just checked off or renamed that grocery.
    private data class Plan(
        val batches: SyncBatches<CloudOperation>,
        val groceries: Map<String, GroceryMerge>
    )

    // A large group can exceed SQLite's single-row read limit if every
    // grocery note is copied to the receipt. Only the keeper needs a merge
    // base. For every other line, compare a kitchen-scoped version instead.
    private class GroceryMerge(val keeper: CloudRecord, val others: Map<String, String>) {
        fun cached() = JSONObject().put("keeper", keeper.cached()).put("others", JSONObject(others))

        companion object {
            fun read(json: JSONObject): GroceryMerge {
                val others = json.getJSONObject("others")
                return GroceryMerge(CloudRecords.fromCache(json.getJSONObject("keeper")),
                    others.keys().asSequence().associateWith { others.getString(it) })
            }
        }
    }

    // Called in the same transaction as the receipt. A lost reply may be
    // recovered after more offline edits. Apply only the fields the cook
    // hasn't since edited, and never discard a changed second request.
    private fun finishGroceries(groups: Map<String, GroceryMerge>, saved: Map<String, CloudRecord?>) {
        if (groups.isEmpty()) return
        val foods = store.items().associateBy { it.id }
        for ((id, group) in groups) {
            val keeper = requireNotNull(saved[id])
            cloudCheck(keeper.type == CloudType.ShoppingItem && group.keeper.id == id)
            foods[id]?.let { food ->
                val current = CloudRecords.food(food)
                val merged = requireNotNull(CloudMerge.reconcile(group.keeper, current, keeper) {
                    database.markAmount(id)
                })
                if (current.fields != merged.fields) apply(merged, food)
            }
            for ((other, version) in group.others) {
                val food = foods[other] ?: continue
                if (food.shopping && food.foodVersion(store.scopeId) == version) store.remove(food)
            }
            database.delete("sync_groups", "action=?", arrayOf("groceries:$id"))
        }
    }

    // If the process died during a write, use the complete atomic batch to
    // establish whether it landed before merging further offline changes.
    private fun recover(before: MutableMap<String, CloudRecord>, remote: MutableMap<String, CloudRecord>): CloudFailure? {
        val groceries = mutableMapOf<String, GroceryMerge>()
        val attempt = database.rawQuery("SELECT id,operation FROM cloud_attempt", null).use { cursor ->
            buildMap {
                while (cursor.moveToNext()) {
                    val value = cursor.getString(1)
                    val id = cursor.getString(0)
                    val record = if (value == "delete") null else JSONObject(value)
                    record?.optJSONObject("openGroceries")?.let { groceries[id] = GroceryMerge.read(it) }
                    put(id, record?.let(CloudRecords::fromCache))
                }
            }
        }
        if (attempt.isEmpty()) return null
        for ((id, sent) in attempt) remote[id]?.let { remote[id] = it.keepKnownDay(sent) }
        val landed = attempt.all { (id, sent) ->
            val server = remote[id]
            val base = before[id]
            when {
                sent == null -> server == null
                server == null || server.type != sent.type -> false
                base == null -> server.fields["createdAt"] == sent.fields["createdAt"]
                else -> (base.fields.keys + sent.fields.keys).all {
                    sent.fields[it] == base.fields[it] || sent.fields[it] == server.fields[it]
                }
            }
        }
        if (landed) {
            finishGroceries(groceries, attempt)
            for ((id, sent) in attempt) confirmRecovered(id, sent, before, remote)
        } else {
            // The journal covers exactly one atomic batch. An update or delete
            // still at its original version proves the whole batch missed.
            // A missing create could have been deleted later, and unchanged
            // dependency records may have been sent only as guards.
            val missed = attempt.any { (id, sent) ->
                val old = before[id] ?: return@any false
                !old.tag.isNullOrBlank() && old == remote[id] &&
                    (sent == null || sent.fields != old.fields)
            }
            if (!missed && attempt.keys.any { before[it]?.tag != remote[it]?.tag }) {
                cloudCheck(groceries.isEmpty(), "UNCONFIRMED_WRITE")
                // A cook may already be visible while its stock has changed
                // again. Only retire matching side effects. Never infer the
                // quantity from the presence of a completed meal.
                val settled = settledCookRows(attempt, before, remote)
                val pending = attempt - settled
                val recipes = pending.filterValues { it?.type == CloudType.Recipe }
                val foods = pending - recipes.keys
                val holdAmounts = foods.isNotEmpty() && reviewInterruptedAmounts(foods, before, remote)
                val holdRecipes = recipes.isNotEmpty() && reviewInterruptedRecipes(recipes, before, remote)
                // All checks and choices share one transaction. If a row is
                // unsupported, leave the entire upload journal intact.
                for (id in settled) {
                    confirmRecovered(id, attempt[id], before, remote)
                    if (attempt[id] == null) database.clearConsumption(id)
                }
                database.delete("cloud_attempt", null, null)
                return when {
                    holdAmounts -> AmountConflict()
                    holdRecipes -> RecipeConflict()
                    else -> null
                }
            }
        }
        database.delete("cloud_attempt", null, null)
        return null
    }

    // A different checkout can pause the pull before normal reconciliation.
    // Retire the durable baseline for a confirmed deletion. Otherwise keep
    // exactly what landed and let the next merge apply later remote edits.
    private fun confirmRecovered(
        id: String, sent: CloudRecord?, before: MutableMap<String, CloudRecord>, remote: Map<String, CloudRecord>,
    ) {
        if (sent == null) {
            before.remove(id)
            database.delete("cloud_base", "id=?", arrayOf(id))
        } else {
            val observed = remote.getValue(id)
            val confirmed = sent.copy(tag = observed.tag)
            before[id] = confirmed
            saveBase(confirmed, observed)
        }
    }

    // A completed recipe or meal can have newer independent edits. Retain
    // the submitted snapshot as the merge base, just as for a full receipt.
    // The remaining fields will merge on the next pull after review.
    private fun settledCookRows(
        attempt: Map<String, CloudRecord?>, before: Map<String, CloudRecord>, remote: Map<String, CloudRecord>,
    ): Set<String> {
        val consumed = database.consumedLots()
        if (attempt.keys.none { it in consumed }) return emptySet()
        // applyPlan records the recipe first, then the lots, outcomes,
        // optional meal and shortages in the same local transaction. An
        // unrelated creation on this upload page is not a cooking receipt.
        val groups = mutableMapOf<String, MutableList<String>>()
        database.rawQuery("SELECT action,record FROM sync_groups WHERE action != 'legacy' AND action NOT LIKE '%:%' ORDER BY seq",
            null).use { rows ->
            while (rows.moveToNext()) groups.getOrPut(rows.getString(0)) { mutableListOf() }.add(rows.getString(1))
        }
        val linked = groups.values.filter { ids ->
            val recipe = attempt[ids.first()]
            recipe?.type == CloudType.Recipe && recipe.fields["lastCookedAt"] != null &&
                ids.any { it in consumed && it in attempt }
        }.flatten().toSet()
        val settled = mutableSetOf<String>()
        val current by lazy { local() }
        for ((id, sent) in attempt) {
            if (id !in linked) continue
            val old = before[id]
            val observed = remote[id]
            if (sent == null) {
                if (id in consumed && old?.type == CloudType.PantryItem && !old.tag.isNullOrBlank() &&
                    observed == null && id !in current) settled.add(id)
                continue
            }
            if (sent.id != id || observed == null || observed.id != id || observed.type != sent.type ||
                observed.tag.isNullOrBlank()) continue
            if (old == null) {
                val createdByCook = when (sent.type) {
                    CloudType.PantryOutcome -> sent.string("outcomeRaw") == "used"
                    CloudType.ShoppingItem -> sent.fields["checked"] == 0L
                    CloudType.Recipe -> sent.fields["lastCookedAt"] != null
                    CloudType.PlannedMeal -> sent.fields["cookedAt"] != null
                    CloudType.PantryItem -> false
                }
                if (createdByCook && sent.tag == null && current[id] == sent && observed.fields == sent.fields)
                    settled.add(id)
                continue
            }
            val (stamp, identity) = when (sent.type) {
                CloudType.Recipe -> "lastCookedAt" to "title"
                CloudType.PlannedMeal -> "cookedAt" to "recipeUUID"
                else -> continue
            }
            val cooked = sent.fields[stamp] as? Long ?: continue
            if (cooked <= 0 || old.tag.isNullOrBlank() || sent.tag != old.tag || old.tag == observed.tag ||
                old.fields[stamp] == cooked || observed.fields[stamp] != cooked ||
                sent.fields["updatedAt"] != cooked || sent.string(identity).isBlank()) continue
            if ((old.fields.keys + sent.fields.keys).any {
                    it != stamp && it != "updatedAt" && old.fields[it] != sent.fields[it]
                }) continue
            if (listOf(old, current[id], observed).all {
                    it != null && it.id == id && it.type == sent.type && it.string(identity) == sent.string(identity) &&
                        it.fields["createdAt"] == sent.fields["createdAt"]
                }) settled.add(id)
        }
        return settled
    }

    // Only updates of existing lists can be turned into section choices.
    // Reject the entire batch if any record has changed identity or also
    // submitted unrelated edits, including a photo or a new recipe.
    private fun reviewInterruptedRecipes(
        attempt: Map<String, CloudRecord?>, before: MutableMap<String, CloudRecord>,
        remote: Map<String, CloudRecord>,
    ): Boolean {
        val recipes = RecipeMerge(database)
        val local = mutableMapOf<String, CloudRecord>()
        val lists = RecipePart.entries.map { it.field }
        for ((id, candidate) in attempt) {
            val old = before[id] ?: throw CloudFailure("UNCONFIRMED_WRITE")
            val sent = candidate ?: throw CloudFailure("UNCONFIRMED_WRITE")
            val observed = remote[id] ?: throw CloudFailure("UNCONFIRMED_WRITE")
            val mine = CloudRecords.recipe(store.storedRecipe(id) ?: throw CloudFailure("UNCONFIRMED_WRITE"))
            cloudCheck(!old.tag.isNullOrBlank() && old.tag == sent.tag && !observed.tag.isNullOrBlank() &&
                old.tag != observed.tag && lists.any { old.fields[it] != sent.fields[it] } &&
                (old.fields.keys + sent.fields.keys).all {
                    it in lists || it == "updatedAt" || old.fields[it] == sent.fields[it]
                } && listOf(old, mine, sent, observed).all {
                    it.id == id && it.type == CloudType.Recipe && it.fields["createdAt"] == old.fields["createdAt"] &&
                        it.string("title") == old.string("title")
                }, "UNCONFIRMED_WRITE")
            local[id] = mine
            val merged = recipes.combine(old, mine, observed, requireNotNull(CloudMerge.reconcile(old, mine, observed)), sent)
            if (merged.fields != mine.fields) apply(merged, null)
            saveBase(observed, attemptedRecipe = recipes.receipt(id, old, sent))
            before[id] = observed
        }
        store.refreshCooking(local)
        return recipes.persist()
    }

    // A later write may have replaced the uploaded amount. Never guess
    // whether to subtract it again. Only measurement updates to surviving
    // items can be converted to absolute choices. Reject anything else,
    // including creates, deletes and operations on meals or outcomes.
    private fun reviewInterruptedAmounts(
        attempt: Map<String, CloudRecord?>, before: MutableMap<String, CloudRecord>,
        remote: Map<String, CloudRecord>,
    ): Boolean {
        val foods = store.items().associateBy { it.id }
        var paused = false
        for ((id, candidate) in attempt) {
            val old = before[id] ?: throw CloudFailure("UNCONFIRMED_WRITE")
            val sent = candidate ?: throw CloudFailure("UNCONFIRMED_WRITE")
            val observed = remote[id] ?: throw CloudFailure("UNCONFIRMED_WRITE")
            val food = foods[id] ?: throw CloudFailure("UNCONFIRMED_WRITE")
            val mine = CloudRecords.food(food)
            cloudCheck((old.type == CloudType.PantryItem || old.type == CloudType.ShoppingItem) &&
                !old.tag.isNullOrBlank() && old.tag == sent.tag && !observed.tag.isNullOrBlank() &&
                old.tag != observed.tag && !sent.sameAmount(old) &&
                (old.fields.keys + sent.fields.keys).all {
                    it == "quantity" || it == "unit" || old.fields[it] == sent.fields[it]
                } && listOf(mine, sent, observed).all {
                    it.id == id && it.type == old.type && it.fields["createdAt"] == old.fields["createdAt"] &&
                        it.string("name") == old.string("name")
                }, "UNCONFIRMED_WRITE")
            var hold = false
            val merged = requireNotNull(CloudMerge.reconcile(old, mine, observed, reviewingAmount = true) { hold = true })
            if (merged.fields != mine.fields) apply(merged, food)
            if (hold) {
                database.markAmount(id)
                paused = true
            }
            database.delete("sync_groups", "action=?", arrayOf("chosen:$id"))
            saveBase(observed, attempted = if (hold) CloudRecords.toFood(sent).reviewAmount() else null)
            before[id] = observed
        }
        // We already advanced the tags above. Remember to check for newly
        // reopened or matching shopping lines after all choices are made.
        attempt.keys.firstOrNull { before[it]?.type == CloudType.ShoppingItem }?.let(::deferGroceries)
        return paused
    }

    private fun deferGroceries(id: String) {
        database.delete("sync_groups", "action='groceries:deferred'", null)
        database.execSQL("INSERT INTO sync_groups(action,record) VALUES ('groceries:deferred',?)", arrayOf(id))
    }

    private fun reconcile(
        snapshot: Map<String, CloudRecord>,
        photos: CloudPhotoCache,
        restoring: Boolean = false,
    ): Plan = database.transaction {
        val before = baseline().toMutableMap()
        val remote = snapshot.mapValuesTo(linkedMapOf()) { (id, row) -> row.keepKnownDay(before[id]) }
        recover(before, remote)?.let { return@transaction Result.failure(it) }
        val local = local()
        // Resolve a lost response first. Our own confirmed deletion is no
        // longer in before, so it cannot be mistaken for another checkout.
        // A checkout must not take a fresh tag from a newer shopping
        // request and silently delete it. Remember exactly what the user
        // will review, without advancing any unrelated baselines.
        val spent = mutableSetOf<String>()
        val links = checkouts(before, local) { link ->
            if (link.edited || remote[link.grocery]?.fields != before[link.grocery]?.fields)
                spent.add(link.grocery)
        }
        val (removed, present) = links.partition { it.grocery !in remote }
        val edited = present.filter {
            it.reviewing || remote.getValue(it.grocery).fields != before.getValue(it.grocery).fields
        }
        if (removed.isNotEmpty() || edited.isNotEmpty()) {
            for (link in edited) {
                val request = remote.getValue(link.grocery)
                cloudCheck(request.type == CloudType.ShoppingItem, "RECORD_TYPE_CHANGED")
                cloudCheck(request.number("quantity")?.toDouble()?.let { it > 0 } != false)
                saveBase(request)
            }
            markCheckoutReview(removed)
            markCheckoutReview(edited, edited = true)
            return@transaction Result.failure(CheckoutConflict(edited.isNotEmpty()))
        }
        val foods = store.items().associateBy { it.id }
        val result = mutableMapOf<String, CloudRecord>()
        val consumed = consumedLots()
        val recipes = RecipeMerge(this)
        val reviewing = amountMarkers()
        val chosen = chosenAmounts()
        val held = mutableSetOf<String>()
        val ids = before.keys + local.keys + remote.keys
        var touchedShopping = false
        for (id in ids) {
            val server = remote[id]
            // With no purchase left to review, preserve the newer request.
            val combined = if (id in spent) {
                cloudCheck(server == null || server.type == CloudType.ShoppingItem, "RECORD_TYPE_CHANGED")
                server
            } else CloudMerge.reconcile(before[id], local[id], server, id in consumed,
                id in reviewing || id in chosen && server != null && before[id]?.sameAmount(server) == false) {
                held.add(id)
            }
            val merged = if (combined?.type == CloudType.Recipe && id in before && id in local && server != null)
                recipes.combine(before.getValue(id), local.getValue(id), server, combined)
            else combined
            // Keep the marker across rejected deletes and quantity updates.
            // An acknowledged upload clears it with the rest of the cook.
            if (id in consumed && merged == server) clearConsumption(id)
            if (merged != null) result[id] = merged
            if (server?.type == CloudType.ShoppingItem && server != before[id]) touchedShopping = true
            if (server == null) delete("cloud_base", "id = ?", arrayOf(id))
            else if (server != before[id] || photos.needsConfirmation(id)) {
                val attempted = if (id in held && id in reviewing) attemptedAmount(id) else null
                saveBase(server, attempted = attempted, attemptedRecipe = recipes.receipt(id))
            }
            if (id in chosen && (id in held || merged == null || server == null || merged.sameAmount(server)))
                delete("sync_groups", "action=?", arrayOf("chosen:$id"))
        }
        // Commit the normal field merge now. Duplicate cleanup below stays
        // provisional until its own page succeeds.
        for (id in ids) {
            val previous = local[id]
            val merged = result[id]
            if (previous?.fields != merged?.fields) {
                if (merged != null) apply(merged, foods[id])
                else if (previous != null) delete(previous.type.table, "id = ?", arrayOf(id))
            }
        }
        store.refreshCooking(local)
        for (id in reviewing - held) delete("sync_groups", "action=?", arrayOf("amount:$id"))
        for (id in held - reviewing) markAmount(id)
        val heldRecipes = recipes.persist()
        if (held.isNotEmpty() || heldRecipes) {
            // Resume duplicate cleanup on the next pull even if its tags
            // have already been seen. No upload or collapse until review.
            if (touchedShopping) deferGroceries(held.firstOrNull() ?: ids.first())
            return@transaction Result.failure(if (held.isNotEmpty()) AmountConflict() else RecipeConflict())
        }
        // A first read and a personal restore must leave existing duplicate
        // groceries alone. A failed page, however, must replan even if the
        // next snapshot has the same tags. Replace only our own group links.
        val retry = !restoring && delete("sync_groups", "action LIKE 'groceries:%'", null) > 0
        val groups = if (!restoring && (touchedShopping || retry) && (before.isNotEmpty() || local.isNotEmpty()))
            CloudMerge.collapseShopping(result) else emptyMap()
        val operations = CloudMerge.changes(remote, result).toMutableList()
        val changing = operations.mapTo(mutableSetOf()) { it.record.id }
        val staged = mutableMapOf<String, GroceryMerge>()
        val localOnly = mutableMapOf<String, GroceryMerge>()
        val groceries = if (groups.isEmpty()) emptyMap() else store.items().associateBy { it.id }
        for ((id, rows) in groups) {
            val group = GroceryMerge(rows.first(), rows.drop(1).associate {
                it.id to groceries.getValue(it.id).foodVersion(store.scopeId)
            })
            if (rows.none { it.id in changing }) {
                localOnly[id] = group
                continue
            }
            // Even an unchanged keeper needs a tag check when deleting
            // another server row. The wire encoder adds updatedAt, as on iOS.
            if (id !in changing) operations.add(CloudOperation(remote.getValue(id), "update", emptySet()))
            staged[id] = group
            for (row in rows) execSQL("INSERT INTO sync_groups(action,record) VALUES (?,?)",
                arrayOf("groceries:$id", row.id))
        }
        finishGroceries(localOnly, result)
        try {
            val now = System.currentTimeMillis()
            val batches = syncBatches(operations, remote, CLOUD_PAGE_BYTES, { it.record }, { it.kind == "delete" },
                photo = { op ->
                    val digest = op.record.fields["photo"] as? String
                    if (digest == null || "photo" !in op.keys) null
                    else digest to rawQuery("SELECT length(image) FROM photos WHERE digest=?", arrayOf(digest)).use {
                        cloudCheck(it.moveToFirst(), "PHOTO_UNAVAILABLE")
                        it.getLong(0)
                    }
                }) {
                // A successful update returns the complete record, even when
                // only one field changed. Leave space for response metadata.
                maxOf(it.wire(now).toString().toByteArray().size,
                    it.record.wire().toString().toByteArray().size) + 512
            }
            Result.success(Plan(batches, staged))
        } catch (_: SyncGroupTooLarge) { throw CloudFailure("BATCH_TOO_LARGE") }
    }.getOrThrow()

    private fun downloadPhotos(gateway: CloudGateway, remote: Map<String, CloudRecord>, cache: CloudPhotoCache) {
        // Validate all missing bytes before merging any records. Images staged
        // during an interrupted snapshot are unreferenced and expire automatically.
        for (key in remote.values.mapNotNull { it.fields["photo"] as? String }.distinct()) {
            cache.ensure(key) { gateway.downloadPhoto(key) }
        }
    }

    // Reopening a personal kitchen is a read, even when this device has
    // outstanding edits. Only an explicit sync may resolve an uncertain
    // write, merge a deletion or send the user's private offline work.
    fun restorePersonal(gateway: CloudGateway): Boolean {
        requireActive()
        cloudCheck(store.household == gateway.key && !gateway.key.shared, "WRONG_HOUSEHOLD")
        val cache = CloudPhotoCache(store)
        val remote = if (awaitingReceipt() || pending() != 0) gateway.snapshot() else gateway.pull(cache)
        if (awaitingReceipt() || pending() != 0) return false
        downloadPhotos(gateway, remote, cache)
        return database.transaction {
            if (awaitingReceipt() || pending() != 0) return@transaction false
            val batches = reconcile(remote, cache, restoring = true).batches
            cloudCheck(batches.pages.isEmpty() && pending() == 0, "INVALID_RESPONSE")
            confirm(batches)
            true
        }
    }

    fun sync(gateway: CloudGateway): Int {
        requireActive()
        cloudCheck(store.household == gateway.key, "WRONG_HOUSEHOLD")
        var sent = 0
        var retried = false
        while (true) {
            val cache = CloudPhotoCache(store)
            val remote = gateway.pull(cache)
            downloadPhotos(gateway, remote, cache)
            val (batches, groceries) = reconcile(remote, cache)
            try {
                for (changes in batches.pages) {
                    val page = changes.mapNotNull { change ->
                        val id = change.record.id
                        groceries[id]?.let { id to it }
                    }.toMap()
                    send(gateway, changes, page)
                    sent += changes.size
                }
            } catch (conflict: CloudWriteConflict) {
                if (retried || awaitingReceipt()) throw conflict
                // Earlier pages already advanced their own baselines. Rebuild
                // the remaining edits against fresh tags, including unit and
                // quantity changes, instead of resending the rejected request.
                retried = true
                continue
            }
            database.transaction { confirm(batches) }
            return sent
        }
    }

    private fun send(gateway: CloudGateway, changes: List<CloudOperation>, groceries: Map<String, GroceryMerge>) {
        val photos = changes.filter { "photo" in it.keys }
            .mapNotNull { it.record.fields["photo"] as? String }.distinct()
        for (key in photos) {
            val bytes = store.photos.read(key) ?: throw CloudFailure("PHOTO_UNAVAILABLE")
            cloudCheck(photoDigest(bytes) == key, "PHOTO_MISMATCH")
            gateway.uploadPhoto(key, bytes)
        }
        // Journal exactly one atomic request. Confirmed pages advance
        // their own baseline; untouched pages remain normal offline edits.
        database.transaction {
            for (operation in changes) {
                insertOrThrow("cloud_attempt", null, ContentValues().apply {
                    put("id", operation.record.id)
                    // Local-only recovery metadata, never part of a CloudKit request.
                    put("operation", if (operation.kind == "delete") "delete" else operation.record.cached().apply {
                        groceries[operation.record.id]?.let { put("openGroceries", it.cached()) }
                    }.toString())
                })
            }
        }
        val saved = try {
            gateway.commit(changes)
        } catch (e: Exception) {
            // Only a definitive rejection clears a submitted request.
            if (e is CloudWriteConflict ||
                e is CloudFailure && e.code in setOf("CONFLICT", "ATOMIC_REJECTED", "WRITE_DENIED")) {
                database.delete("cloud_attempt", null, null)
            }
            throw e
        }
        database.transaction {
            for (change in changes) {
                val id = change.record.id
                if (change.kind == "delete") delete("cloud_base", "id = ?", arrayOf(id))
                else {
                    val server = saved[id]?.keepKnownDay(change.record) ?: throw CloudFailure("UNCONFIRMED_WRITE")
                    cloudCheck(server.type == change.record.type && server.fields == change.record.fields, "UNCONFIRMED_WRITE")
                    saveBase(server)
                }
            }
            finishGroceries(groceries, saved)
            delete("cloud_attempt", null, null)
        }
    }
}
