package com.georgevina.souschef

import android.database.sqlite.SQLiteDatabase
import androidx.core.database.sqlite.transaction
import java.util.UUID

// Lives with this membership's cache. Keep receipts even after a household
// deletion so a retry cannot restore an item someone chose to remove.
internal fun SQLiteDatabase.addHouseholdImports() {
    execSQL("CREATE TABLE IF NOT EXISTS household_imports (copyId TEXT PRIMARY KEY NOT NULL)")
}

internal data class KitchenTransferReview(
    val destination: HouseholdKey,
    val recipes: List<Recipe>,
    val items: List<Food>,
    val meals: List<PlannedMeal>,
    val history: List<PantryOutcome>,
    val photos: Set<String>,
    val receipts: Set<String>,
    val combined: Int,
    val remaining: Int,
    val skipped: Int,
    val unlinked: Int,
    // Pin the target rows the review used, including matches that need no edit.
    val existing: List<Food>,
    // Process-local only. Never put a personal snapshot in SQLite or saved UI state.
    val personal: PersonalKitchen? = null,
    val offline: OfflineKitchen? = null,
) {
    val total get() = receipts.size
}

internal fun HouseholdKey.personalKey(): HouseholdKey {
    require(shared)
    return copy(owner = account, shared = false)
}

// Only a fresh read of the member's own private zone can supply this source.
// Never open an arbitrary offline cache, keep a browser connection alive in
// a dialog, or publish pending private edits as a side effect of copying.
internal class PersonalKitchen private constructor(
    val key: HouseholdKey,
    val recipes: List<Recipe>,
    val items: List<Food>,
    val meals: List<PlannedMeal>,
    val history: List<PantryOutcome>,
) {
    private val photos = mutableMapOf<String, ByteArray>()

    fun photo(key: String, read: ((String) -> ByteArray)? = null) = photos.getOrPut(key) {
        val bytes = read?.invoke(key) ?: throw CloudFailure("PHOTO_UNAVAILABLE")
        cloudCheck(bytes.size in 1..PhotoCodec.MAX_BYTES && photoDigest(bytes) == key, "PHOTO_MISMATCH")
        PhotoCodec.decode(bytes, 200).recycle()
        bytes
    }

    companion object {
        fun read(api: CloudGateway, destination: HouseholdKey, rules: Placement): PersonalKitchen {
            cloudCheck(api.key.account == destination.account, "ACCOUNT_CHANGED")
            cloudCheck(destination.shared && api.key == destination.personalKey(), "WRONG_HOUSEHOLD")
            val recipes = mutableListOf<Recipe>()
            val items = mutableListOf<Food>()
            val meals = mutableListOf<PlannedMeal>()
            val history = mutableListOf<PantryOutcome>()
            val rows = api.snapshot()
            // Stable order across downloads, even when the page boundaries change.
            for ((id, row) in rows.toSortedMap()) {
                cloudCheck(row.id == id && !row.tag.isNullOrBlank(), "INCOMPLETE_SNAPSHOT")
                when (row.type) {
                    CloudType.Recipe -> recipes.add(CloudRecords.toRecipe(row))
                    CloudType.PlannedMeal -> meals.add(CloudRecords.toMeal(row))
                    CloudType.PantryOutcome -> history.add(CloudRecords.toOutcome(row))
                    CloudType.PantryItem, CloudType.ShoppingItem -> {
                        if (api.key.zone == TEST_ZONE && row.type == CloudType.PantryItem &&
                            row.string("name") == TEST_MARKER) continue
                        items.add(CloudRecords.toFood(row, placement = rules))
                    }
                }
            }
            return PersonalKitchen(api.key, recipes, items, meals, history)
        }
    }
}

internal class KitchenTransfer private constructor(
    private val local: KitchenStore?,
    private val personal: PersonalKitchen?,
    private val target: KitchenStore,
    rules: Placement,
) {
    constructor(local: KitchenStore, target: KitchenStore, rules: Placement) : this(local, null, target, rules)

    private val key = requireNotNull(target.household)
    private val sync = CloudSync(target, rules)
    private val offline = local?.source as? OfflineKitchen

    init {
        require(local?.source == null || offline != null && target.canRestore(offline))
        require((local != null) xor (personal != null))
        require(personal == null || key.shared && personal.key == key.personalKey())
    }

    companion object {
        fun previewPersonal(api: CloudGateway, target: KitchenStore, rules: Placement): KitchenTransferReview {
            val key = requireNotNull(target.household)
            val sync = CloudSync(target, rules)
            cloudCheck(sync.pending() == 0 && !sync.awaitingReceipt(), "UNSENT_CHANGES")
            val source = PersonalKitchen.read(api, key, rules)
            return KitchenTransfer(null, source, target, rules).plan(api::downloadPhoto)
        }

        fun confirmPersonal(review: KitchenTransferReview, target: KitchenStore, rules: Placement) {
            cloudCheck(review.destination == target.household && review.personal != null, "WRONG_HOUSEHOLD")
            KitchenTransfer(null, review.personal, target, rules).confirm(review)
        }
    }

    // An owner reconnecting after removal is restoring their own records.
    // Keep those UUIDs and use the original namespace for local imports so
    // bringing the same local kitchen across again cannot duplicate them.
    private val namespace = key.copy(revision = 0).database + (personal?.let { ":private:${it.key.database}" } ?: "")
    private fun id(type: CloudType, original: String) = if (offline != null) original else
        UUID.nameUUIDFromBytes("$namespace:$type:$original".toByteArray()).toString().uppercase()

    fun review() = plan(null)

    private fun plan(readPhoto: ((String) -> ByteArray)?): KitchenTransferReview {
        cloudCheck(!target.isDetached() && (offline == null || target.canRestore(offline)), "WRONG_HOUSEHOLD")
        cloudCheck(!sync.awaitingReceipt() && sync.pending() == 0, "UNSENT_CHANGES")
        val copied = target.readableDatabase.rawQuery("SELECT copyId FROM household_imports", null).use { c ->
            buildSet { while (c.moveToNext()) add(c.getString(0)) }
        }
        val existing = target.items()
        val linked = target.recipes().associateTo(mutableMapOf()) { it.id.uppercase() to it.id }
        fun recipeId(original: String): String {
            val mapped = id(CloudType.Recipe, original)
            return linked[mapped.uppercase()] ?: mapped
        }
        val occupied = buildMap {
            for (id in linked.keys) put(id, CloudType.Recipe)
            for (row in existing) put(row.id.uppercase(), if (row.shopping) CloudType.ShoppingItem else CloudType.PantryItem)
            for (row in target.meals()) put(row.id.uppercase(), CloudType.PlannedMeal)
            for (row in target.outcomes()) put(row.id.uppercase(), CloudType.PantryOutcome)
        }
        val receipts = mutableSetOf<String>()
        val photos = mutableSetOf<String>()
        var remaining = 0
        var skipped = 0
        var unlinked = 0
        var messageSize = 0L
        var imageSize = 0L

        // Keep each review within one atomic bridge write. Leave space for
        // the envelope, existing grocery metadata and concurrent edits.
        fun include(copyId: String, record: () -> CloudRecord): Boolean {
            val identity = copyId.uppercase()
            if (identity in copied || identity in occupied) {
                if (offline != null && identity in occupied)
                    cloudCheck(occupied[identity] == record().type, "RECORD_TYPE_CHANGED")
                skipped++
                return false
            }
            if (receipts.size >= 180 || remaining > 0) {
                remaining++
                return false
            }
            val row = record()
            val bytes = CloudOperation(row, "create", row.fields.keys).wire(System.currentTimeMillis())
                .toString().toByteArray().size + 1
            val photo = (row.fields["photo"] as? String)?.takeUnless { it in photos }
            val size = when {
                photo == null -> 0
                personal != null -> personal.photo(photo, readPhoto).size
                else -> requireNotNull(local).readableDatabase.rawQuery(
                    "SELECT length(image) FROM photos WHERE digest=?", arrayOf(photo)
                ).use { c ->
                    cloudCheck(c.moveToFirst(), "PHOTO_UNAVAILABLE")
                    c.getInt(0)
                }
            }
            if (messageSize + bytes > 7_000_000 || imageSize + size > 22_000_000) {
                cloudCheck(receipts.isNotEmpty(), "BATCH_TOO_LARGE")
                remaining++
                return false
            }
            messageSize += bytes
            imageSize += size
            if (photo != null) photos.add(photo)
            cloudCheck(receipts.add(identity), "RECORD_COLLISION")
            return true
        }

        val recipes = (personal?.recipes ?: requireNotNull(local).recipes()).mapNotNull { original ->
            val row = original.copy(id = id(CloudType.Recipe, original.id))
            if (!include(row.id) { CloudRecords.recipe(row) }) return@mapNotNull null
            linked[row.id.uppercase()] = row.id
            row
        }
        val meals = (personal?.meals ?: requireNotNull(local).meals()).mapNotNull { original ->
            val row = original.copy(id = id(CloudType.PlannedMeal, original.id),
                recipeId = recipeId(original.recipeId))
            if (!include(row.id) { CloudRecords.meal(row) }) return@mapNotNull null
            if (row.recipeId.uppercase() !in linked) unlinked++
            row
        }
        fun Food.match() = normalizeName(name) to normalizeName(unit)
        val open = existing.filter { it.shopping && !it.checked }
            .sortedWith(compareBy<Food> { it.createdAt }.thenBy { it.id })
            .groupBy { it.match() }.mapValues { it.value.first() }.toMutableMap()
        val items = mutableMapOf<String, Food>()
        var combined = 0
        for (original in (personal?.items ?: requireNotNull(local).items())) {
            if (offline != null && key.zone == TEST_ZONE && !original.shopping && original.name == TEST_MARKER) continue
            val type = if (original.shopping) CloudType.ShoppingItem else CloudType.PantryItem
            val row = original.copy(id = id(type, original.id),
                recipeId = original.recipeId?.let(::recipeId))
            if (!include(row.id) { CloudRecords.food(row) }) continue
            if (!row.shopping || row.checked) {
                items[row.id] = row
                continue
            }
            val match = open[row.match()]
            val keep = if (match == null) row else {
                // Retain the household identity, link and nonempty notes.
                combined++
                match.copy(quantity = when {
                    row.unspecified -> match.quantity
                    match.unspecified -> row.quantity
                    else -> maxOf(row.quantity, match.quantity)
                }, unspecified = match.unspecified && row.unspecified,
                    category = match.category.ifBlank { row.category }, note = match.note.ifBlank { row.note })
            }
            open[row.match()] = keep
            items[keep.id] = keep
        }
        val history = (personal?.history ?: requireNotNull(local).outcomes()).mapNotNull { original ->
            val row = original.copy(id = id(CloudType.PantryOutcome, original.id))
            row.takeIf { include(row.id) { CloudRecords.outcome(row) } }
        }
        return KitchenTransferReview(key, recipes, items.values.toList(), meals, history, photos, receipts,
            combined, remaining, skipped, unlinked, existing, personal, offline)
    }

    fun confirm(expected: KitchenTransferReview) {
        cloudCheck(expected.destination == key && expected.total > 0, "WRONG_HOUSEHOLD")
        target.writableDatabase.transaction {
            val plan = review()
            cloudCheck(plan == expected, "REVIEW_CHANGED")
            for (digest in plan.photos) {
                val bytes = personal?.photo(digest) ?: local?.photos?.read(digest)
                    ?: throw CloudFailure("PHOTO_UNAVAILABLE")
                cloudCheck(photoDigest(bytes) == digest, "PHOTO_MISMATCH")
                PhotoCodec.decode(bytes, 200).recycle()
                target.photos.stage(bytes)
                cloudCheck(target.photos.read(digest)?.contentEquals(bytes) == true, "PHOTO_MISMATCH")
                target.photos.attach(digest)
            }
            plan.recipes.forEach(target::saveRecipe)
            plan.items.forEach(target::save)
            plan.meals.forEach(target::saveMeal)
            plan.history.forEach(target::recordOutcome)
            target.linkEdits(plan.recipes.map { it.id } + plan.items.map { it.id } +
                plan.meals.map { it.id } + plan.history.map { it.id })
            plan.receipts.forEach { execSQL("INSERT INTO household_imports VALUES (?)", arrayOf(it)) }
        }
    }
}
