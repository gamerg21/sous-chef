package com.georgevina.souschef

import android.database.sqlite.SQLiteDatabase
import androidx.core.database.sqlite.transaction
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject

internal typealias ServerPublish = suspend (() -> Unit) -> Unit

internal fun SQLiteDatabase.addServerWrites() {
    execSQL("""CREATE TABLE IF NOT EXISTS server_writes (
        singleton INTEGER PRIMARY KEY CHECK (singleton=1), device TEXT NOT NULL,
        sequence INTEGER NOT NULL, pending TEXT)""")
    execSQL("CREATE TABLE IF NOT EXISTS server_sent (id TEXT PRIMARY KEY NOT NULL, snapshot TEXT NOT NULL)")
}

internal fun SQLiteDatabase.serverPending() =
    rawQuery("SELECT pending FROM server_writes", null).use { if (it.moveToFirst()) it.getString(0) else null }

// One outstanding atomic batch per offline kitchen. Resolve an interrupted
// attempt before any new upload or download can advance the local baseline.
internal class ServerSync(private val api: ServerWriter, private val home: ServerHome) {
    fun run(store: KitchenStore, rules: Placement, upload: Boolean) = runBlocking {
        exchange(store, rules, upload) { it() }
    }

    suspend fun exchange(store: KitchenStore, rules: Placement, upload: Boolean, publish: ServerPublish) {
        require(store.source == api.session.key(home))
        val db = store.writableDatabase
        val pending = db.serverPending()?.let(::JSONObject)
        if (pending != null && !pending.has("refreshCook"))
            finish(store, pending, true, rules, refreshOnly = !upload, publish = publish)
        val refreshCook = store.serverCookState() == ServerCookState.Refreshing
        if (refreshCook) publish(ServerMirror(api, home).stage(store, rules, prune = true))
        if (upload) {
            val capabilities = api.rows(home, "companion:capabilities")
            if (capabilities.optInt("version") != 1)
                throw ServerIssue("Update your server to sync edits. Downloads still work.")
            // Snapshot all tables together. Local saves can proceed while the
            // network is busy, including a cook that touches several tables.
            val batches = uploads(store, capabilities, rules, publish)
            for (changes in batches.pages) {
                currentCoroutineContext().ensureActive()
                val request = prepare(store, changes)
                finish(store, request, false, rules, publish = publish)
            }
            batches.confirmed(db)
        }
        if (!refreshCook || upload) publish(ServerMirror(api, home).stage(store, rules, prune = upload))
    }

    fun importer(local: KitchenStore, target: KitchenStore) = ServerImport(local, target, api, home)

    suspend fun importLocal(local: KitchenStore, store: KitchenStore, review: ServerImportReview, rules: Placement) {
        require(local.source == null && review.destination == api.session.key(home) && store.source == review.destination)
        val request = prepare(store, review.changes, importReview = review, photoSource = local)
        try {
            finish(store, request, false, rules) { apply -> apply() }
        } catch (e: ServerSessionEnded) {
            throw e
        } catch (e: java.io.IOException) {
            if (e is ServerIssue) throw e
            throw ServerIssue("Couldn’t confirm the import. Refresh from server to check the result.")
        }
        try {
            ServerMirror(api, home).refresh(store, rules)
        } catch (e: ServerSessionEnded) {
            throw e
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            throw ServerIssue("Import saved on the server. Refresh to download the copies.")
        }
    }

    suspend fun cook(store: KitchenStore, rules: Placement, recipe: Recipe, session: CookSession, plan: CookingPlan) {
        require(store.source == api.session.key(home))
        val db = store.writableDatabase
        if (store.serverCookState() != ServerCookState.None)
            throw ServerIssue("Check the previous cook before updating stock again.")
        db.serverPending()?.let { finish(store, JSONObject(it), true, rules) { apply -> apply() } }
        val capability = api.rows(home, "companion:capabilities")
        if (capability.optInt("version") != 1 || !capability.optBoolean("cooking"))
            throw ServerIssue("Update your server for shared cooking, or update the offline copy.")
        val batches = uploads(store, capability, rules, { it() }) {
            // Validate before sending anything. Independent earlier edits
            // can be acknowledged first, but deduct stock exactly once.
            store.cookRequest(recipe, session, plan, store.serverBase())
        }
        for (page in batches.pages.dropLast(1)) {
            finish(store, prepare(store, page), false, rules) { apply -> apply() }
        }
        // The recipe or meal may now have a server identity. Recheck the
        // cooking preview and resolve those IDs before the atomic deduction.
        val cook = db.transaction { store.cookRequest(recipe, session, plan, store.serverBase()) }
        val request = prepare(store, batches.pages.lastOrNull().orEmpty(), cook, session)
        finish(store, request, false, rules) { apply -> apply() }
        batches.confirmed(db)
        ServerMirror(api, home).refresh(store, rules, prune = true)
    }

    private suspend fun uploads(store: KitchenStore, capabilities: JSONObject, rules: Placement, publish: ServerPublish,
                                validate: () -> Unit = {}): SyncBatches<ServerChange> {
        val guarded = capabilities.optBoolean("checkout")
        val review = guarded && capabilities.optBoolean("checkoutReview")
        // The user may have finished a lot while its grocery was waiting
        // for review. Restore the saved request before planning any delete.
        if (store.readableDatabase.rawQuery("SELECT 1 FROM sync_groups WHERE action LIKE 'review:edited:%' LIMIT 1", null)
                .use { it.moveToFirst() }) {
            publish {
                store.writableDatabase.transaction {
                    val rows = store.serverBase().mapValues { it.value.row }
                    checkouts(rows, store.serverRows()) { link ->
                        if (link.edited) {
                            store.save(CloudRecords.toFood(rows.getValue(link.grocery), placement = rules))
                            delete("sync_groups", "action=?", arrayOf(link.action))
                        }
                    }
                }
            }
        }
        val legacyPurchases = mutableMapOf<String, CloudRecord>()
        val legacy = mutableListOf<Pair<ServerBase, Boolean>>()
        val legacyRecipes = mutableMapOf<ServerBase, JSONObject>()
        val (batches, purchases) = store.writableDatabase.transaction {
            validate()
            val base = store.serverBase()
            val local = store.serverRows()
            val spent = mutableSetOf<String>()
            val links = checkouts(base.mapValues { it.value.row }, local) { spent.add(it.grocery) }
                .associateBy { it.grocery }
            if (links.values.any { it.reviewing }) throw ServerIssue(CHECKOUT_NOTICE)
            if (store.amountReviews().isNotEmpty()) throw ServerIssue(AMOUNT_NOTICE)
            if (store.recipeReviews().isNotEmpty()) throw ServerIssue(RECIPE_NOTICE)
            val changes = serverChanges(base, local)
            for (change in changes) {
                val row = change.sent ?: continue
                val entry = base[row.id] ?: continue
                val old = entry.row
                if (row.type == CloudType.Recipe) {
                    val fields = change.op.getJSONObject("fields")
                    val lists = RecipePart.entries.filter { fields.has(it.argument) }
                    if (lists.isNotEmpty()) {
                        val args = old.arguments()
                        val expected = JSONObject()
                        for (part in lists) expected.put(part.argument, args.getJSONArray(part.argument))
                        if (capabilities.optBoolean("recipeReview")) change.op.put("expectedRecipe", expected)
                        else legacyRecipes[entry] = expected
                    }
                    continue
                }
                if (row.type !in setOf(CloudType.PantryItem, CloudType.ShoppingItem) || row.sameAmount(old)) continue
                if (!capabilities.optBoolean("amountReview")) {
                    legacy.add(base.getValue(row.id) to change.op.has("expectedUnit"))
                    continue
                }
                change.op.put("expectedAmount", JSONObject()
                    .put("quantity", old.fields["quantity"] ?: JSONObject.NULL)
                    .put("unit", old.fields["unit"] ?: JSONObject.NULL))
            }
            for (change in changes) {
                val id = change.op.getString("localId")
                if (id !in links && id !in spent) continue
                val old = base.getValue(id)
                if (guarded && id in links) change.op.put("checkout", true)
                if (review) change.op.put("expectedGrocery", old.row.expectedGrocery())
                else legacyPurchases[old.remoteId] = old.row
            }
            store.planUploads(base, changes) to links.mapKeys { base.getValue(it.key).remoteId }
        }
        // Older v1 servers can confirm an earlier deletion but cannot test
        // the precondition atomically. Never send them an unknown field.
        if (legacyPurchases.isNotEmpty()) {
            val groceries = api.rows(home, "shoppingList:get").rows("items", 20_000) { it }.associateBy { it.id() }
            val missing = legacyPurchases.keys - groceries.keys
            if (missing.isNotEmpty()) {
                // Absence from a partial download alone is not a deletion.
                val verified = absentGroceries(missing)
                val reviews = verified.mapNotNull { purchases[it] }
                if (reviews.isNotEmpty()) {
                    publish { store.writableDatabase.transaction { markCheckoutReview(reviews) } }
                    throw ServerIssue(CHECKOUT_NOTICE)
                }
                if (verified != missing) throw ServerIssue("Couldn’t verify this grocery. Refresh from server before syncing.")
            }
            if (legacyPurchases.any { (id, before) -> groceries[id]?.let { !before.matchesGrocery(it) } == true }) {
                publish(ServerMirror(api, home).stage(store, rules, prune = false))
                if (store.checkoutReviews().isNotEmpty()) throw ServerIssue(CHECKOUT_NOTICE)
                throw ServerIssue("Shopping list refreshed. Sync again to send any remaining edits.")
            }
        }
        // Older servers reject unknown arguments. Check the affected lists
        // before sending any page, then refresh only on a mismatch. A race
        // between this read and the commit still needs server support.
        if (legacyRecipes.isNotEmpty()) {
            val rows = api.rows(home, "recipes:list").rows("recipes", 20_000) { it }.associateBy { it.id() }
            for ((before, expected) in legacyRecipes) {
                val row = rows[before.remoteId]
                    ?: throw ServerIssue("Couldn’t verify this recipe. Refresh from server before syncing.")
                if (before.matchesRecipeLists(row, expected)) continue
                publish(ServerMirror(api, home).stage(store, rules, prune = false))
                if (store.recipeReviews().isNotEmpty()) throw ServerIssue(RECIPE_NOTICE)
                throw ServerIssue("Recipes refreshed. Sync again to send any remaining edits.")
            }
        }
        for ((kind, edits) in legacy.groupBy { it.first.row.type }) {
            val operation = if (kind == CloudType.PantryItem) "inventory:list" else "shoppingList:get"
            val rows = api.rows(home, operation).rows("items", 20_000) { it }.associateBy { it.id() }
            for ((before, relative) in edits) {
                val row = rows[before.remoteId]
                    ?: throw ServerIssue("Couldn’t verify this amount. Refresh from server before syncing.")
                val unit = if (row.isNull("unit")) "" else row.getString("unit")
                val quantity = if (row.isNull("quantity")) null else row.getDouble("quantity")
                if (before.row.string("unit") == unit &&
                    (relative || before.row.number("quantity")?.toDouble() == quantity)) continue
                publish(ServerMirror(api, home).stage(store, rules, prune = false))
                if (store.amountReviews().isNotEmpty()) throw ServerIssue(AMOUNT_NOTICE)
                throw ServerIssue("Household amounts refreshed. Sync again to send any remaining edits.")
            }
        }
        return batches
    }

    private fun absentGroceries(ids: Set<String>) =
        ids.chunked(SYNC_BATCH_LIMIT).flatMap { group ->
            api.absent(home, JSONArray(group.map { JSONObject().put("kind", "ShoppingItem").put("id", it) }))
                .filter { it in group }
        }.toSet()

    private fun KitchenStore.planUploads(base: Map<String, ServerBase>, changes: List<ServerChange>): SyncBatches<ServerChange> {
        return try {
            // Reserve space for the household, sequence and optional cook.
            // Photo bytes are uploaded separately, as before.
            readableDatabase.syncBatches(changes, base.mapValues { it.value.row }, 948_000,
                { it.sent ?: base.getValue(it.op.getString("localId")).row },
                { it.op.optBoolean("deleted") }) { it.op.toString().toByteArray().size }
        } catch (_: SyncGroupTooLarge) {
            throw ServerIssue("One linked set of edits is too large to sync together. Your changes are still on this device.")
        }
    }

    // The server resolves recipeLocalId only within the current transaction.
    // For earlier pages use the ID from their persisted acknowledgments. Never
    // infer it from titles, pending requests or the latest editable tables.
    private fun SQLiteDatabase.resolveRecipeLinks(ops: JSONArray) {
        val local = mutableSetOf<String>()
        val acknowledged = mutableMapOf<String, String>()
        for (index in 0 until ops.length()) {
            val op = ops.getJSONObject(index)
            if (op.getString("kind") == CloudType.Recipe.name && !op.optBoolean("deleted"))
                local.add(op.getString("localId"))
            val link = op.optString("recipeLocalId")
            if (link.isEmpty() || link in local) continue
            val remoteId = acknowledged.getOrPut(link) {
                rawQuery("SELECT remoteId,fields FROM server_base WHERE id=?", arrayOf(link)).use { cursor ->
                    if (cursor.moveToFirst()) {
                        val row = CloudRecords.fromCache(JSONObject(cursor.getString(1)))
                        if (row.type == CloudType.Recipe && row.id == link) return@getOrPut cursor.getString(0)
                    }
                    throw ServerIssue("The linked recipe isn’t confirmed. Refresh your kitchen before syncing.")
                }
            }
            ops.put(index, JSONObject(op.toString()).apply {
                remove("recipeLocalId")
                getJSONObject("fields").put("recipeId", remoteId)
            })
        }
    }

    private fun prepare(store: KitchenStore, changes: List<ServerChange>, cook: JSONObject? = null,
                        session: CookSession? = null, importReview: ServerImportReview? = null,
                        photoSource: KitchenStore = store): JSONObject {
        val db = store.writableDatabase
        val (device, sequence) = db.rawQuery("SELECT device,sequence FROM server_writes", null).use {
            if (it.moveToFirst()) it.getString(0) to it.getLong(1) else newId() to 1L
        }
        val request = JSONObject().put("householdId", home.id).put("device", device)
            .put("sequence", sequence).put("changes", JSONArray(changes.map { it.op })).put("cook", cook)
            .put("importRevision", importReview?.revision)
        // Never split a cook, restock or reviewed import across transactions.
        if (changes.size > SYNC_BATCH_LIMIT || request.toString().toByteArray().size > 950_000)
            throw ServerIssue("Too many changes for one sync. Your offline changes are still on this device.")
        // Use the remaining request budget for server IDs (recipe or photo,
        // at most one per change). Same-page recipe links keep their UUIDs.
        db.resolveRecipeLinks(request.getJSONArray("changes"))
        val uploads = mutableMapOf<String, String>()
        for ((index, change) in changes.withIndex()) {
            val photo = change.photo ?: continue
            request.getJSONArray("changes").getJSONObject(index).put("photoId", uploads.getOrPut(photo) {
                val data = photoSource.photos.read(photo) ?: throw ServerIssue("A photo is missing. Reattach it before syncing.")
                if (photoDigest(data) != photo) throw ServerIssue("A photo changed. Review it before syncing.")
                api.upload(data)
            })
        }
        val body = request.toString()
        require(body.toByteArray().size <= 1_040_000)
        db.transaction {
            check(serverPending() == null)
            if (importReview != null)
                execSQL("INSERT INTO server_sent VALUES ('import',?)", arrayOf(importReview.links().toString()))
            if (cook != null) {
                if (session == null || session != store.cookSession()) throw StalePlan()
                store.updateSession(session.copy(serverToken = cook.getString("token")))
            }
            for ((_, row) in changes) if (row != null) {
                val snapshot = row.cached().toString()
                require(snapshot.toByteArray().size <= 1_500_000)
                execSQL("INSERT INTO server_sent VALUES (?,?)", arrayOf(row.id, snapshot))
            }
            execSQL("INSERT OR REPLACE INTO server_writes VALUES (1,?,?,?)", arrayOf(device, sequence, body))
        }
        // Deserialize the saved representation for both first send and retry.
        return JSONObject(body)
    }

    private suspend fun finish(store: KitchenStore, request: JSONObject, settle: Boolean, rules: Placement,
                               refreshOnly: Boolean = false, publish: ServerPublish) {
        require(request.getString("householdId") == home.id)
        if (settle) request.put("settle", true)
        currentCoroutineContext().ensureActive()
        val reply = api.commit(request)
        val ops = request.getJSONArray("changes")
        val results = reply.getJSONArray("results")
        val applied = reply.getBoolean("applied")
        require(reply.getString("householdId") == home.id &&
            reply.getString("device") == request.getString("device") &&
            reply.getLong("sequence") == request.getLong("sequence") &&
            results.length() == if (applied) ops.length() else 0)
        publish {
            store.writableDatabase.transaction {
                if (request.has("importRevision")) {
                    if (applied) finishImportReceipt(request, results)
                    delete("server_sent", null, null)
                    execSQL("UPDATE server_writes SET pending=NULL, sequence=sequence+1")
                    return@transaction
                }
                val current = store.serverRows()
                val linked = store.serverBase().entries.associate { it.value.remoteId to it.key }.toMutableMap()
                for (i in 0 until results.length()) {
                    val op = ops.getJSONObject(i)
                    val result = results.getJSONObject(i)
                    val local = op.getString("localId")
                    val remote = result.id()
                    require(result.getString("localId") == local && (!op.has("remoteId") || op.getString("remoteId") == remote))
                    if (op.optBoolean("deleted")) {
                        delete("server_base", "id=?", arrayOf(local))
                        linked.remove(remote)
                        continue
                    }
                    val snapshot = rawQuery("SELECT snapshot FROM server_sent WHERE id=?", arrayOf(local)).use {
                        check(it.moveToFirst())
                        it.getString(0)
                    }
                    val existing = linked[remote]
                    if (existing != null && existing != local) {
                        require(result.getBoolean("merged") && op.getString("kind") == CloudType.ShoppingItem.name)
                        // The server folded this grocery into a previously linked
                        // item. Preserve any later edits made after the lost reply.
                        if (current[local] == CloudRecords.fromCache(JSONObject(snapshot)))
                            delete("food", "id=?", arrayOf(local))
                        continue
                    }
                    linked[remote] = local
                    execSQL("INSERT OR REPLACE INTO server_base (id,remoteId,fields,received) VALUES (?,?,?,?)",
                        arrayOf(local, remote, snapshot, System.currentTimeMillis()))
                }
                delete("server_sent", null, null)
                val refresh = request.optJSONObject("cook")?.let { store.recordCookReceipt(it, reply, applied) }
                execSQL("UPDATE server_writes SET pending=?, sequence=sequence+1", arrayOf(refresh))
            }
        }
        if (!applied && (0 until ops.length()).any { ops.getJSONObject(it).optBoolean("checkout") }) {
            // The declined sequence is now closed, even after a lost receipt.
            // Verify the missing shopping IDs against this kitchen explicitly.
            val purchases = store.writableDatabase.transaction {
                val before = store.serverBase()
                val links = checkouts(before.mapValues { it.value.row }, store.serverRows()).associateBy { it.grocery }
                (0 until ops.length()).mapNotNull { i ->
                    val op = ops.getJSONObject(i)
                    if (!op.optBoolean("checkout")) null else links[op.getString("localId")]?.let {
                        op.getString("remoteId") to it
                    }
                }.toMap()
            }
            val missing = absentGroceries(purchases.keys).map { purchases.getValue(it) }
            if (missing.isNotEmpty()) {
                publish { store.writableDatabase.transaction { markCheckoutReview(missing) } }
                if (!refreshOnly) throw ServerIssue(CHECKOUT_NOTICE)
            }
        }
        // Reconnection and manual refresh already pull the household next.
        // Let that pull create reviews so a conflict cannot cancel sign-in.
        if (!applied && !refreshOnly && (0 until ops.length()).any {
                val op = ops.getJSONObject(it)
                op.has("expectedAmount") || op.has("expectedGrocery") || op.has("expectedRecipe")
            }) {
            // A declined receipt is durable before the read. If that read
            // fails, the next attempt still carries the original precondition.
            publish(ServerMirror(api, home).stage(store, rules, prune = false))
            if (store.checkoutReviews().isNotEmpty()) throw ServerIssue(CHECKOUT_NOTICE)
            if (store.amountReviews().isNotEmpty()) throw ServerIssue(AMOUNT_NOTICE)
            if (store.recipeReviews().isNotEmpty()) throw ServerIssue(RECIPE_NOTICE)
            if (!settle && (0 until ops.length()).any { ops.getJSONObject(it).has("expectedRecipe") })
                throw ServerIssue("Household changes downloaded. Sync again to send any remaining edits.")
        }
        if (!applied && !settle) throw ServerIssue("The server cancelled the interrupted sync. Try again.")
    }
}
