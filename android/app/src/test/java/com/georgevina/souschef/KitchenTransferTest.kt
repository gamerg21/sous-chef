package com.georgevina.souschef

import android.app.Application
import java.io.IOException
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KitchenTransferTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val rules by lazy { Placement(app.assets) }
    private val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
    private val day = LocalDate.parse("2030-11-12")
    private val localRecipe = Recipe(title = "My soup", notes = "Extra basil", favorited = true,
        ingredients = listOf(Ingredient("Onion", 2.0)), steps = listOf(RecipeStep("Simmer")))
    private val rows = mutableMapOf<String, CloudRecord>()
    private var interrupt = false
    private var writes = 0
    private val server = object : CloudGateway {
        override val key = this@KitchenTransferTest.key
        override fun snapshot() = rows.toMap()
        override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
            writes++
            for (op in operations) {
                assertEquals(rows[op.record.id]?.tag, op.record.tag)
                if (op.kind == "delete") rows.remove(op.record.id)
                else rows[op.record.id] = op.record.copy(tag = newId())
            }
            if (interrupt) throw IOException("Lost reply")
            return snapshot()
        }
    }

    private fun kitchens(block: (KitchenStore, KitchenStore, KitchenTransfer) -> Unit) {
        KitchenStore(app).use { local ->
            KitchenStore(app, key).use { member ->
                block(local, member, KitchenTransfer(local, member, rules))
            }
        }
    }

    @Test fun collisionsKeepBothRecipesAndLinksSurviveLostReceiptAndDeletion() {
        val theirs = localRecipe.copy(title = "Household stew")
        rows[theirs.id] = CloudRecords.recipe(theirs).copy(tag = "first")
        val meal = PlannedMeal(localRecipe.id, day, servings = 3, note = "Family")
        val item = Food(id = "legacy", name = "Basil", quantity = "0.300".toBigDecimal(),
            unit = "kg", foodFactsJSON = """{"unknown":42}""", barcode = "0099", note = "Use first")
        val grocery = Food(name = "Onion", shopping = true, recipeId = localRecipe.id)
        val outcome = PantryOutcome("Chives", false, day, null)
        kitchens { local, member, transfer ->
            CloudSync(member, rules).sync(server)
            local.saveRecipe(localRecipe)
            local.saveMeal(meal)
            local.save(item)
            local.save(grocery)
            local.recordOutcome(outcome)
            local.enqueueRecipe("https://example.org/private")
            val review = transfer.review()
            assertEquals(5, review.total)
            assertEquals(1, member.recipes().size)
            assertEquals(0, CloudSync(member, rules).pending())
            transfer.confirm(review)
            assertNull(member.nextImport())
            assertNotNull(local.nextImport())
        }
        kitchens { _, member, transfer ->
            val sync = CloudSync(member, rules)
            assertEquals(5, sync.pending())
            assertEquals("UNSENT_CHANGES", assertThrows(CloudFailure::class.java) { transfer.review() }.code)
            val copy = member.recipes().single { it.title == localRecipe.title }
            assertNotEquals(theirs.id, copy.id)
            assertEquals(localRecipe.copy(id = copy.id), copy)
            assertEquals(theirs, member.recipes().single { it.id == theirs.id })
            assertEquals(copy.id, member.meals().single().recipeId)
            assertEquals(copy.id, member.items().single { it.shopping }.recipeId)
            val stock = member.items().single { !it.shopping }
            assertEquals(item.copy(id = stock.id), stock)
            assertEquals(outcome.copy(id = member.outcomes().single().id), member.outcomes().single())
            interrupt = true
            assertThrows(IOException::class.java) { sync.sync(server) }
            assertTrue(sync.awaitingReceipt())
        }
        kitchens { local, member, transfer ->
            val sync = CloudSync(member, rules)
            interrupt = false
            assertEquals(0, sync.sync(server))
            assertEquals(1, writes)
            assertEquals(0, transfer.review().total)
            val stock = member.items().single { !it.shopping }
            rows.remove(stock.id)
            sync.sync(server)
            local.save(item.copy(name = "Edited basil"))
            assertEquals(0, transfer.review().total)
            assertEquals(5, transfer.review().skipped)
            assertEquals(listOf(grocery.name), member.items().map { it.name })
            assertEquals(listOf(localRecipe), local.recipes())
            assertEquals(listOf(meal), local.meals())
        }
    }

    @Test fun matchingGroceriesKeepIdentityMaxAmountAndExistingNoteWithoutEditingOtherDuplicates() {
        val first = Food(name = "Tea", shopping = true, note = "Mint", createdAt = 1)
        val other = first.copy(id = newId(), name = "Beans")
        for (line in listOf(first, other, other.copy(id = newId())))
            rows[line.id] = CloudRecords.food(line).copy(tag = newId())
        kitchens { local, member, transfer ->
            val sync = CloudSync(member, rules)
            sync.sync(server)
            local.save(Food(name = "TEA", quantity = 3.toBigDecimal(), shopping = true, note = "Black"))
            local.save(Food(name = "Tea", shopping = true, checked = true))
            local.save(Food(name = "Tea", shopping = true, unit = "box"))
            val review = transfer.review()
            assertEquals(1, review.combined)
            transfer.confirm(review)
            assertEquals(3, sync.sync(server))
            assertEquals(5, rows.size)
            assertEquals(2, member.items().count { it.name == "Beans" })
            val keep = member.items().single { it.id == first.id }
            assertEquals("Mint", keep.note)
            assertEquals(3, keep.quantity.toInt())
            assertEquals(1, member.items().count { it.checked })
            assertEquals(0, transfer.review().total)
        }
    }

    @Test fun rejectsWrongDestinationCloudSourceAndStaleReview() {
        kitchens { local, member, transfer ->
            local.saveRecipe(localRecipe)
            val review = transfer.review()
            KitchenStore(app, key.copy(owner = newId())).use { different ->
                assertThrows(IllegalArgumentException::class.java) { KitchenTransfer(member, different, rules) }
                val second = KitchenTransfer(local, different, rules)
                assertThrows(CloudFailure::class.java) { second.confirm(review) }
                assertNotEquals(review.recipes.single().id, second.review().recipes.single().id)
                assertTrue(different.recipes().isEmpty())
            }
            KitchenStore(app, key.copy(owner = key.account, shared = false)).use { owner ->
                val toOwner = KitchenTransfer(local, owner, rules)
                assertThrows(CloudFailure::class.java) { toOwner.confirm(review) }
                assertNotEquals(review.recipes.single().id, toOwner.review().recipes.single().id)
                assertTrue(owner.recipes().isEmpty())
                assertThrows(IllegalArgumentException::class.java) { KitchenTransfer(member, owner, rules) }
            }
            local.saveRecipe(localRecipe.copy(notes = "Changed"))
            assertEquals("REVIEW_CHANGED", assertThrows(CloudFailure::class.java) { transfer.confirm(review) }.code)
            assertTrue(member.recipes().isEmpty())
            assertEquals(0, writes)
        }
    }

    @Test fun failedAttachmentAndLateSqlErrorRollBackEveryRowAndReceipt() {
        kitchens { local, member, transfer ->
            val digest = local.photos.stage(byteArrayOf(1, 2, 3))
            local.saveRecipe(localRecipe.copy(photo = digest))
            val original = transfer.review()
            local.writableDatabase.execSQL("UPDATE photos SET image=x'ff'")
            assertEquals("PHOTO_MISMATCH", assertThrows(CloudFailure::class.java) { transfer.confirm(original) }.code)
            assertNull(member.photos.read(digest))
            local.saveRecipe(localRecipe)
            local.save(Food(name = "Bread"))
            member.writableDatabase.execSQL("""CREATE TRIGGER reject_receipt BEFORE INSERT ON household_imports
                BEGIN SELECT RAISE(ABORT, 'test receipt failure'); END""")
            val valid = transfer.review()
            assertThrows(android.database.SQLException::class.java) { transfer.confirm(valid) }
            assertTrue(member.items().isEmpty())
            assertTrue(member.recipes().isEmpty())
            assertEquals(valid, transfer.review())
        }
    }

    @Test fun photoBudgetCountsDistinctAttachmentsAndStopsBeforeTheBridgeLimit() {
        kitchens { local, _, transfer ->
            val images = (0..14).map { index ->
                local.photos.stage(ByteArray(PhotoCodec.MAX_BYTES).also { it[0] = index.toByte() })
            }
            images.forEachIndexed { i, digest ->
                local.saveRecipe(Recipe(title = "Photo $i", createdAt = 100L - i, photo = digest))
            }
            local.saveRecipe(Recipe(title = "Repeated", createdAt = 101, photo = images.first()))
            val review = transfer.review()
            assertEquals(14, review.photos.size)
            assertEquals(15, review.total)
            assertEquals(1, review.remaining)
        }
    }

    private fun savedOwner(block: (KitchenStore) -> Unit): OfflineKitchen {
        val owner = key.personalKey()
        KitchenStore(app, owner).use { db ->
            block(db)
            db.save(Food(name = TEST_MARKER))
        }
        return KitchenSelection(app).retain(owner)
    }

    @Test fun ownerRestoreKeepsCurrentEditsAndLinkedRecipeSpellingWithoutReplayingAnUncertainWrite() {
        val recipe = localRecipe.copy(id = "AF45A984-B952-4E04-B7ED-B0D424BDF328")
        val edited = recipe.copy(notes = "Newer iCloud note", id = recipe.id.lowercase())
        val grocery = Food(name = "Basil", shopping = true, recipeId = recipe.id)
        val fruit = Food(name = "Plums", quantity = 9.toBigDecimal())
        val updated = fruit.copy(quantity = 2.toBigDecimal(), note = "Save two")
        val meal = PlannedMeal(recipe.id, day, servings = 4)
        val past = PantryOutcome("Milk", true, day, null)
        val saved = savedOwner {
            it.saveRecipe(recipe)
            it.save(grocery)
            it.save(fruit)
            it.saveMeal(meal)
            it.recordOutcome(past)
        }
        val next = key.personalKey().copy(revision = 1)
        val api = object : CloudGateway by server { override val key = next }
        for (entry in listOf(CloudRecords.recipe(edited), CloudRecords.food(updated)))
            rows[entry.id] = entry.copy(tag = newId())
        KitchenStore(app, saved).use { archived ->
            KitchenStore(app, next).use { fresh ->
                val sync = CloudSync(fresh, rules)
                sync.sync(api)
                val restore = KitchenTransfer(archived, fresh, rules)
                val review = restore.review()
                assertEquals(saved, review.offline)
                assertEquals(3, review.total)
                assertEquals(2, review.skipped)
                assertEquals(0, review.unlinked)
                assertEquals(edited.id, review.meals.single().recipeId)
                assertEquals(edited.id, review.items.single().recipeId)
                assertEquals(grocery.id, review.items.single().id)
                assertEquals(meal.id, review.meals.single().id)
                assertEquals(past.id, review.history.single().id)
                assertEquals(0, sync.pending())
                restore.confirm(review)
                assertEquals(0, writes)
                assertEquals(3, sync.pending())
                assertEquals(edited.notes, fresh.recipes().single().notes)
                assertEquals(updated, fresh.items().single { !it.shopping })
                interrupt = true
                assertThrows(IOException::class.java) { sync.sync(api) }
                assertTrue(sync.awaitingReceipt())
                assertEquals("UNSENT_CHANGES", assertThrows(CloudFailure::class.java) { restore.review() }.code)
            }
            interrupt = false
            KitchenStore(app, next).use { fresh ->
                val sync = CloudSync(fresh, rules)
                assertEquals(0, sync.sync(api))
                assertEquals(1, writes)
                assertEquals(5, rows.size)
                assertFalse(sync.awaitingReceipt())
                val restore = KitchenTransfer(archived, fresh, rules)
                assertEquals(0, restore.review().total)
                rows.remove(meal.id)
                sync.sync(api)
                assertTrue(fresh.meals().isEmpty())
                assertEquals(0, restore.review().total)
                assertEquals(meal, archived.meals().single())
                assertEquals(fruit, archived.items().single { it.id == fruit.id })
                assertEquals(recipe.notes, archived.recipes().single().notes)
            }
        }
    }

    @Test fun offlineRestoreRequiresRetainedMatchingOwnerAndUnchangedReview() {
        val saved = savedOwner { it.saveRecipe(localRecipe) }
        val owner = key.personalKey()
        val next = owner.copy(revision = 1)
        val foreign = newId()
        val others = listOf(owner, key, next.copy(account = foreign, owner = foreign),
            next.copy(zone = "Kitchen", environment = "production"), next.copy(zone = "Kitchen"))
        KitchenStore(app, saved).use { archived ->
            for (destination in others) {
                assertFalse(saved.belongsTo(destination))
                KitchenStore(app, destination).use { target ->
                    assertThrows(IllegalArgumentException::class.java) { KitchenTransfer(archived, target, rules) }
                }
            }
            KitchenStore(app, next).use { fresh ->
                val wrong = saved.copy(savedAt = saved.savedAt + 1)
                KitchenStore(app, wrong).use { invalid ->
                    assertThrows(IllegalArgumentException::class.java) { KitchenTransfer(invalid, fresh, rules) }
                }
                val transfer = KitchenTransfer(archived, fresh, rules)
                val review = transfer.review()
                assertEquals(localRecipe.id, review.recipes.single().id)
                archived.saveRecipe(localRecipe.copy(notes = "Changed after review"))
                assertEquals("REVIEW_CHANGED", assertThrows(CloudFailure::class.java) { transfer.confirm(review) }.code)
                assertTrue(fresh.recipes().isEmpty())
                val collision = Food(id = localRecipe.id, name = "Wrong type")
                val api = object : CloudGateway by server { override val key = next }
                rows[collision.id] = CloudRecords.food(collision).copy(tag = newId())
                CloudSync(fresh, rules).sync(api)
                assertEquals("RECORD_TYPE_CHANGED", assertThrows(CloudFailure::class.java) { transfer.review() }.code)
                assertEquals(collision, fresh.items().single())
                assertEquals(0, writes)
            }
        }
    }

    @Test fun restoredImportsAndRepeatedLocalImportsShareIDsAcrossOwnerRevisionsAndBatches() {
        KitchenStore(app).use { original ->
            original.saveRecipe(localRecipe)
            val saved = savedOwner { old ->
                val copy = KitchenTransfer(original, old, rules)
                copy.confirm(copy.review())
                val recipe = old.recipes().single()
                repeat(189) { old.save(Food(name = "Ingredient $it", shopping = true, recipeId = recipe.id)) }
            }
            val next = key.personalKey().copy(revision = 1)
            val api = object : CloudGateway by server { override val key = next }
            KitchenStore(app, saved).use { archived ->
                val sourceRecipe = archived.recipes().single()
                KitchenStore(app, next).use { fresh ->
                    val restore = KitchenTransfer(archived, fresh, rules)
                    val first = restore.review()
                    assertEquals(180, first.total)
                    assertEquals(10, first.remaining)
                    assertEquals(sourceRecipe.id, first.recipes.single().id)
                    restore.confirm(first)
                    assertEquals(180, CloudSync(fresh, rules).sync(api))
                }
                KitchenStore(app, next).use { fresh ->
                    val restore = KitchenTransfer(archived, fresh, rules)
                    val second = restore.review()
                    assertEquals(10, second.total)
                    assertEquals(0, second.remaining)
                    restore.confirm(second)
                    assertEquals(10, CloudSync(fresh, rules).sync(api))
                    assertEquals(setOf(sourceRecipe.id), fresh.items().map { it.recipeId }.toSet())
                    assertEquals(190, rows.size)
                    assertEquals(0, restore.review().total)
                    assertEquals(0, KitchenTransfer(original, fresh, rules).review().total)
                }
            }
        }
    }

    @Test fun largeKitchenCopiesInBoundedBatchesAndRetainsRecipeLinks() {
        kitchens { local, member, transfer ->
            local.saveRecipe(localRecipe)
            repeat(222) { local.save(Food(name = "Milk $it", shopping = true, recipeId = localRecipe.id)) }
            val first = transfer.review()
            assertEquals(180, first.total)
            assertEquals(43, first.remaining)
            transfer.confirm(first)
            assertEquals(180, CloudSync(member, rules).sync(server))
        }
        kitchens { _, member, transfer ->
            val second = transfer.review()
            assertEquals(43, second.total)
            assertEquals(0, second.remaining)
            transfer.confirm(second)
            assertEquals(43, CloudSync(member, rules).sync(server))
            assertEquals(223, rows.size)
            assertEquals(setOf(member.recipes().single().id), member.items().map { it.recipeId }.toSet())
            assertEquals(0, transfer.review().total)
        }
    }

    @Test fun populatedVersionTenUpgradeRetainsPendingChangesAndJournal() {
        val food = Food(name = "Pending")
        KitchenStore(app, key).use { member ->
            member.save(food)
            interrupt = true
            assertThrows(IOException::class.java) { CloudSync(member, rules).sync(server) }
            member.writableDatabase.execSQL("DROP TABLE household_imports")
            member.writableDatabase.version = 10
        }
        kitchens { _, member, transfer ->
            assertEquals(16, member.readableDatabase.version)
            assertEquals(listOf(food), member.items())
            val sync = CloudSync(member, rules)
            assertTrue(sync.awaitingReceipt())
            assertEquals(1, sync.pending())
            sync.sync(server)
            assertEquals(1, writes)
            assertEquals(0, transfer.review().total)
        }
    }
    private fun privateApi(
        source: HouseholdKey = key.personalKey(),
        snapshot: () -> List<CloudRecord>,
    ) = object : CloudGateway {
        override val key = source
        override fun snapshot() = snapshot().associate { it.id to it.copy(tag = "private") }
        override fun commit(operations: List<CloudOperation>) = error("Private write")
    }

    @Test fun previewPinsOnlySyncedPersonalRowsAndKeepsLocalReceiptsSeparate() {
        val cloud = localRecipe.copy(title = "My personal soup")
        val meal = PlannedMeal(cloud.id, day)
        val grocery = Food(name = "Chives", shopping = true, recipeId = cloud.id)
        val stock = Food(name = "Broth", unit = "L", foodFactsJSON = """{"label":"private"}""")
        val history = PantryOutcome("Oats", false, day, null)
        val original = mutableListOf(CloudRecords.recipe(cloud), CloudRecords.meal(meal), CloudRecords.food(grocery),
            CloudRecords.food(stock), CloudRecords.outcome(history), CloudRecords.food(Food(name = TEST_MARKER)))
        val api = privateApi { original }
        kitchens { local, member, transfer ->
            local.saveRecipe(localRecipe)
            val localReview = transfer.review()
            transfer.confirm(localReview)
            val sync = CloudSync(member, rules)
            assertEquals(1, sync.sync(server))
            val preview = KitchenTransfer.previewPersonal(api, member, rules)
            assertEquals(5, preview.total)
            assertEquals(1, member.recipes().size)
            assertEquals(0, sync.pending())
            assertFalse(app.getDatabasePath(api.key.database).exists())
            assertNotEquals(localReview.recipes.single().id, preview.recipes.single().id)
            assertThrows(CloudFailure::class.java) { transfer.confirm(preview) }
            original[0] = CloudRecords.recipe(cloud.copy(title = "Later edit"))
            KitchenTransfer.confirmPersonal(preview, member, rules)
            assertEquals(listOf(localRecipe), local.recipes())
            val copy = member.recipes().single { it.title == cloud.title }
            assertEquals(copy.id, member.meals().single().recipeId)
            assertEquals(copy.id, member.items().single { it.shopping }.recipeId)
            assertEquals(stock.foodFactsJSON, member.items().single { !it.shopping }.foodFactsJSON)
            assertEquals(history.name, member.outcomes().single().name)
            assertEquals(5, sync.pending())
            interrupt = true
            assertThrows(IOException::class.java) { sync.sync(server) }
        }
        kitchens { _, member, transfer ->
            interrupt = false
            val sync = CloudSync(member, rules)
            assertEquals(0, sync.sync(server))
            assertEquals(2, writes)
            rows.remove(member.recipes().first { it.title == cloud.title }.id)
            sync.sync(server)
            val next = KitchenTransfer.previewPersonal(api, member, rules)
            assertEquals(0, next.total)
            assertEquals(5, next.skipped)
            assertEquals(1, transfer.review().skipped)
            assertEquals(1, member.recipes().size)
        }
    }

    @Test fun personalPreviewRejectsWrongSourceDestinationAndUnsentOrStaleChanges() {
        kitchens { _, member, _ ->
            val own = key.personalKey()
            for (wrong in listOf(key, own.copy(account = "other", owner = "other"), own.copy(zone = "Kitchen"),
                    HouseholdKey(own.account, own.account, "Kitchen", false, "production"))) {
                assertThrows(CloudFailure::class.java) {
                    KitchenTransfer.previewPersonal(privateApi(wrong) { error("Unexpected private read") }, member, rules)
                }
            }
            val api = privateApi { listOf(CloudRecords.recipe(localRecipe)) }
            val preview = KitchenTransfer.previewPersonal(api, member, rules)
            KitchenStore(app, key.copy(owner = newId())).use { other ->
                assertThrows(CloudFailure::class.java) { KitchenTransfer.confirmPersonal(preview, other, rules) }
                assertTrue(other.recipes().isEmpty())
            }
            val added = Food(name = "Household beans")
            member.save(added)
            assertEquals("UNSENT_CHANGES", assertThrows(CloudFailure::class.java) {
                KitchenTransfer.previewPersonal(privateApi { error("Unexpected private read") }, member, rules)
            }.code)
            assertThrows(CloudFailure::class.java) { KitchenTransfer.confirmPersonal(preview, member, rules) }
            CloudSync(member, rules).sync(server)
            assertEquals("REVIEW_CHANGED", assertThrows(CloudFailure::class.java) {
                KitchenTransfer.confirmPersonal(preview, member, rules)
            }.code)
            assertTrue(member.recipes().isEmpty())
            assertEquals(1, KitchenTransfer.previewPersonal(api, member, rules).total)
        }
    }

    @Test fun personalBatchPreservesLinksAcrossFreshSnapshotsInDifferentOrders() {
        val recipes = List(181) { localRecipe.copy(id = newId(), title = "Soup $it") }
        val meal = PlannedMeal(recipes.first().id, day)
        val records = recipes.map { CloudRecords.recipe(it) } + CloudRecords.meal(meal)
        kitchens { _, member, _ ->
            val preview = KitchenTransfer.previewPersonal(privateApi { records }, member, rules)
            assertEquals(180, preview.total)
            assertEquals(2, preview.remaining)
            KitchenTransfer.confirmPersonal(preview, member, rules)
            assertEquals(180, CloudSync(member, rules).sync(server))
        }
        kitchens { _, member, _ ->
            val preview = KitchenTransfer.previewPersonal(privateApi { records.reversed() }, member, rules)
            assertEquals(2, preview.total)
            assertEquals(0, preview.unlinked)
            KitchenTransfer.confirmPersonal(preview, member, rules)
            assertEquals(2, CloudSync(member, rules).sync(server))
            assertEquals(181, member.recipes().size)
            assertEquals(member.recipes().first { it.title == "Soup 0" }.id, member.meals().single().recipeId)
        }
    }
}
