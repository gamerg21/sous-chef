package com.georgevina.souschef

import android.app.Application
import androidx.core.database.sqlite.transaction
import java.io.IOException
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CloudSyncTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val placement by lazy { Placement(app.assets) }
    private val key = HouseholdKey("guest", "owner", TEST_ZONE, true, "development")
    private val date = LocalDate.parse("2030-01-01")
    private val food = Food(name = "Milk", unit = "L", quantity = 10.toBigDecimal(), expires = date,
        brand = "Farm", category = "Dairy", barcode = "001234", place = Place.Fridge)
    private val recipe = Recipe(title = "Bread", servings = 2, tags = listOf("Baking", "Bread"),
        ingredients = listOf(Ingredient("flour", 1.5, "cups", "sifted", "AP flour"), Ingredient("Salt")),
        steps = listOf(RecipeStep("Mix")), favorited = true, proteinGrams = 3.5)
    private val remote = Server(key)

    private class Server(override val key: HouseholdKey) : CloudGateway {
        val rows = mutableMapOf<String, CloudRecord>()
        var requests = 0
        var interrupted = false
        fun set(row: CloudRecord) { rows[row.id] = row.copy(tag = newId()) }
        override fun snapshot() = rows.toMap()
        override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
            requests++
            for (op in operations) {
                assertEquals(rows[op.record.id]?.tag, op.record.tag)
                if (op.kind == "delete") rows.remove(op.record.id) else set(op.record)
            }
            if (interrupted) throw IOException("Lost acknowledgement")
            return rows.toMap()
        }
    }

    @Test fun interruptedRecipeShowsThreeVersionsAndRechecksTheHousehold() {
        fun rest(minutes: Int) = recipe.copy(steps = listOf(recipe.steps.single().copy(text = "Rest $minutes minutes")),
            updatedAt = recipe.updatedAt + minutes)
        remote.set(CloudRecords.recipe(recipe))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.saveRecipeEdit(recipe, rest(10))
            remote.interrupted = true
            assertThrows(IOException::class.java) { sync.sync(remote) }
            db.saveRecipeEdit(rest(10), rest(12))
        }
        remote.interrupted = false
        remote.set(CloudRecords.recipe(rest(15).copy(notes = "Covered")))
        val review = KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            assertEquals("RECIPE_CONFLICT", assertThrows(CloudFailure::class.java) { sync.sync(remote) }.code)
            assertFalse(sync.awaitingReceipt())
            db.recipeReviews().single()
        }
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            assertEquals(review, db.recipeReviews().single())
            assertEquals(rest(10).steps, review.attempted!!.steps)
            assertEquals(setOf(RecipePart.Steps), review.submitted)
            assertEquals(rest(12).steps, review.mine.steps)
            assertEquals("Covered", review.mine.notes)
            assertEquals(rest(15).steps, review.theirs.steps)
            remote.set(CloudRecords.recipe(rest(16)))
            assertThrows(RecipeConflict::class.java) { sync.sync(remote) }
            assertThrows(StalePlan::class.java) { db.resolveRecipe(review, RecipeChoice.Device) }
            assertEquals(1, remote.requests)
            assertEquals(rest(10).steps, db.recipeReviews().single().attempted!!.steps)
            db.resolveRecipe(db.recipeReviews().single(), RecipeChoice.Device)
            remote.set(CloudRecords.recipe(rest(18)))
            assertThrows(RecipeConflict::class.java) { sync.sync(remote) }
            assertEquals(1, remote.requests)
            assertNull(db.recipeReviews().single().attempted)
            db.resolveRecipe(db.recipeReviews().single(), RecipeChoice.Household)
            assertEquals(0, sync.sync(remote))
            assertEquals(rest(18), db.storedRecipe(recipe.id))
        }
    }

    @Test fun interruptedRecipeBatchKeepsClearedListAndRevertedStepsAfterRestart() {
        val second = recipe.copy(id = newId(), title = "Rolls")
        val cleared = recipe.copy(ingredients = emptyList())
        val stir = second.copy(steps = listOf(RecipeStep("Stir")))
        val owner = recipe.copy(ingredients = listOf(Ingredient("Yeast")))
        val knead = second.copy(steps = listOf(RecipeStep("Knead")))
        remote.set(CloudRecords.recipe(recipe))
        remote.set(CloudRecords.recipe(second))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.saveRecipeEdit(recipe, cleared)
            db.saveRecipeEdit(second, stir)
            remote.interrupted = true
            assertThrows(IOException::class.java) { sync.sync(remote) }
            db.saveRecipeEdit(stir, second)
            remote.set(CloudRecords.recipe(owner))
            remote.set(CloudRecords.recipe(knead))
            assertThrows(RecipeConflict::class.java) { sync.sync(remote) }
        }
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            val reviews = db.recipeReviews().associateBy { it.mine.id }
            assertEquals(2, reviews.size)
            val ingredients = reviews.getValue(recipe.id)
            assertEquals(setOf(RecipePart.Ingredients), ingredients.submitted)
            assertEquals(emptyList<Ingredient>(), ingredients.attempted!!.ingredients)
            db.resolveRecipe(ingredients, RecipeChoice.Household)
            val steps = reviews.getValue(second.id)
            assertEquals(stir.steps, steps.attempted!!.steps)
            assertEquals(second, steps.mine)
            db.resolveRecipe(steps, RecipeChoice.Device)
            remote.interrupted = false
            assertEquals(1, sync.sync(remote))
            assertEquals(owner, db.storedRecipe(recipe.id))
            assertEquals(second, CloudRecords.toRecipe(remote.rows.getValue(second.id)))
            assertEquals(2, remote.requests)
            assertEquals(0, sync.pending())
        }
    }

    @Test fun interruptedRecipeConvergingOfflineNeedsNoWriteOrDecision() {
        remote.set(CloudRecords.recipe(recipe))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            val draft = recipe.copy(steps = emptyList())
            db.saveRecipeEdit(recipe, draft)
            remote.interrupted = true
            assertThrows(IOException::class.java) { sync.sync(remote) }
            db.saveRecipeEdit(draft, recipe)
            remote.set(CloudRecords.recipe(recipe.copy(notes = "Family recipe")))
            assertEquals(0, sync.sync(remote))
            assertEquals("Family recipe", db.storedRecipe(recipe.id)!!.notes)
            assertEquals(1, remote.requests)
            assertFalse(sync.awaitingReceipt())
            assertTrue(db.recipeReviews().isEmpty())
        }
    }

    @Test fun interruptedRecipeBatchWithUnsupportedEditOrReplacementKeepsEntireJournal() {
        val second = recipe.copy(id = newId(), title = "Rolls")
        val cleared = recipe.copy(ingredients = emptyList())
        val changed = second.copy(steps = emptyList(), notes = "New notes")
        remote.set(CloudRecords.recipe(recipe))
        remote.set(CloudRecords.recipe(second))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.saveRecipeEdit(recipe, cleared)
            db.saveRecipeEdit(second, changed)
            remote.interrupted = true
            assertThrows(IOException::class.java) { sync.sync(remote) }
            remote.set(CloudRecords.recipe(recipe.copy(notes = "From owner")))
            remote.set(CloudRecords.recipe(second))
            for (other in listOf(recipe, recipe.copy(createdAt = recipe.createdAt + 1), null)) {
                if (other == null) remote.rows.remove(recipe.id)
                else remote.set(CloudRecords.recipe(other.copy(notes = "From owner")))
                assertEquals("UNCONFIRMED_WRITE", assertThrows(CloudFailure::class.java) { sync.sync(remote) }.code)
                assertTrue(sync.awaitingReceipt())
                assertEquals(cleared, db.storedRecipe(recipe.id))
                assertEquals(changed, db.storedRecipe(second.id))
                assertTrue(db.recipeReviews().isEmpty())
                assertEquals(1, remote.requests)
                assertEquals(2, db.readableDatabase.rawQuery("SELECT id FROM cloud_attempt", null).use { it.count })
            }
        }
    }

    @Test fun interruptedRecipeClearsLastUploadIfLaterEditsMatchTheHousehold() {
        val cleared = recipe.copy(steps = emptyList(), ingredients = emptyList())
        val owner = recipe.copy(ingredients = listOf(Ingredient("Wheat")), steps = listOf(RecipeStep("Knead")))
        remote.set(CloudRecords.recipe(recipe))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.saveRecipeEdit(recipe, cleared)
            remote.interrupted = true
            assertThrows(IOException::class.java) { sync.sync(remote) }
            remote.set(CloudRecords.recipe(owner))
            assertThrows(RecipeConflict::class.java) { sync.sync(remote) }
            val partial = cleared.copy(steps = owner.steps)
            db.saveRecipeEdit(cleared, partial)
            assertThrows(RecipeConflict::class.java) { sync.sync(remote) }
            assertEquals(setOf(RecipePart.Ingredients), db.recipeReviews().single().submitted)
            db.saveRecipeEdit(partial, owner)
            assertEquals(0, sync.sync(remote))
            assertTrue(db.recipeReviews().isEmpty())
            db.readableDatabase.rawQuery("SELECT fields FROM cloud_base", null).use {
                assertTrue(it.moveToFirst())
                assertFalse(JSONObject(it.getString(0)).has("attemptedRecipe"))
            }
            assertEquals(1, remote.requests)
        }
    }

    @Test fun version16PreservesAnUnconfirmedUploadAndDoesNotInventASyncTime() {
        KitchenStore(app, key).use { db ->
            db.save(food)
            remote.interrupted = true
            assertThrows(IOException::class.java) { CloudSync(db, placement).sync(remote) }
            db.writableDatabase.execSQL("DROP TABLE cloud_status")
            db.writableDatabase.version = 16
        }
        val confirmed = KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            assertEquals(17, db.readableDatabase.version)
            assertNull(sync.lastConfirmed())
            assertTrue(sync.awaitingReceipt())
            assertEquals(food, db.items().single())
            remote.interrupted = false
            assertEquals(0, sync.sync(remote))
            assertEquals(1, remote.requests)
            assertFalse(sync.awaitingReceipt())
            requireNotNull(sync.lastConfirmed())
        }
        KitchenStore(app, key).use { db ->
            assertEquals(confirmed, CloudSync(db, placement).lastConfirmed())
        }
        KitchenStore(app, key.copy(owner = "other")).use { db ->
            assertNull(CloudSync(db, placement).lastConfirmed())
        }
    }

    @Test fun failedOrWrongHouseholdExchangeKeepsLastSuccessfulRead() {
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            assertNull(sync.lastConfirmed())
            assertEquals(0, sync.sync(remote))
            assertNotNull(sync.lastConfirmed())
            db.writableDatabase.execSQL("UPDATE cloud_status SET confirmed=42")
            db.save(food)
            remote.interrupted = true
            assertThrows(IOException::class.java) { sync.sync(remote) }
            assertEquals(42L, sync.lastConfirmed())
            assertThrows(CloudFailure::class.java) { sync.sync(Server(key.copy(owner = "other"))) }
            assertEquals(42L, sync.lastConfirmed())
        }
    }

    @Test fun differentRecipeLinesSurviveReorderRejectedWriteAndLostReply() {
        val mix = recipe.steps.single()
        val bake = RecipeStep("Bake")
        val old = recipe.copy(steps = listOf(mix, bake))
        val local = old.copy(steps = listOf(mix.copy(text = "Mix gently"), bake),
            ingredients = listOf(old.ingredients.first().copy(quantity = 2.0), old.ingredients.last()))
        val other = old.copy(steps = listOf(bake.copy(text = "Bake 15 minutes"), mix),
            ingredients = listOf(old.ingredients.last().copy(note = "flaky"), old.ingredients.first()))
        val rest = RecipeStep("Rest")
        val expected = other.copy(steps = listOf(other.steps.first(), local.steps.first(), rest),
            ingredients = listOf(other.ingredients.first(), local.ingredients.first()))
        remote.set(CloudRecords.recipe(old))
        var first = true
        val racing = object : CloudGateway by remote {
            override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
                if (first) {
                    first = false
                    remote.set(CloudRecords.recipe(other.copy(steps = other.steps + rest)))
                    throw CloudWriteConflict()
                }
                return remote.commit(operations)
            }
        }
        val timer = CookTimer("Step 1", 120)
        val pause = CookSession(old.id, 1.0, page = 1, showing = false,
            gathered = setOf(old.ingredients.first().id), timers = listOf(timer))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            assertEquals(0, sync.sync(remote))
            db.updateSession(pause)
            db.saveRecipeEdit(old, local)
            remote.set(CloudRecords.recipe(other))
            remote.interrupted = true
            assertThrows(IOException::class.java) { sync.sync(racing) }
            assertEquals(expected, db.storedRecipe(old.id))
            assertEquals(pause.copy(page = 2, timers = listOf(timer.copy(label = "Step 2"))), db.cookSession())
        }
        KitchenStore(app, key).use { db ->
            remote.interrupted = false
            val sync = CloudSync(db, placement)
            assertEquals(0, sync.sync(remote))
            assertEquals(1, remote.requests)
            assertEquals(expected, CloudRecords.toRecipe(remote.rows.getValue(old.id)))
            assertEquals(0, sync.pending())
        }
    }

    @Test fun disagreeingIngredientMeasurementsAndStepsAreRecheckedBeforeSending() {
        val flour = recipe.ingredients.first()
        val mine = recipe.copy(ingredients = listOf(flour.copy(quantity = 2.0)), steps = emptyList())
        val theirs = recipe.copy(ingredients = listOf(flour.copy(unit = "kg"), recipe.ingredients.last()),
            steps = listOf(recipe.steps.first().copy(text = "Fold gently")), summary = "Family recipe")
        remote.set(CloudRecords.recipe(recipe))
        val first = KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.saveRecipeEdit(recipe, mine)
            remote.set(CloudRecords.recipe(theirs))
            assertThrows(RecipeConflict::class.java) { sync.sync(remote) }
            assertEquals(mine.copy(summary = theirs.summary), db.storedRecipe(recipe.id))
            db.recipeReviews().single()
        }
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            assertEquals(RecipePart.entries.toSet(), first.parts)
            assertEquals(first, db.syncOverview(placement)!!.recipes.single())
            assertThrows(RecipeConflict::class.java) { sync.sync(remote) }
            assertEquals(0, remote.requests)
            assertThrows(StalePlan::class.java) { db.resolveRecipe(first.copy(scope = "local"), RecipeChoice.Both) }
            val revised = first.mine.copy(notes = "Use a large bowl")
            db.saveRecipeEdit(first.mine, revised)
            assertThrows(StalePlan::class.java) { db.resolveRecipe(first, RecipeChoice.Both) }
            assertEquals(1, db.recipes().size)
            db.resolveRecipe(db.recipeReviews().single(), RecipeChoice.Device)
            assertTrue(db.recipeReviews().isEmpty())
            val newer = theirs.copy(ingredients = listOf(flour.copy(quantity = 750.0, unit = "g")))
            remote.set(CloudRecords.recipe(newer))
            assertThrows(RecipeConflict::class.java) { sync.sync(remote) }
            assertEquals(0, remote.requests)
            val second = db.recipeReviews().single()
            assertEquals(setOf(RecipePart.Ingredients), second.parts)
            db.resolveRecipe(second, RecipeChoice.Household)
            assertEquals(revised.copy(ingredients = newer.ingredients), db.storedRecipe(recipe.id))
            assertThrows(StalePlan::class.java) { db.resolveRecipe(second, RecipeChoice.Device) }
            assertEquals(1, sync.sync(remote))
            assertEquals(db.storedRecipe(recipe.id), CloudRecords.toRecipe(remote.rows.getValue(recipe.id)))
            assertEquals(0, sync.pending())
        }
    }

    @Test fun savingBothKeepsTheMealAndPausedTimerWithTheOriginalThroughLostReceipt() {
        val mix = recipe.steps.single()
        val bake = RecipeStep("Bake")
        val old = recipe.copy(steps = listOf(mix, bake), lastCookedAt = 900L)
        val meal = PlannedMeal(old.id, date)
        val mine = old.copy(steps = listOf(mix.copy(text = "Mix slowly"), bake))
        val theirs = old.copy(steps = listOf(bake, mix.copy(text = "Fold gently")))
        remote.set(CloudRecords.recipe(old))
        remote.set(CloudRecords.meal(meal))
        val timer = CookTimer("Step 1", 120)
        val pause = CookSession(old.id, 1.0, page = 1, showing = false, mealId = meal.id, timers = listOf(timer))
        val copy = KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.updateSession(pause)
            db.saveRecipeEdit(old, mine)
            remote.set(CloudRecords.recipe(theirs))
            assertThrows(RecipeConflict::class.java) { sync.sync(remote) }
            assertEquals(pause, db.cookSession())
            db.resolveRecipe(db.recipeReviews().single(), RecipeChoice.Both)
            val copy = db.recipes().single { it.id != old.id }
            assertNull(copy.lastCookedAt)
            assertFalse(copy.favorited)
            assertEquals(mine.steps.map { it.text }, copy.steps.map { it.text })
            assertTrue(copy.steps.none { row -> old.steps.any { row.id == it.id } })
            assertEquals(theirs, db.storedRecipe(old.id))
            assertEquals(pause.copy(page = 2, timers = listOf(timer.copy(label = "Step 2"))), db.cookSession())
            remote.interrupted = true
            assertThrows(IOException::class.java) { sync.sync(remote) }
            copy
        }
        KitchenStore(app, key).use { db ->
            remote.interrupted = false
            assertEquals(0, CloudSync(db, placement).sync(remote))
            assertEquals(1, remote.requests)
            assertEquals(meal, db.meals().single())
            assertEquals(setOf(theirs, copy), db.recipes().toSet())
            assertEquals(setOf(meal.id, copy.id, old.id), remote.rows.keys)
            assertEquals(2, db.cookSession()!!.page)
        }
    }

    @Test fun ambiguousRecipeOrderAndDuplicateIdsNeverGuess() {
        val a = RecipeStep("A")
        val b = RecipeStep("B")
        val c = RecipeStep("C")
        val old = listOf(a, b, c)
        fun merged(left: List<RecipeStep>, right: List<RecipeStep>) = mergeRecipeLines(old, left, right, RecipeStep::id)
        assertNull(merged(listOf(c, a, b), listOf(b, a, c)))
        assertNull(merged(listOf(a, a, b), listOf(b, c)))
        assertNull(merged(listOf(a, b), listOf(a, b, c.copy(text = "Edited"))))
        assertEquals(listOf(b), merged(listOf(a, b), listOf(b, c)))
        assertEquals(emptyList<RecipeStep>(), merged(listOf(a), listOf(b, c)))
        assertEquals(listOf(b, a), merged(listOf(a, b), listOf(b, a, c)))
    }

    @Test fun competingRecipeLinesPauseBeforeUploadingEitherVersion() {
        val old = recipe.steps.single()
        remote.set(CloudRecords.recipe(recipe))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.saveRecipeEdit(recipe, recipe.copy(steps = listOf(old.copy(text = "Knead"))))
            remote.set(CloudRecords.recipe(recipe.copy(steps = listOf(old.copy(text = "Fold")))))
            assertEquals("RECIPE_CONFLICT", assertThrows(CloudFailure::class.java) { sync.sync(remote) }.code)
            assertEquals(0, remote.requests)
        }
    }

    @Test fun pausedCookFollowsTheMergedStepAndMealEvenWhenTheUploadLosesItsReply() {
        val old = recipe.copy(steps = listOf(RecipeStep("Mix"), RecipeStep("Rest"), RecipeStep("Bake")))
        val meal = PlannedMeal(old.id, date, servings = 6)
        val pause = CookSession(old.id, 3.0, page = 2, showing = false, mealId = meal.id)
        // Deliberately send the meal first.
        remote.set(CloudRecords.meal(meal))
        remote.set(CloudRecords.recipe(old))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            assertEquals(0, sync.sync(remote))
            db.updateSession(pause)
            db.saveRecipeEdit(old, old.copy(notes = "Local note"))
            remote.set(CloudRecords.meal(meal.copy(servings = 8)))
            remote.set(CloudRecords.recipe(old.copy(servings = 4, steps = old.steps.relocate(1, 0))))
            remote.interrupted = true
            assertThrows(IOException::class.java) { sync.sync(remote) }
            assertTrue(sync.awaitingReceipt())
        }
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            remote.interrupted = false
            assertEquals(0, sync.sync(remote))
            assertEquals(1, remote.requests)
            val resumed = requireNotNull(db.cookSession())
            assertEquals(pause.copy(page = 1, scale = 2.0), resumed)
            assertTrue(resumed.keep)
            assertEquals("Local note", db.recipes().single().notes)
            assertEquals("Rest", db.recipes().single().steps[resumed.page - 1].text)
            assertEquals(0, sync.pending())
            remote.rows.remove(old.id)
            remote.rows.remove(meal.id)
            sync.sync(remote)
            assertNull(db.cookSession())
        }
    }

    @Test fun removedMealCannotBecomeASecondPantryDeduction() {
        val milk = Ingredient("Milk", 1.0, "L")
        val dish = recipe.copy(ingredients = listOf(milk))
        val meal = PlannedMeal(dish.id, date)
        val pause = CookSession(dish.id, 1.0, 2, setOf(milk.id), showing = false, mealId = meal.id)
        remote.set(CloudRecords.food(food))
        remote.set(CloudRecords.recipe(dish))
        remote.set(CloudRecords.meal(meal))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.updateSession(pause)
            val edited = dish.copy(ingredients = listOf(milk.copy(id = newId())))
            remote.set(CloudRecords.recipe(edited))
            remote.rows.remove(meal.id)
            sync.sync(remote)
            assertEquals(pause.copy(gathered = emptySet()), db.cookSession())
            val preview = db.planner.plan(edited.ingredients, db.items())
            assertEquals(1, preview.deductions.size)
            assertThrows(StalePlan::class.java) { db.applyPlan(edited, 1.0, preview, true, false, placement) }
            assertEquals(10, db.items().single().quantity.toInt())
            assertEquals(0, sync.pending())
        }
    }

    @Test fun deleteAndRestoreRecipeAndMealsAcrossSyncIncludingEditedOwnerCopy() {
        val meal = PlannedMeal(recipe.id, date, servings = 5, note = "Birthday")
        remote.set(CloudRecords.recipe(recipe))
        remote.set(CloudRecords.meal(meal))
        val history = DeletionHistory(key)
        KitchenStore(app, key, history).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.deleteRecipe(db.recipes().single())
            assertEquals(2, sync.pending())
            db.deletions.undo(db, requireNotNull(history.latest))
            assertEquals(0, sync.pending())
            db.deleteRecipe(db.recipes().single())
            sync.sync(remote)
            assertTrue(remote.rows.isEmpty())
        }
        KitchenStore(app, key, history).use { db ->
            val sync = CloudSync(db, placement)
            db.deletions.undo(db, requireNotNull(history.latest))
            assertEquals(2, sync.pending())
            sync.sync(remote)
            assertEquals(setOf(recipe.id, meal.id), remote.rows.keys)
            assertEquals(0, sync.pending())
            db.deleteRecipe(db.recipes().single())
            sync.sync(remote)
            remote.set(CloudRecords.recipe(recipe.copy(title = "Owner edit")))
            sync.sync(remote)
            db.deletions.undo(db, requireNotNull(history.latest))
            assertEquals("Owner edit", db.recipes().single().title)
            assertEquals(listOf(meal), db.meals())
            assertEquals(1, sync.pending())
        }
    }

    @Test fun timeZoneChangeAndReopenDoNotQueueUneditedPantryDates() {
        inZone("America/New_York") {
            KitchenStore(app, key).use { db ->
                db.save(food)
                assertEquals(1, CloudSync(db, placement).sync(remote))
            }
        }
        inZone("America/Los_Angeles") {
            KitchenStore(app, key).use { db ->
                val sync = CloudSync(db, placement)
                assertEquals(0, sync.pending())
                assertEquals(0, sync.sync(remote))
                assertEquals(date, db.items().single().expires)
                db.save(db.items().single().copy(note = "Opened"))
                assertEquals(1, sync.sync(remote))
                assertEquals(2, remote.requests)
            }
        }
    }

    @Test fun legacyMidnightAndCurrentCacheUseSeparateDecodersFromApple() {
        val old = CloudRecords.food(food).copy(tag = "old").wire()
        val midnight = java.time.Instant.parse("2030-01-01T05:00:00Z").toEpochMilli()
        old.getJSONObject("fields").getJSONObject("expiresOn").put("value", midnight)
        inZone("America/Los_Angeles") {
            val base = CloudRecords.fromCache(old)
            assertEquals(date, CloudRecords.toFood(base).expires)
            val server = CloudRecords.fromWire(old)
            assertEquals(date.minusDays(1), CloudRecords.toFood(server).expires)
            assertEquals(date, CloudRecords.toFood(server.keepKnownDay(base)).expires)
            val cached = server.keepKnownDay(base).cached()
            assertEquals(date, CloudRecords.toFood(CloudRecords.fromCache(cached)).expires)
            // Even a response with local-looking keys must use the Apple timestamp.
            assertEquals(server, CloudRecords.fromWire(cached.put("expiryDay", "2001-01-01")))
            assertFalse(server.wire().has("expiryDay"))
            assertFalse(server.wire().has("expiryInstant"))
        }
    }

    @Test fun interruptedDateEditSurvivesTravelAndAcceptsALaterOwnerChange() {
        val original = CloudRecords.food(food)
        val saved = original.wire().put("recordChangeTag", "v1")
        val stamp = saved.getJSONObject("fields").getJSONObject("expiresOn")
        stamp.put("value", java.time.Instant.parse("2030-01-01T05:12:34Z").toEpochMilli())
        inZone("America/New_York") {
            remote.rows[food.id] = CloudRecords.canonical(CloudRecords.fromWire(saved))
            KitchenStore(app, key).use { db ->
                val sync = CloudSync(db, placement)
                sync.sync(remote)
                db.save(db.items().single().copy(expires = date.plusDays(1)))
                remote.interrupted = true
                assertThrows(IOException::class.java) { sync.sync(remote) }
                db.save(db.items().single().copy(note = "After interruption"))
            }
        }
        inZone("Pacific/Kiritimati") {
            val received = remote.rows.getValue(food.id).wire()
            val expiry = received.getJSONObject("fields").getJSONObject("expiresOn")
            assertEquals("TIMESTAMP", expiry.getString("type"))
            assertEquals(java.time.Instant.parse("2030-01-02T17:00:00Z").toEpochMilli(), expiry.getLong("value"))
            remote.rows[food.id] = CloudRecords.canonical(CloudRecords.fromWire(received))
            remote.interrupted = false
            KitchenStore(app, key).use { db ->
                val sync = CloudSync(db, placement)
                assertEquals(1, sync.sync(remote))
                assertEquals(date.plusDays(1), db.items().single().expires)
                assertEquals("After interruption", remote.rows.getValue(food.id).string("notes"))
                assertEquals(expiry.getLong("value"), remote.rows.getValue(food.id).expiryMillis)
                assertFalse(sync.awaitingReceipt())
                expiry.put("value", java.time.Instant.parse("2030-01-07T02:00:00Z").toEpochMilli())
                remote.set(CloudRecords.fromWire(received))
                assertEquals(0, sync.sync(remote))
                assertEquals(date.plusDays(6), db.items().single().expires)
                assertEquals(0, sync.pending())
                assertEquals(2, remote.requests)
            }
        }
    }

    @Test fun aReplacementAndItsLabelStayTogetherEvenWhenTheOtherCookUpdatesTheOldLabel() {
        val before = food.copy(barcode = "049000028911")
        val oldLabel = """{"brand":"Previous"}"""
        val newer = before.copy(barcode = "96385074", note = "New package")
        val relabeled = before.copy(barcode = "0049000028911", foodFactsJSON = oldLabel, category = "Other")
        fun merge(mine: Food, theirs: Food) = CloudRecords.toFood(requireNotNull(CloudMerge.reconcile(
            CloudRecords.food(before), CloudRecords.food(mine), CloudRecords.food(theirs))))
        for (pair in listOf(newer to relabeled, relabeled to newer)) {
            val result = merge(pair.first, pair.second)
            assertEquals(newer.barcode, result.barcode)
            assertNull(result.foodFactsJSON)
            assertEquals(newer.note, result.note)
            assertEquals(relabeled.category, result.category)
        }
        assertEquals(oldLabel, merge(before.copy(note = "Keep dry"), relabeled).foodFactsJSON)
        val removed = merge(before.copy(barcode = ""), relabeled)
        assertEquals("", removed.barcode)
        assertNull(removed.foodFactsJSON)
        val replacement = newer.copy(foodFactsJSON = """{"brand":"New"}""")
        assertEquals(replacement.foodFactsJSON, merge(replacement, relabeled).foodFactsJSON)
    }

    @Test fun everyRecordRoundTripsWithoutEchoOrOverwritingUnmodelledFields() {
        val rows = listOf(CloudRecords.food(food), CloudRecords.food(food.asPurchase().copy(unspecified = true)),
            CloudRecords.recipe(recipe), CloudRecords.meal(PlannedMeal(recipe.id, date, MealSlot.Lunch, 3)),
            CloudRecords.outcome(PantryOutcome("Apple", false, date, date)))
        for (row in rows) {
            val wire = row.wire()
            wire.getJSONObject("fields").put("serverID", JSONObject().put("value", "server"))
                .put("nutrition", JSONObject().put("value", "private"))
            val projected = CloudRecords.canonical(CloudRecords.fromWire(wire))
            val instant = (row.fields["expiresOn"] as? LocalDate)?.atTime(12, 0)
                ?.atZone(java.time.ZoneId.systemDefault())?.toInstant()?.toEpochMilli()
            assertEquals(row.copy(expiryMillis = instant), projected)
            remote.set(projected)
        }
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            assertEquals(0, sync.sync(remote))
            assertEquals(0, sync.pending())
            assertEquals(recipe, db.recipes().single())
            assertEquals(food.barcode, db.items().single { !it.shopping }.barcode)
            assertEquals(0, sync.sync(remote))
            assertEquals(0, remote.requests)
            val patch = CloudMerge.changes(remote.rows, remote.rows + (recipe.id to CloudRecords.recipe(recipe.copy(favorited = false))))
                .single().wire(100)
            val changed = patch.getJSONObject("record").getJSONObject("fields")
            assertEquals(setOf("favorited"), changed.keys().asSequence().toSet())
            assertEquals(0, changed.getJSONObject("favorited").getInt("value"))
        }
    }

    @Test fun wrongHouseholdNeverReceivesLocalKitchenOrAnotherAccountsPendingChanges() {
        KitchenStore(app).use { db ->
            db.save(food)
            assertThrows(IllegalArgumentException::class.java) { CloudSync(db, placement) }
        }
        KitchenStore(app, key).use { db ->
            assertTrue(db.items().isEmpty())
            db.save(food.asPurchase())
            val sync = CloudSync(db, placement)
            for (other in listOf(key.copy(account = "guest2"), key.copy(owner = "newOwner"),
                key.copy(zone = "Kitchen"), key.copy(zone = "Kitchen", environment = "production"))) {
                val otherServer = Server(other)
                assertThrows(CloudFailure::class.java) { sync.sync(otherServer) }
                assertEquals(0, otherServer.requests)
                KitchenStore(app, other).use { assertTrue(it.items().isEmpty()) }
            }
            assertEquals(1, sync.pending())
        }
        KitchenStore(app).use { assertEquals(food, it.items().single()) }
    }

    @Test fun offlineQuantityCannotBeRelabeledWithANewHouseholdUnit() {
        remote.set(CloudRecords.food(food))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.save(food.copy(quantity = 9.toBigDecimal()))
            remote.set(CloudRecords.food(food.copy(quantity = 10000.toBigDecimal(), unit = "ml")))
            val problem = assertThrows(CloudFailure::class.java) { sync.sync(remote) }
            assertEquals("AMOUNT_CONFLICT", problem.code)
            assertEquals("9 L", db.items().single().amount)
            assertEquals(0, remote.requests)
        }
    }

    @Test fun householdAmountReviewIsDurableAndChecksBothVersionsAndScope() {
        remote.set(CloudRecords.food(food))
        val mine = food.copy(quantity = 9.toBigDecimal(), note = "Opened")
        val theirs = food.copy(quantity = 10000.toBigDecimal(), unit = "ml", place = Place.Freezer)
        val first = KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.writableDatabase.execSQL("UPDATE cloud_status SET confirmed=47")
            db.save(mine)
            remote.set(CloudRecords.food(theirs))
            repeat(2) { assertThrows(AmountConflict::class.java) { sync.sync(remote) } }
            assertEquals(47L, sync.lastConfirmed())
            assertEquals(0, remote.requests)
            assertFalse(sync.awaitingReceipt())
            db.syncOverview(placement)!!.amounts.single()
        }
        assertEquals(mine.copy(place = Place.Freezer), first.mine)
        assertEquals("10000 ml", first.theirs.amount)
        KitchenStore(app, key.copy(owner = "neighbor")).use { other ->
            assertTrue(other.amountReviews().isEmpty())
            assertThrows(android.database.SQLException::class.java) { other.resolveAmount(first, true) }
        }
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            assertEquals(first, db.amountReviews().single())
            db.save(first.mine.copy(note = "Opened today"))
            assertThrows(android.database.SQLException::class.java) { db.resolveAmount(first, true) }
            val edited = db.amountReviews().single()
            val latest = theirs.copy(quantity = 8000.toBigDecimal(), brand = "Organic")
            remote.set(CloudRecords.food(latest))
            assertThrows(AmountConflict::class.java) { sync.sync(remote) }
            assertThrows(android.database.SQLException::class.java) { db.resolveAmount(edited, false) }
            assertEquals(0, remote.requests)
            val review = db.amountReviews().single()
            assertEquals("8000 ml", review.theirs.amount)
            assertEquals("9 L", review.mine.amount)
            db.resolveAmount(review, false)
            assertThrows(android.database.SQLException::class.java) { db.resolveAmount(review, true) }
            assertEquals(latest.copy(note = "Opened today"), db.items().single())
            assertEquals(setOf("notes"), sync.pendingOperations().single().keys)
            assertTrue(db.amountReviews().isEmpty())
            assertEquals(1, sync.sync(remote))
            assertEquals(0, sync.pending())
        }
    }

    @Test fun changingUnitsDuringTaggedRetryStopsAndLostReceiptAfterDecisionDoesNotResend() {
        remote.set(CloudRecords.food(food))
        var attempts = 0
        val racing = object : CloudGateway by remote {
            override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
                assertEquals(1, ++attempts)
                assertEquals(setOf("quantity"), operations.single().keys)
                remote.set(CloudRecords.food(food.copy(unit = "ml", quantity = 9000.toBigDecimal(), brand = "New")))
                throw CloudWriteConflict()
            }
        }
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.save(food.copy(quantity = 8.toBigDecimal()))
            assertThrows(AmountConflict::class.java) { sync.sync(racing) }
            db.resolveAmount(db.amountReviews().single(), true)
            assertTrue(db.amountReviews().isEmpty())
            assertEquals(setOf("unit", "quantity"), sync.pendingOperations().single().keys)
        }
        KitchenStore(app, key).use { db ->
            remote.interrupted = true
            val sync = CloudSync(db, placement)
            assertThrows(IOException::class.java) { sync.sync(remote) }
            assertTrue(sync.awaitingReceipt())
            assertEquals(food.copy(quantity = 8.toBigDecimal(), brand = "New"), db.items().single())
        }
        KitchenStore(app, key).use { db ->
            remote.interrupted = false
            assertEquals(0, CloudSync(db, placement).sync(remote))
            assertEquals(1, remote.requests)
            assertEquals("8 L", CloudRecords.toFood(remote.rows.getValue(food.id)).amount)
            assertTrue(db.amountReviews().isEmpty())
        }
    }

    @Test fun groceryAmountCanBeBlankAndDeferredDuplicatesStillCollapseAfterReview() {
        val grocery = Food(name = "Tea", unit = "box", quantity = 4.toBigDecimal(), shopping = true)
        remote.set(CloudRecords.food(grocery))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.save(grocery.copy(unit = "bag", note = "Green"))
            val older = Food(name = "Rice", unit = "kg", shopping = true, createdAt = 5)
            val newer = older.copy(id = newId(), createdAt = 10)
            remote.set(CloudRecords.food(older))
            remote.set(CloudRecords.food(newer))
            remote.set(CloudRecords.food(grocery.copy(unspecified = true, unit = "", checked = true)))
            assertThrows(AmountConflict::class.java) { sync.sync(remote) }
            assertEquals(3, db.items().size)
            val review = db.amountReviews().single()
            assertEquals("4 bag", review.mine.amount)
            assertTrue(review.mine.checked)
            assertTrue(review.theirs.unspecified)
            db.resolveAmount(review, false)
            assertEquals(0, remote.requests)
            val saved = db.items().single { it.id == grocery.id }
            assertTrue(saved.unspecified && saved.checked)
            assertEquals("", saved.unit)
            assertEquals("Green", saved.note)
            assertEquals(3, sync.sync(remote))
            assertEquals(setOf(older.id, grocery.id), remote.rows.keys)
            assertFalse("quantity" in remote.rows.getValue(grocery.id).fields)
            assertEquals(0, sync.pending())
        }
    }

    @Test fun independentOrIdenticalUnitChangesNeedNoDecisionAndConvergenceClearsAPause() {
        remote.set(CloudRecords.food(food))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            val ml = food.copy(unit = "ml", quantity = 10000.toBigDecimal())
            db.save(food.copy(note = "Fresh"))
            remote.set(CloudRecords.food(ml))
            assertEquals(1, sync.sync(remote))
            assertEquals(ml.copy(note = "Fresh"), db.items().single())
            db.save(food)
            remote.set(CloudRecords.food(food))
            assertEquals(0, sync.sync(remote))
            db.save(ml)
            remote.set(CloudRecords.food(food.copy(quantity = 7.toBigDecimal())))
            assertThrows(AmountConflict::class.java) { sync.sync(remote) }
            val review = db.amountReviews().single()
            assertEquals("10000 ml", review.mine.amount)
            assertEquals("7 L", review.theirs.amount)
            remote.set(CloudRecords.food(ml))
            assertEquals(0, sync.sync(remote))
            assertEquals(ml, db.items().single())
            assertTrue(db.readableDatabase.amountMarkers().isEmpty())
            assertEquals(1, remote.requests)
        }
    }

    @Test fun recoveredGroceryMergeDoesNotRelabelAnOfflineUnitEdit() {
        val older = Food(name = "Tea", shopping = true, unit = "box", createdAt = 20)
        val other = older.copy(id = newId(), quantity = 3.toBigDecimal(), createdAt = 30)
        remote.set(CloudRecords.food(other))
        KitchenStore(app, key).use { db ->
            db.save(older)
            remote.interrupted = true
            assertThrows(IOException::class.java) { CloudSync(db, placement).sync(remote) }
            db.save(older.copy(unit = "bag", note = "Green"))
        }
        KitchenStore(app, key).use { db ->
            remote.interrupted = false
            val sync = CloudSync(db, placement)
            assertThrows(AmountConflict::class.java) { sync.sync(remote) }
            assertFalse(sync.awaitingReceipt())
            val pause = db.amountReviews().single()
            assertEquals("1 bag", pause.mine.amount)
            assertEquals("3 box", pause.theirs.amount)
            db.resolveAmount(pause, false)
            assertEquals(setOf("note"), sync.pendingOperations().single().keys)
            assertEquals(1, sync.sync(remote))
            assertEquals("3 box", db.items().single().amount)
            assertEquals("Green", db.items().single().note)
            assertEquals(setOf(older.id), remote.rows.keys)
        }
    }

    @Test fun invalidHouseholdAmountCannotBecomeAReviewOrAdvanceBaseline() {
        remote.set(CloudRecords.food(food))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            val old = db.readableDatabase.cloudBaseline()
            db.save(food.copy(quantity = 9.toBigDecimal()))
            remote.set(CloudRecords.food(food.copy(quantity = (-10).toBigDecimal(), unit = "ml")))
            val issue = assertThrows(CloudFailure::class.java) { sync.sync(remote) }
            assertEquals("INVALID_RESPONSE", issue.code)
            assertTrue(db.amountReviews().isEmpty())
            assertEquals(old, db.readableDatabase.cloudBaseline())
            assertEquals("9 L", db.items().single().amount)
            assertEquals(0, remote.requests)
        }
    }

    @Test fun unchangedTaggedSiblingProvesAnInterruptedAtomicPageDidNotLand() {
        val grocery = Food(name = "Oats", shopping = true)
        remote.set(CloudRecords.food(food))
        remote.set(CloudRecords.food(grocery))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.save(food.copy(quantity = 8.toBigDecimal()))
            db.save(grocery.copy(checked = true))
            val dropped = object : CloudGateway by remote {
                override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
                    assertEquals(setOf(food.id, grocery.id), operations.map { it.record.id }.toSet())
                    throw IOException("No receipt")
                }
            }
            assertThrows(IOException::class.java) { sync.sync(dropped) }
            assertTrue(sync.awaitingReceipt())
            db.save(grocery.copy(checked = true, note = "Steel cut"))
        }
        remote.set(CloudRecords.food(food.copy(quantity = 7.toBigDecimal(), note = "Open")))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            assertEquals(2, sync.sync(remote))
            assertEquals("5 L", db.items().single { !it.shopping }.amount)
            assertEquals("Open", db.items().single { !it.shopping }.note)
            assertEquals(grocery.copy(checked = true, note = "Steel cut"), db.items().single { it.shopping })
            assertFalse(sync.awaitingReceipt())
            assertEquals(0, sync.sync(remote))
            assertEquals(1, remote.requests)
        }
    }

    @Test fun aMissingCreateOrIdenticalContentUnderANewTagCannotProveRejection() {
        val grocery = Food(name = "Oats", shopping = true)
        val added = Recipe(title = "Porridge")
        remote.set(CloudRecords.food(food))
        remote.set(CloudRecords.food(grocery))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.save(food.copy(quantity = 8.toBigDecimal()))
            db.save(grocery.copy(checked = true))
            db.saveRecipe(added)
            remote.interrupted = true
            assertThrows(IOException::class.java) { sync.sync(remote) }
        }
        // After a successful request another cook can remove the creation,
        // uncheck the grocery and make a second deduction.
        remote.rows.remove(added.id)
        remote.set(CloudRecords.food(grocery))
        remote.set(CloudRecords.food(food.copy(quantity = 7.toBigDecimal())))
        remote.interrupted = false
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            assertEquals("UNCONFIRMED_WRITE", assertThrows(CloudFailure::class.java) { sync.sync(remote) }.code)
            assertTrue(sync.awaitingReceipt())
            assertEquals("8 L", db.items().single { !it.shopping }.amount)
            assertEquals(added, db.recipes().single())
            assertEquals(1, remote.requests)
        }
    }

    @Test fun interruptedAmountsReopenForReviewAndDoNotCombineUncertainDeductions() {
        remote.set(CloudRecords.food(food))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.writableDatabase.execSQL("UPDATE cloud_status SET confirmed=45")
            db.save(food.copy(quantity = 8.toBigDecimal()))
            remote.interrupted = true
            assertThrows(IOException::class.java) { sync.sync(remote) }
            db.save(food.copy(quantity = 6.toBigDecimal(), note = "Opened"))
        }
        remote.interrupted = false
        remote.set(CloudRecords.food(food.copy(quantity = 7.toBigDecimal(), brand = "Farmhouse")))
        val first = KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            assertThrows(AmountConflict::class.java) { sync.sync(remote) }
            assertFalse(sync.awaitingReceipt())
            assertEquals(45L, sync.lastConfirmed())
            assertEquals(1, remote.requests)
            db.amountReviews().single().also {
                assertEquals("6 L", it.mine.amount)
                assertEquals("8 L", it.attempted)
                assertEquals("7 L", it.theirs.amount)
                assertEquals("Opened", it.mine.note)
                assertEquals("Farmhouse", it.mine.brand)
            }
        }
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            assertEquals(first, db.syncOverview(placement)!!.amounts.single())
            db.resolveAmount(first, true)
            remote.set(CloudRecords.food(food.copy(quantity = 5.toBigDecimal(), place = Place.Freezer)))
            assertThrows(AmountConflict::class.java) { sync.sync(remote) }
            assertEquals(1, remote.requests)
            val current = db.amountReviews().single()
            assertEquals("5 L", current.theirs.amount)
            assertEquals("6 L", current.mine.amount)
            assertThrows(android.database.SQLException::class.java) { db.resolveAmount(first, true) }
            db.resolveAmount(current, false)
            assertEquals(1, sync.sync(remote))
            assertEquals(0, sync.sync(remote))
            assertEquals(2, remote.requests)
            assertEquals(food.copy(quantity = 5.toBigDecimal(), place = Place.Freezer, note = "Opened"),
                CloudRecords.toFood(remote.rows.getValue(food.id)))
        }
    }

    @Test fun interruptedAmountChoiceAfterLocalRevertAndNewRemoteTagIsAbsolute() {
        remote.set(CloudRecords.food(food))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.save(food.copy(quantity = 8.toBigDecimal()))
            val offline = object : CloudGateway by remote {
                override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> =
                    throw IOException("Lost connection")
            }
            assertThrows(IOException::class.java) { sync.sync(offline) }
            db.save(food)
            assertEquals(0, sync.pending())
            remote.set(CloudRecords.food(food.copy(quantity = 7.toBigDecimal())))
            assertThrows(AmountConflict::class.java) { sync.sync(remote) }
            val review = db.amountReviews().single()
            assertEquals("10 L", review.mine.amount)
            assertEquals("7 L", review.theirs.amount)
            db.resolveAmount(review, true)
            assertEquals(1, sync.sync(remote))
            assertEquals(0, sync.sync(remote))
            assertEquals(1, remote.requests)
            assertEquals("10 L", CloudRecords.toFood(remote.rows.getValue(food.id)).amount)
        }
    }

    @Test fun interruptedGroceryResumesDuplicateCleanupAfterChoosingTheReopenedHouseholdRequest() {
        val earlier = Food(name = "Tea", shopping = true, unit = "box", createdAt = 1)
        val later = earlier.copy(id = newId(), checked = true, createdAt = 2)
        remote.set(CloudRecords.food(earlier))
        remote.set(CloudRecords.food(later))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.save(later.copy(quantity = 2.toBigDecimal()))
            remote.interrupted = true
            assertThrows(IOException::class.java) { sync.sync(remote) }
            remote.interrupted = false
            remote.set(CloudRecords.food(later.copy(checked = false, quantity = 3.toBigDecimal())))
            assertThrows(AmountConflict::class.java) { sync.sync(remote) }
            assertEquals(2, db.items().size)
            db.resolveAmount(db.amountReviews().single(), false)
            sync.sync(remote)
            assertEquals(earlier.copy(quantity = 3.toBigDecimal()), db.items().single())
            assertEquals(setOf(earlier.id), remote.rows.keys)
            assertEquals(0, sync.sync(remote))
        }
    }

    @Test fun interruptedPageReviewsMilkAndBreadTogetherWithoutReplayingEitherChange() {
        val sent = recipe.copy(steps = listOf(RecipeStep("Mix slowly")))
        val mine = recipe.copy(steps = listOf(RecipeStep("Fold")))
        val owner = recipe.copy(steps = listOf(RecipeStep("Knead")), notes = "Cover")
        remote.set(CloudRecords.recipe(recipe))
        remote.set(CloudRecords.food(food))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.writableDatabase.execSQL("UPDATE cloud_status SET confirmed=45")
            db.save(food.copy(quantity = 8.toBigDecimal()))
            db.saveRecipeEdit(recipe, sent)
            remote.interrupted = true
            assertThrows(IOException::class.java) { sync.sync(remote) }
            assertEquals(2, db.readableDatabase.rawQuery("SELECT * FROM cloud_attempt", null).use { it.count })
            db.save(food.copy(quantity = 6.toBigDecimal()))
            db.saveRecipeEdit(sent, mine)
        }
        remote.interrupted = false
        remote.set(CloudRecords.food(food.copy(quantity = 7.toBigDecimal(), brand = "Farmhouse")))
        remote.set(CloudRecords.recipe(owner))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            assertThrows(AmountConflict::class.java) { sync.sync(remote) }
            assertFalse(sync.awaitingReceipt())
            assertEquals(45L, sync.lastConfirmed())
            val overview = requireNotNull(db.syncOverview(placement))
            assertEquals("8 L", overview.amounts.single().attempted)
            assertEquals("7 L", overview.amounts.single().theirs.amount)
            assertEquals("Farmhouse", overview.amounts.single().mine.brand)
            assertEquals(sent.steps, overview.recipes.single().attempted!!.steps)
            assertEquals(mine.copy(notes = "Cover"), overview.recipes.single().mine)
            assertEquals(owner, overview.recipes.single().theirs)
            db.resolveAmount(overview.amounts.single(), true)
        }
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            assertThrows(RecipeConflict::class.java) { sync.sync(remote) }
            assertTrue(db.amountReviews().isEmpty())
            assertEquals(1, remote.requests)
            assertEquals(45L, sync.lastConfirmed())
            val review = db.recipeReviews().single()
            assertEquals(sent.steps, review.attempted!!.steps)
            db.resolveRecipe(review, RecipeChoice.Household)
            assertEquals(1, sync.sync(remote))
            assertEquals(0, sync.sync(remote))
            assertEquals(2, remote.requests)
            assertEquals("6 L", CloudRecords.toFood(remote.rows.getValue(food.id)).amount)
            assertEquals(owner, db.storedRecipe(recipe.id))
            assertEquals(0, sync.pending())
            assertTrue(db.recipeReviews().isEmpty())
        }
    }

    @Test fun interruptedShoppingAndRecipeWithConvergedAmountOnlyAsksAboutIngredients() {
        val tea = Food(name = "Tea", shopping = true, quantity = 1.toBigDecimal(), unit = "box")
        val sent = recipe.copy(ingredients = emptyList())
        val owner = recipe.copy(ingredients = listOf(Ingredient("Yeast")))
        remote.set(CloudRecords.recipe(recipe))
        remote.set(CloudRecords.food(tea))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.save(tea.copy(quantity = 2.toBigDecimal()))
            db.saveRecipeEdit(recipe, sent)
            remote.interrupted = true
            assertThrows(IOException::class.java) { sync.sync(remote) }
            remote.set(CloudRecords.recipe(owner))
            remote.set(CloudRecords.food(tea.copy(quantity = 2.toBigDecimal(), note = "Decaf")))
            assertThrows(RecipeConflict::class.java) { sync.sync(remote) }
            assertFalse(sync.awaitingReceipt())
            assertTrue(db.amountReviews().isEmpty())
            assertEquals("Decaf", db.items().single().note)
            val review = db.recipeReviews().single()
            assertEquals(emptyList<Ingredient>(), review.attempted!!.ingredients)
            db.resolveRecipe(review, RecipeChoice.Household)
            assertEquals(0, sync.sync(remote))
            assertEquals(1, remote.requests)
            assertEquals(owner, db.storedRecipe(recipe.id))
        }
    }

    @Test fun interruptedPageRejectsAnUnrelatedRecipeEditWithoutAdvancingTheAmount() {
        val unsupported = recipe.copy(steps = emptyList(), notes = "My notes")
        remote.set(CloudRecords.food(food))
        remote.set(CloudRecords.recipe(recipe))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            val original = db.readableDatabase.cloudBaseline()
            db.save(food.copy(quantity = 8.toBigDecimal()))
            db.saveRecipeEdit(recipe, unsupported)
            remote.interrupted = true
            assertThrows(IOException::class.java) { sync.sync(remote) }
            remote.set(CloudRecords.food(food.copy(quantity = 7.toBigDecimal(), brand = "Farmhouse")))
            remote.set(CloudRecords.recipe(recipe.copy(steps = listOf(RecipeStep("Bake")))))
            assertEquals("UNCONFIRMED_WRITE", assertThrows(CloudFailure::class.java) { sync.sync(remote) }.code)
            assertEquals(original, db.readableDatabase.cloudBaseline())
            assertTrue(db.amountReviews().isEmpty())
            assertTrue(db.recipeReviews().isEmpty())
            assertEquals("Farm", db.items().single().brand)
            assertEquals(unsupported, db.storedRecipe(recipe.id))
            assertEquals(2, db.readableDatabase.rawQuery("SELECT * FROM cloud_attempt", null).use { it.count })
            assertEquals(1, remote.requests)
        }
    }

    @Test fun interruptedMixedPageKeepsItsWholeJournalAndNeverCreatesPartialReviews() {
        val tea = Food(name = "Tea", shopping = true, unit = "box")
        remote.set(CloudRecords.food(food))
        remote.set(CloudRecords.food(tea))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            val base = db.readableDatabase.cloudBaseline()
            db.save(food.copy(quantity = 8.toBigDecimal()))
            db.save(tea.copy(note = "Decaf"))
            remote.interrupted = true
            assertThrows(IOException::class.java) { sync.sync(remote) }
            remote.set(CloudRecords.food(food.copy(quantity = 7.toBigDecimal())))
            remote.set(CloudRecords.food(tea.copy(note = "Green")))
            assertEquals("UNCONFIRMED_WRITE", assertThrows(CloudFailure::class.java) { sync.sync(remote) }.code)
            assertTrue(sync.awaitingReceipt())
            assertEquals(2, db.readableDatabase.rawQuery("SELECT * FROM cloud_attempt", null).use { it.count })
            assertEquals(base, db.readableDatabase.cloudBaseline())
            assertTrue(db.readableDatabase.amountMarkers().isEmpty())
            assertEquals("8 L", db.items().single { !it.shopping }.amount)
            assertEquals(1, remote.requests)
        }
    }

    @Test fun interruptedGroceryAndPantryAmountsSurviveRefreshAndResolveIndependently() {
        val tea = Food(name = "Tea", shopping = true, unit = "box")
        remote.set(CloudRecords.food(food))
        remote.set(CloudRecords.food(tea))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.save(food.copy(quantity = 8.toBigDecimal()))
            db.save(tea.copy(unspecified = true))
            remote.interrupted = true
            assertThrows(IOException::class.java) { sync.sync(remote) }
            remote.interrupted = false
            remote.set(CloudRecords.food(food.copy(quantity = 7.toBigDecimal())))
            remote.set(CloudRecords.food(tea.copy(quantity = 3.toBigDecimal(), checked = true)))
            assertThrows(AmountConflict::class.java) { sync.sync(remote) }
            val reviews = db.amountReviews()
            assertEquals(2, reviews.size)
            val first = reviews.single { it.mine.shopping }
            assertEquals("No quantity (box)", first.attempted)
            assertTrue(first.mine.checked)
            db.resolveAmount(reviews.single { !it.mine.shopping }, false)
            assertNull(db.readableDatabase.attemptedAmount(food.id))
            remote.set(CloudRecords.food(tea.copy(quantity = 4.toBigDecimal(), note = "New", checked = true)))
            assertThrows(AmountConflict::class.java) { sync.sync(remote) }
            assertThrows(android.database.SQLException::class.java) { db.resolveAmount(first, false) }
            assertEquals(1, remote.requests)
        }
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            val latest = db.amountReviews().single()
            assertEquals("No quantity (box)", latest.attempted)
            assertEquals("4 box", latest.theirs.amount)
            db.resolveAmount(latest, true)
            assertEquals(1, sync.sync(remote))
            assertEquals(0, sync.sync(remote))
            assertNull(db.readableDatabase.attemptedAmount(tea.id))
            assertTrue(db.readableDatabase.chosenAmounts().isEmpty())
            assertEquals(2, remote.requests)
            assertEquals(tea.copy(unspecified = true, checked = true, note = "New"), CloudRecords.toFood(remote.rows.getValue(tea.id)))
            assertEquals("7 L", db.items().single { !it.shopping }.amount)
        }
    }

    @Test fun changedIdentityOrMissingItemCannotTurnALostReplyIntoAnAmountChoice() {
        remote.set(CloudRecords.food(food))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.save(food.copy(quantity = 8.toBigDecimal()))
            remote.interrupted = true
            assertThrows(IOException::class.java) { sync.sync(remote) }
            val updated = food.copy(quantity = 7.toBigDecimal())
            for (other in listOf(updated.copy(name = "Other"), updated.copy(createdAt = food.createdAt + 1), null)) {
                if (other == null) remote.rows.clear() else remote.set(CloudRecords.food(other))
                assertEquals("UNCONFIRMED_WRITE", assertThrows(CloudFailure::class.java) { sync.sync(remote) }.code)
                assertTrue(sync.awaitingReceipt())
                assertTrue(db.amountReviews().isEmpty())
                assertEquals("8 L", db.items().single().amount)
            }
            assertEquals(1, remote.requests)
        }
    }

    @Test fun mergeOfflineStockDeltaOnceOverAnIndependentEditAndLostReply() {
        remote.set(CloudRecords.food(food))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.save(food.copy(quantity = 8.toBigDecimal()))
        }
        remote.set(CloudRecords.food(food.copy(quantity = 7.toBigDecimal(), note = "Open")))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            assertEquals(1, sync.pending())
            remote.interrupted = true
            assertThrows(IOException::class.java) { sync.sync(remote) }
        }
        remote.interrupted = false
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            assertEquals(0, sync.sync(remote))
            assertEquals("5 L", db.items().single().amount)
            assertEquals("Open", db.items().single().note)
            assertEquals(1, remote.requests)
            assertEquals(0, sync.pending())
        }
    }

    @Test fun concurrentOpenGroceriesKeepOldestAndMaximumAcrossLostAcknowledgement() {
        val older = Food(name = "Milk", unit = "l", shopping = true, createdAt = 10)
        val newer = Food(name = "milk", unit = "L", shopping = true, quantity = 2.toBigDecimal(),
            category = "Dairy", note = "Oat", createdAt = 20)
        val checked = older.copy(id = newId(), checked = true, createdAt = 1)
        val gallon = older.copy(id = newId(), unit = "gal", createdAt = 5)
        for (line in listOf(newer, gallon, checked)) remote.set(CloudRecords.food(line))
        KitchenStore(app, key).use { db ->
            db.save(older)
            remote.interrupted = true
            assertThrows(IOException::class.java) { CloudSync(db, placement).sync(remote) }
            assertEquals(setOf(older.id, gallon.id, checked.id), remote.rows.keys)
        }
        KitchenStore(app, key).use { db ->
            remote.interrupted = false
            val sync = CloudSync(db, placement)
            assertEquals(0, sync.sync(remote))
            assertEquals(0, sync.pending())
            assertEquals(1, remote.requests)
            val keeper = db.items().single { it.id == older.id }
            assertEquals(older.copy(quantity = 2.toBigDecimal(), category = "Dairy", note = "Oat"), keeper)
            assertEquals(remote.rows.keys, db.items().map { it.id }.toSet())
        }
    }

    @Test fun checkedGroceryCannotBeDeletedAsADuplicateOnRetry() {
        val mine = Food(name = "Milk", shopping = true, createdAt = 1)
        val other = mine.copy(id = newId(), createdAt = 2, quantity = 4.toBigDecimal(), note = "For cake")
        remote.set(CloudRecords.food(other))
        val racing = object : CloudGateway by remote {
            var writes = 0
            override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
                if (++writes == 1) {
                    assertEquals(setOf("create", "delete"), operations.map { it.kind }.toSet())
                    remote.set(CloudRecords.food(other.copy(checked = true)))
                    throw CloudWriteConflict()
                }
                return remote.commit(operations)
            }
        }
        KitchenStore(app, key).use { db ->
            db.save(mine)
            val sync = CloudSync(db, placement)
            sync.sync(racing)
            assertEquals(setOf(mine.id, other.id), remote.rows.keys)
            assertEquals(mine, db.items().single { it.id == mine.id })
            assertTrue(db.items().single { it.id == other.id }.checked)
            assertEquals(0, sync.pending())
        }
    }

    @Test fun olderGroceryBecomingCheckedLeavesMyNewerRequestOpen() {
        val owner = Food(name = "Bread", shopping = true, createdAt = 1)
        val mine = owner.copy(id = newId(), createdAt = 2, note = "Wholemeal", quantity = 2.toBigDecimal())
        remote.set(CloudRecords.food(owner))
        val racing = object : CloudGateway by remote {
            var writes = 0
            override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
                if (++writes == 1) {
                    assertEquals("update", operations.single().kind)
                    remote.set(CloudRecords.food(owner.copy(checked = true)))
                    throw CloudWriteConflict()
                }
                return remote.commit(operations)
            }
        }
        KitchenStore(app, key).use { db ->
            db.save(mine)
            CloudSync(db, placement).sync(racing)
            assertEquals(setOf(owner.id, mine.id), remote.rows.keys)
            assertEquals(CloudRecords.food(owner.copy(checked = true)).fields, remote.rows.getValue(owner.id).fields)
            assertEquals(mine, db.items().single { it.id == mine.id })
        }
    }

    @Test fun unchangedKeeperIsProtectedWhenTheOwnerRenamesItDuringDeletion() {
        val old = Food(name = "Bread", shopping = true, createdAt = 1)
        val duplicate = old.copy(id = newId(), createdAt = 2)
        val changed = old.copy(name = "Rye")
        remote.set(CloudRecords.food(old))
        remote.set(CloudRecords.food(duplicate))
        val racing = object : CloudGateway by remote {
            var writes = 0
            override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
                writes++
                assertEquals(1, writes)
                assertEquals(duplicate.id, operations.single { it.kind == "delete" }.record.id)
                val guard = operations.single { it.kind == "update" }
                assertEquals(remote.rows.getValue(old.id), guard.record)
                assertEquals(setOf("updatedAt"), guard.wire(10).getJSONObject("record")
                    .getJSONObject("fields").keys().asSequence().toSet())
                remote.set(CloudRecords.food(changed))
                throw CloudWriteConflict()
            }
        }
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            assertEquals(0, sync.sync(remote))
            remote.set(CloudRecords.food(duplicate))
            assertEquals(0, sync.sync(racing))
            assertEquals(1, racing.writes)
            assertEquals(setOf("Bread", "Rye"), db.items().map { it.name }.toSet())
            assertEquals(0, sync.pending())
        }
    }

    @Test fun rejectedGroceryMergeReplansEvenWithoutAnotherServerEdit() {
        val old = Food(name = "Tea", shopping = true, createdAt = 1)
        val extra = old.copy(id = newId(), createdAt = 2, note = "Green")
        remote.set(CloudRecords.food(extra))
        val denied = object : CloudGateway by remote {
            override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> =
                throw CloudFailure("WRITE_DENIED")
        }
        KitchenStore(app, key).use { db ->
            db.save(old)
            val sync = CloudSync(db, placement)
            assertEquals("WRITE_DENIED", assertThrows(CloudFailure::class.java) { sync.sync(denied) }.code)
            assertEquals(setOf(old.id, extra.id), db.items().map { it.id }.toSet())
            assertFalse(sync.awaitingReceipt())
            assertEquals("create", sync.pendingOperations().single().kind)
        }
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            assertEquals(2, sync.sync(remote))
            assertEquals(old.copy(note = "Green"), db.items().single())
            assertEquals(0, sync.sync(remote))
            assertEquals(1, remote.requests)
        }
    }

    @Test fun lostReceiptKeepsAnOfflineCheckAndLaterKeeperEditAcrossReopen() {
        val old = Food(name = "Rice", shopping = true, createdAt = 1)
        val extra = old.copy(id = newId(), createdAt = 2, quantity = 3.toBigDecimal(), note = "Long grain")
        remote.set(CloudRecords.food(old))
        remote.interrupted = true
        KitchenStore(app, key).use { db ->
            db.save(extra)
            val sync = CloudSync(db, placement)
            assertThrows(IOException::class.java) { sync.sync(remote) }
            assertTrue(sync.awaitingReceipt())
            assertEquals(2, db.items().size)
            db.save(db.items().single { it.id == old.id }.copy(note = "New note"))
            db.save(extra.copy(checked = true))
        }
        remote.interrupted = false
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            assertEquals(2, sync.sync(remote))
            assertFalse(sync.awaitingReceipt())
            val items = db.items().associateBy { it.id }
            assertEquals(old.copy(quantity = 3.toBigDecimal(), note = "New note"), items.getValue(old.id))
            assertEquals(extra.copy(checked = true), items.getValue(extra.id))
            assertEquals(0, sync.sync(remote))
            assertEquals(2, remote.requests)
        }
    }

    @Test fun alreadyRequestedQuantityCanBeCombinedLocallyWithoutWritingTheHousehold() {
        val owner = Food(name = "Limes", shopping = true, createdAt = 1, quantity = 4.toBigDecimal())
        remote.set(CloudRecords.food(owner))
        KitchenStore(app, key).use { db ->
            db.save(owner.copy(id = newId(), createdAt = 2, quantity = 2.toBigDecimal()))
            val sync = CloudSync(db, placement)
            assertEquals(0, sync.sync(remote))
            assertEquals(owner, db.items().single())
            assertEquals(0, remote.requests)
            assertEquals(0, sync.pending())
        }
    }

    @Test fun acknowledgedDeleteMissingFromBothSidesLeavesNoPendingWorkOnReopen() {
        remote.set(CloudRecords.food(food))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.remove(food)
            remote.interrupted = true
            assertThrows(IOException::class.java) { sync.sync(remote) }
            assertTrue(remote.rows.isEmpty())
        }
        remote.interrupted = false
        KitchenStore(app, key).use { db -> assertEquals(0, CloudSync(db, placement).sync(remote)) }
        KitchenStore(app, key).use { db ->
            assertEquals(0, CloudSync(db, placement).pending())
            assertTrue(db.items().isEmpty())
            assertEquals(1, remote.requests)
        }
    }

    @Test fun blankUnitsAndTiedDatesResolveInUuidOrderWithFirstFilledMetadata() {
        val first = Food(id = "00000000-0000-4000-8000-000000000001", name = "Eggs",
            shopping = true, createdAt = 1, unspecified = true, unit = "", category = "Dairy")
        val second = first.copy(id = "00000000-0000-4000-8000-000000000002",
            name = "EGGS", note = "Free range", category = "")
        val last = first.copy(id = newId(), createdAt = 3, quantity = 12.toBigDecimal(),
            unspecified = false, category = "Other", note = "Another note")
        for (line in listOf(last, second, first)) remote.set(CloudRecords.food(line))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            assertEquals(0, sync.sync(remote))
            assertEquals(0, remote.requests)
            assertEquals(3, db.items().size)
            assertEquals(0, sync.sync(remote))
            remote.set(CloudRecords.food(last.copy(note = "Updated on iOS")))
            assertEquals(3, sync.sync(remote))
            val keeper = db.items().single()
            assertEquals(first.id, keeper.id)
            assertEquals("Free range", keeper.note)
            assertEquals("Dairy", keeper.category)
            assertEquals("12", keeper.amount)
            assertEquals(0, sync.sync(remote))
        }
    }

    @Test fun failedPhotoStagingDoesNotLeaveAnAmbiguousWriteAfterIndependentOwnerEdit() {
        remote.set(CloudRecords.food(food))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            val photo = db.photos.stage(byteArrayOf(1, 2, 3))
            db.save(food.copy(photo = photo))
            val staging = object : CloudGateway by remote {
                override fun uploadPhoto(digest: String, bytes: ByteArray) { throw IOException("Disconnected") }
            }
            assertThrows(IOException::class.java) { sync.sync(staging) }
            assertEquals(0, remote.requests)
            remote.set(CloudRecords.food(food.copy(note = "Owner edit")))
            val retry = object : CloudGateway by remote {
                override fun uploadPhoto(digest: String, bytes: ByteArray) { assertEquals(photo, digest) }
            }
            assertEquals(1, sync.sync(retry))
            assertEquals("Owner edit", db.items().single().note)
            assertEquals(photo, db.items().single().photo)
            assertEquals(0, sync.pending())
        }
    }

    @Test fun newerGroceryRequestSurvivesOfflinePurchase() {
        val line = Food(name = "Tea", shopping = true, checked = true, unit = "box")
        val changed = line.copy(name = "Black tea", quantity = 3.toBigDecimal(), note = "Decaf", checked = false)
        remote.set(CloudRecords.food(line))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.putAway()
            remote.set(CloudRecords.food(changed))
            assertThrows(CheckoutConflict::class.java) { sync.sync(remote) }
            assertEquals(0, remote.requests)
            assertEquals("Decaf", remote.rows.getValue(line.id).string("note"))
            assertEquals("Tea", db.items().single().name)
        }
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            val choice = db.syncOverview(placement)!!.purchases.single()
            assertEquals(remote.rows[line.id], choice.request)
            assertThrows(android.database.SQLException::class.java) { db.resolveCheckout(choice, false) }
            assertThrows(android.database.SQLException::class.java) {
                db.resolveCheckout(choice.copy(scope = "local"), CheckoutChoice.RemoveRequest, placement)
            }
            db.save(choice.lot.copy(note = "Breakfast"))
            assertThrows(android.database.SQLException::class.java) {
                db.resolveCheckout(choice, CheckoutChoice.RemoveRequest, placement)
            }
            val current = db.checkoutReviews().single()
            db.resolveCheckout(current, CheckoutChoice.KeepRequest, placement)
            assertEquals("Decaf", db.items().single { it.shopping }.note)
            assertEquals(1, sync.pending())
            assertThrows(android.database.SQLException::class.java) {
                db.resolveCheckout(current, CheckoutChoice.RemoveRequest, placement)
            }
            remote.set(CloudRecords.food(changed.copy(note = "One decaf")))
            assertEquals(1, sync.sync(remote))
            assertEquals("One decaf", db.items().single { it.shopping }.note)
            assertEquals("Breakfast", db.items().single { !it.shopping }.note)
            assertEquals(2, remote.rows.size)
            assertEquals(0, sync.sync(remote))
            assertEquals(1, remote.requests)
        }
    }

    @Test fun confirmedPurchaseRechecksEditsOnConflictAndRecoversOneAtomicWrite() {
        val line = Food(name = "Tea", shopping = true, checked = true, unit = "box")
        val empty = Food(name = "Tea", unit = "box", quantity = java.math.BigDecimal.ZERO)
        remote.set(CloudRecords.food(line))
        remote.set(CloudRecords.food(empty))
        val latest = line.copy(unit = "bags", quantity = 12.toBigDecimal())
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.putAway()
            remote.set(CloudRecords.food(line.copy(note = "Decaf")))
            assertThrows(CheckoutConflict::class.java) { sync.sync(remote) }
            val older = db.checkoutReviews().single()
            remote.set(CloudRecords.food(line.copy(note = "Mint")))
            assertThrows(CheckoutConflict::class.java) { sync.sync(remote) }
            assertThrows(android.database.SQLException::class.java) {
                db.resolveCheckout(older, CheckoutChoice.RemoveRequest, placement)
            }
            val review = db.checkoutReviews().single()
            db.resolveCheckout(review, CheckoutChoice.RemoveRequest, placement)
            assertEquals(2, sync.pending())
            val race = object : CloudGateway by remote {
                override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
                    assertEquals(setOf(empty.id, line.id), operations.map { it.record.id }.toSet())
                    assertEquals(review.request?.tag, operations.single { it.kind == "delete" }.record.tag)
                    remote.set(CloudRecords.food(latest))
                    throw CloudWriteConflict()
                }
            }
            assertThrows(CheckoutConflict::class.java) { sync.sync(race) }
            assertFalse(sync.awaitingReceipt())
            assertEquals(0, remote.requests)
        }
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            val review = db.checkoutReviews().single()
            assertEquals(remote.rows[line.id], review.request)
            db.resolveCheckout(review, CheckoutChoice.RemoveRequest, placement)
            remote.interrupted = true
            assertThrows(IOException::class.java) { sync.sync(remote) }
            assertTrue(sync.awaitingReceipt())
        }
        KitchenStore(app, key).use { db ->
            remote.interrupted = false
            val sync = CloudSync(db, placement)
            assertEquals(0, sync.sync(remote))
            assertFalse(sync.awaitingReceipt())
            assertTrue(db.checkoutReviews().isEmpty())
            assertEquals(1, remote.requests)
            assertEquals(empty.id, remote.rows.values.single().id)
            assertEquals("1 box", db.items().single().amount)
        }
    }

    @Test fun editedRequestDisappearingBeforeConfirmationRequiresADuplicateDecision() {
        val line = Food(name = "Tea", shopping = true, checked = true)
        remote.set(CloudRecords.food(line))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.putAway()
            remote.set(CloudRecords.food(line.copy(unspecified = true, unit = "")))
            assertThrows(CheckoutConflict::class.java) { sync.sync(remote) }
            val edited = db.checkoutReviews().single()
            assertTrue(CloudRecords.toFood(requireNotNull(edited.request)).unspecified)
            remote.rows.clear()
            assertThrows(CheckoutConflict::class.java) { sync.sync(remote) }
            val removed = db.checkoutReviews().single()
            assertNull(removed.request)
            assertThrows(android.database.SQLException::class.java) {
                db.resolveCheckout(edited, CheckoutChoice.RemoveRequest, placement)
            }
            db.resolveCheckout(removed, CheckoutChoice.UseHousehold, placement)
            assertEquals(0, sync.sync(remote))
            assertTrue(db.items().isEmpty())
            assertEquals(0, remote.requests)
        }
    }

    @Test fun spentLotCannotEraseAnEditedRequestAndNewTagsAloneNeedNoReview() {
        val line = Food(name = "Tea", shopping = true, checked = true)
        val unchanged = Food(name = "Coffee", shopping = true, checked = true)
        remote.set(CloudRecords.food(line))
        remote.set(CloudRecords.food(unchanged))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.putAway()
            remote.set(CloudRecords.food(line.copy(checked = false, note = "Extra")))
            remote.set(CloudRecords.food(unchanged))
            assertThrows(CheckoutConflict::class.java) { sync.sync(remote) }
            db.remove(db.checkoutReviews().single().lot)
            assertEquals(2, sync.sync(remote))
            assertTrue(db.checkoutReviews().isEmpty())
            assertEquals("Extra", db.items().single { it.shopping }.note)
            assertEquals("Coffee", db.items().single { !it.shopping }.name)
            assertEquals("Extra", remote.rows.getValue(line.id).string("note"))
            assertEquals(0, sync.pending())
        }
    }

    @Test fun twoOfflineCheckoutsAndAServerRaceRequireAnExplicitChoiceForOnlyTheLinkedLot() {
        val line = Food(name = "Tea", shopping = true, checked = true)
        val other = Food(name = "Tea", quantity = 9.toBigDecimal())
        val rival = Food(name = "Tea", quantity = 3.toBigDecimal())
        remote.set(CloudRecords.food(line))
        remote.set(CloudRecords.food(other))
        val first = KitchenStore(app, key)
        val lot = first.use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.putAway()
            val local = db.items().single { it.id != other.id }
            // Simulate a v16 queue from before checkout links had a prefix.
            db.writableDatabase.execSQL("UPDATE sync_groups SET action=?", arrayOf(newId()))
            val race = object : CloudGateway by remote {
                override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
                    remote.rows.remove(line.id)
                    remote.set(CloudRecords.food(rival))
                    throw CloudWriteConflict()
                }
            }
            assertThrows(CheckoutConflict::class.java) { sync.sync(race) }
            assertFalse(sync.awaitingReceipt())
            assertEquals(2, sync.pending())
            assertEquals(setOf(local.id, other.id), db.items().map { it.id }.toSet())
            local
        }
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            val firstReview = db.syncOverview(placement)!!.purchases.single()
            assertEquals(lot, firstReview.lot)
            assertThrows(CheckoutConflict::class.java) { sync.sync(remote) }
            assertEquals(0, remote.requests)
            db.save(lot.copy(note = "Later edit"))
            assertThrows(android.database.SQLException::class.java) { db.resolveCheckout(firstReview, false) }
            val current = db.checkoutReviews().single()
            assertEquals("Later edit", current.lot.note)
            assertThrows(android.database.SQLException::class.java) { db.resolveCheckout(current.copy(scope = "local"), false) }
            db.resolveCheckout(current, false)
            assertThrows(android.database.SQLException::class.java) { db.resolveCheckout(current, true) }
            assertEquals(0, sync.sync(remote))
            assertEquals(0, remote.requests)
            assertEquals(setOf(other.id, rival.id), db.items().map { it.id }.toSet())
            assertTrue(db.checkoutReviews().isEmpty())
        }
    }

    @Test fun priorLostReceiptStaysRecoveredWhenAnUnrelatedCheckoutPausesTheSamePull() {
        val line = Food(name = "Tea", shopping = true, checked = true)
        remote.set(CloudRecords.food(line))
        remote.set(CloudRecords.food(food))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.save(food.copy(quantity = 8.toBigDecimal()))
            remote.interrupted = true
            assertThrows(IOException::class.java) { sync.sync(remote) }
            assertTrue(sync.awaitingReceipt())
            db.putAway()
            db.save(food.copy(quantity = 7.toBigDecimal()))
            remote.rows.remove(line.id)
            remote.interrupted = false
            assertThrows(CheckoutConflict::class.java) { sync.sync(remote) }
            assertFalse(sync.awaitingReceipt())
            assertEquals(1, remote.requests)
        }
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            db.resolveCheckout(db.checkoutReviews().single(), false)
            // The first phone used two, then one. Another cook used 1.5.
            // Reapplying the first deduction would leave 3.5 instead of 5.5.
            remote.set(CloudRecords.food(food.copy(quantity = 6.5.toBigDecimal())))
            assertEquals(1, sync.sync(remote))
            assertEquals("5.5 L", db.items().single().amount)
            assertEquals(5.5, remote.rows.getValue(food.id).number("quantity")!!.toDouble(), 0.00001)
            assertEquals(0, sync.pending())
        }
    }

    @Test fun competingRefillsCanKeepBothQuantitiesWithoutAddingThemToAnEditedHouseholdLot() {
        val empty = food.copy(quantity = 0.toBigDecimal(), expires = null)
        val line = Food(name = "Milk", shopping = true, checked = true, unit = "L", quantity = 2.toBigDecimal())
        remote.set(CloudRecords.food(empty))
        remote.set(CloudRecords.food(line))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.putAway()
            db.save(db.items().single().copy(expires = date, note = "Phone"))
            remote.rows.remove(line.id)
            remote.set(CloudRecords.food(food.copy(quantity = 5.toBigDecimal(), note = "Household")))
            assertThrows(CheckoutConflict::class.java) { sync.sync(remote) }
            val review = db.checkoutReviews().single()
            assertEquals(food.id, review.lot.id)
            db.resolveCheckout(review, true)
            assertEquals(1, sync.pending())
            remote.interrupted = true
            assertThrows(IOException::class.java) { sync.sync(remote) }
        }
        KitchenStore(app, key).use { db ->
            remote.interrupted = false
            val sync = CloudSync(db, placement)
            assertEquals(0, sync.sync(remote))
            assertEquals(0, sync.pending())
            assertEquals(1, remote.requests)
            assertEquals(2, remote.rows.size)
            val stock = db.items()
            assertEquals("Household", stock.single { it.id == food.id && it.amount == "5 L" }.note)
            assertEquals("Phone", stock.single { it.id != food.id && it.amount == "2 L" && it.expires == date }.note)
        }
    }

    @Test fun puttingAwayChangesRecordIdentityAndRemoteDeleteStopsQueuedEdits() {
        val purchase = food.asPurchase().copy(checked = true)
        remote.set(CloudRecords.food(purchase))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.putAway()
            assertEquals(2, sync.sync(remote))
            assertFalse(purchase.id in remote.rows)
            assertEquals(CloudType.PantryItem, remote.rows.values.single().type)
            db.save(db.items().single().copy(note = "Locally edited"))
            remote.rows.clear()
            assertEquals(0, sync.sync(remote))
            assertTrue(db.items().isEmpty())
        }
    }

    @Test fun lostCreateReplyAndOwnerCheckOffSurviveAnotherLocalEdit() {
        val line = Food(name = "Pear", shopping = true)
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            db.save(line)
            remote.interrupted = true
            assertThrows(IOException::class.java) { sync.sync(remote) }
            remote.set(CloudRecords.food(line.copy(checked = true)))
            db.save(line.copy(note = "Green"))
            remote.interrupted = false
            assertEquals(1, sync.sync(remote))
            val result = remote.rows.values.single()
            assertEquals("Green", result.fields["note"])
            assertEquals(1L, result.fields["checked"])
            assertEquals(0, sync.pending())
        }
    }

    @Test fun recipeDataFromSwiftWithDifferentKeyOrderDoesNotCreateAnEdit() {
        val row = CloudRecords.recipe(recipe).wire()
        val bytes = row.getJSONObject("fields").getJSONObject("ingredientsJSON")
        val decoded = JSONArray(String(java.util.Base64.getDecoder().decode(bytes.getString("value"))))
        val obj = decoded.getJSONObject(0)
        obj.put("id", obj.remove("id"))
        bytes.put("value", java.util.Base64.getEncoder().encodeToString(decoded.toString().toByteArray()))
        assertEquals(recipe, CloudRecords.toRecipe(CloudRecords.fromWire(row)))
        assertEquals(CloudRecords.recipe(recipe), CloudRecords.canonical(CloudRecords.fromWire(row)))
    }

    @Test fun removalNeedsExactRemoteSnapshotAndDurableRetentionBeforeSubmission() {
        val owner = key.personalKey()
        val source = Server(owner)
        source.set(CloudRecords.food(food))
        var attempts = 0
        val selection = KitchenSelection(app)
        val api = object : CloudGateway by source {
            override fun removePersonal() {
                check(selection.current() is OfflineKitchen)
                attempts++
                throw IOException("Lost receipt")
            }
        }
        KitchenStore(app, owner).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(api)
            selection.select(owner)
            fun blocked(reason: String, gateway: CloudGateway = api) {
                assertEquals(reason, assertThrows(CloudFailure::class.java) {
                    sync.removePersonal(gateway) { error("Must not detach") }
                }.code)
            }
            blocked("WRONG_HOUSEHOLD", remote)
            db.save(food.copy(note = "Local"))
            blocked("UNSENT_CHANGES")
            db.save(food)
            source.set(CloudRecords.food(food.copy(note = "Changed")))
            blocked("KITCHEN_CHANGED")
            sync.sync(api)
            assertThrows(IOException::class.java) { sync.removePersonal(api) { throw IOException("Disk full") } }
            assertEquals(0, attempts)
            assertEquals(owner, selection.current())
            assertEquals("REMOVAL_UNCONFIRMED", assertThrows(CloudFailure::class.java) {
                sync.removePersonal(api) { selection.retain(owner) }
            }.code)
            assertEquals("OFFLINE_KITCHEN", assertThrows(CloudFailure::class.java) { sync.sync(api) }.code)
            blocked("OFFLINE_KITCHEN")
            assertEquals(1, attempts)
        }
        val restored = KitchenSelection(app)
        val copy = restored.current() as OfflineKitchen
        assertEquals(listOf(copy), restored.copies())
        KitchenStore(app, copy).use { db ->
            assertEquals("Changed", db.items().single().note)
            assertThrows(IllegalArgumentException::class.java) { CloudSync(db, placement) }
        }
        val fresh = restored.bind(api)
        assertEquals(owner.copy(revision = 1), fresh.key)
        assertEquals(remote, restored.bind(remote))
        assertThrows(IllegalArgumentException::class.java) { restored.retain(key) }
        KitchenStore(app, fresh.key).use { db ->
            assertTrue(db.items().isEmpty())
            restored.select(fresh.key)
            assertEquals(fresh.key, restored.current())
            restored.retain(fresh.key)
        }
        assertEquals(2, restored.copies().size)
        assertEquals(owner.copy(revision = 2), restored.bind(api).key)
        restored.select(copy)
        assertEquals(copy, restored.current())
        assertThrows(IllegalArgumentException::class.java) { OfflineKitchen("../kitchen.db", 1) }
    }

    @Test fun partialOrMisroutedSnapshotsDoNotDropData() {
        remote.set(CloudRecords.food(food))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            val responses = object : CloudTransport {
                override val environment = "development"
                var wrongZone = false
                var account = "guest"
                override fun request(path: String, body: JSONObject): JSONObject {
                    if (path == "public/users/caller") return JSONObject().put("userRecordName", account)
                    assertEquals("shared/changes/zone", path)
                    val id = JSONObject().put("zoneName", TEST_ZONE).put("ownerRecordName", if (wrongZone) "someone" else "owner")
                    val page = JSONObject().put("zoneID", id).put("records", JSONArray()).put("moreComing", true)
                        .put("syncToken", "repeated")
                    return JSONObject().put("zones", JSONArray().put(page))
                }
            }
            val api = CloudKitGateway(key, responses)
            fun fails(code: String) {
                assertEquals(code, assertThrows(CloudFailure::class.java) { sync.sync(api) }.code)
                assertEquals(food.id, db.items().single().id)
                assertEquals(0, sync.pending())
            }
            fails("INCOMPLETE_SNAPSHOT")
            responses.wrongZone = true
            fails("UNEXPECTED_ZONE")
            responses.account = "new guest"
            fails("ACCOUNT_CHANGED")
        }
    }

    @Test fun storageOverviewSeparatesEditsFromAnUnconfirmedReplyAfterReverting() {
        remote.set(CloudRecords.food(food))
        remote.set(CloudRecords.recipe(recipe))
        val new = Food(name = "Lemon")
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.removeRecipe(recipe.id)
            db.save(food.copy(note = "Use first"))
            db.save(new)
            assertEquals(SyncOverview(1, 1, 1, false), db.syncOverview(placement))
            remote.interrupted = true
            assertThrows(IOException::class.java) { sync.sync(remote) }
            db.saveRecipe(recipe)
            db.remove(new)
            db.save(food)
        }
        KitchenStore(app, key).use { db ->
            assertEquals(SyncOverview(0, 0, 0, true), db.syncOverview(placement))
            assertEquals(1, remote.requests)
            assertTrue(CloudSync(db, placement).awaitingReceipt())
        }
    }

    @Test fun leaveWaitsForWriteReceiptEvenAfterLocalRevertAndDatabaseReopen() {
        var leaves = 0
        val guest = object : CloudGateway by remote {
            override fun leave() { leaves++ }
        }
        val row = food.asPurchase()
        remote.set(CloudRecords.food(row))
        fun blocked(sync: CloudSync, reason: String) {
            assertEquals(reason, assertThrows(CloudFailure::class.java) { sync.leave(guest) }.code)
            assertEquals(0, leaves)
        }
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            val original = db.items().single()
            db.save(original.copy(checked = true))
            blocked(sync, "UNSENT_CHANGES")
            remote.interrupted = true
            assertThrows(IOException::class.java) { sync.sync(remote) }
            db.save(original)
        }
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            assertEquals(0, sync.pending())
            assertTrue(sync.awaitingReceipt())
            blocked(sync, "UNSENT_CHANGES")
            remote.interrupted = false
            sync.sync(remote)
            assertFalse(sync.awaitingReceipt())
            assertEquals(0, sync.pending())
            assertFalse(db.items().single().checked)
            db.updateSession(CookSession(recipe.id, 1.0, page = 2))
            blocked(sync, "KITCHEN_IN_USE")
            db.updateSession(null)
            db.enqueueRecipe("Try this soup")
            blocked(sync, "KITCHEN_IN_USE")
            db.finishImport(db.nextImport()!!.id)
            assertThrows(CloudFailure::class.java) { sync.leave(Server(key.copy(owner = "other"))) }
            sync.leave(guest)
            assertEquals(1, leaves)
            assertEquals(2, remote.requests)
        }
    }

    @Test fun secondConflictStopsWithLatestMergeAndPreservesTheDeltaOnReopen() {
        remote.set(CloudRecords.food(food))
        var attempts = 0
        val racing = object : CloudGateway by remote {
            override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
                val item = operations.single().record
                assertEquals(remote.rows.getValue(item.id).tag, item.tag)
                assertEquals(if (attempts == 0) 8 else 5, item.number("quantity")!!.toInt())
                remote.set(CloudRecords.food(food.copy(quantity = (if (++attempts == 1) 7 else 6).toBigDecimal(),
                    note = "Owner $attempts")))
                throw CloudWriteConflict()
            }
        }
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.save(food.copy(quantity = 8.toBigDecimal()))
            assertThrows(CloudWriteConflict::class.java) { sync.sync(racing) }
            assertEquals(2, attempts)
            assertFalse(sync.awaitingReceipt())
            assertEquals(1, sync.pending())
            assertEquals("5 L", db.items().single().amount)
        }
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            assertEquals(1, sync.sync(remote))
            assertEquals("4 L", db.items().single().amount)
            assertEquals("Owner 2", db.items().single().note)
            assertEquals(0, sync.pending())
        }
    }

    @Test fun conflictAfterConfirmedPageReplansOnlyRemainingRowsAndAcceptsNewOwnerFields() {
        val additions = List(215) { Food(name = "Stock $it") }
        var firstPage = emptySet<String>()
        var attempts = 0
        val racing = object : CloudGateway by remote {
            override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
                val ids = operations.map { it.record.id }.toSet()
                when (++attempts) {
                    1 -> firstPage = ids.also { assertEquals(200, it.size) }
                    2 -> {
                        val row = remote.rows.getValue(firstPage.first())
                        remote.set(row.copy(fields = row.fields + ("notes" to "Owner note")))
                        throw CloudWriteConflict()
                    }
                    3 -> {
                        assertTrue(firstPage.intersect(ids).isEmpty())
                        assertEquals(15, ids.size)
                    }
                    else -> error("Too many writes")
                }
                return remote.commit(operations)
            }
        }
        KitchenStore(app, key).use { db ->
            additions.forEach(db::save)
            val sync = CloudSync(db, placement)
            assertEquals(215, sync.sync(racing))
            assertEquals(3, attempts)
            assertEquals(215, remote.rows.size)
            assertEquals(1, db.items().count { it.note == "Owner note" })
            assertEquals(0, sync.pending())
        }
    }

    @Test fun interruptedConflictRefreshKeepsTheOfflineEditAndCannotSendWithAChangedCaller() {
        remote.set(CloudRecords.food(food))
        var attempts = 0
        val racing = object : CloudGateway by remote {
            override fun snapshot(): Map<String, CloudRecord> {
                if (attempts > 0) throw CloudFailure("ACCOUNT_CHANGED")
                return remote.snapshot()
            }
            override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
                attempts++
                throw CloudWriteConflict()
            }
        }
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.save(food.copy(note = "Offline"))
            assertEquals("ACCOUNT_CHANGED", assertThrows(CloudFailure::class.java) { sync.sync(racing) }.code)
            assertEquals(1, attempts)
            assertFalse(sync.awaitingReceipt())
            assertEquals("Offline", db.items().single().note)
            assertEquals(1, sync.pending())
        }
    }

    @Test fun rejectedWriteRetainsOfflineChangeWithoutAnUncertainReceipt() {
        val item = food.asPurchase()
        remote.set(CloudRecords.food(item))
        val denied = object : CloudGateway by remote {
            override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> =
                throw CloudFailure("WRITE_DENIED")
        }
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(denied)
            db.save(db.items().single().copy(checked = true))
            assertEquals("WRITE_DENIED", assertThrows(CloudFailure::class.java) { sync.sync(denied) }.code)
            assertFalse(sync.awaitingReceipt())
            assertEquals(1, sync.pending())
        }
        KitchenStore(app, key).use { db ->
            assertTrue(db.items().single().checked)
            assertEquals(1, CloudSync(db, placement).sync(remote))
            assertEquals(1, remote.requests)
        }
    }

    private val oats = Food(name = "Oats", quantity = 100.toBigDecimal(), unit = "g", expires = date)

    private fun finishOats(amount: Double = 100.0) {
        val breakfast = Recipe(title = "Breakfast", ingredients = listOf(Ingredient("Oats", amount, "g")))
        remote.set(CloudRecords.food(oats))
        remote.set(CloudRecords.recipe(breakfast))
        KitchenStore(app, key).use { db ->
            assertEquals(0, CloudSync(db, placement).sync(remote))
            val preview = db.planner.plan(breakfast.ingredients, db.items(), 1.0)
            db.applyPlan(breakfast, 1.0, preview, true, false, placement)
            if (amount == 100.0) {
                assertTrue(db.items().isEmpty())
                assertEquals(date, db.outcomes().single().expires)
            }
        }
    }

    @Test fun lostCookReplyAndLaterRefillReviewAbsoluteAmountsAfterRestart() {
        finishOats(25.0)
        remote.interrupted = true
        KitchenStore(app, key).use { db ->
            assertThrows(IOException::class.java) { CloudSync(db, placement).sync(remote) }
        }
        remote.interrupted = false
        val recipe = CloudRecords.toRecipe(remote.rows.values.single { it.type == CloudType.Recipe })
        val owner = recipe.copy(notes = "Toast first", updatedAt = recipe.updatedAt + 10)
        remote.set(CloudRecords.recipe(owner))
        remote.set(CloudRecords.food(oats.copy(quantity = 120.toBigDecimal(), note = "Refilled")))
        val review = KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            assertThrows(AmountConflict::class.java) { sync.sync(remote) }
            assertFalse(sync.awaitingReceipt())
            assertEquals(1, remote.requests)
            db.amountReviews().single().also {
                assertEquals("75 g", it.attempted)
                assertEquals("75 g", it.mine.amount)
                assertEquals("120 g", it.theirs.amount)
                assertEquals("Refilled", it.mine.note)
            }
        }
        KitchenStore(app, key).use { db ->
            db.resolveAmount(review, keepMine = false)
            val sync = CloudSync(db, placement)
            assertEquals(0, sync.sync(remote))
            assertEquals(0, sync.pending())
            assertEquals("120 g", db.items().single().amount)
            assertEquals(owner, db.storedRecipe(recipe.id))
            assertTrue(db.readableDatabase.consumedLots().isEmpty())
            assertEquals(1, remote.requests)
        }
    }

    @Test fun lostPlannedCookKeepsMealAndOutcomeAndNeverRepeatsItsStockChange() {
        val breakfast = Recipe(title = "Porridge", ingredients = listOf(
            Ingredient("Oats", 100.0, "g"), Ingredient("Milk", 1.0, "L")))
        val meal = PlannedMeal(breakfast.id, date)
        listOf(CloudRecords.recipe(breakfast), CloudRecords.meal(meal), CloudRecords.food(oats),
            CloudRecords.food(food)).forEach(remote::set)
        val original = KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            val baseline = db.readableDatabase.cloudBaseline()
            db.updateSession(CookSession(breakfast.id, 1.0, mealId = meal.id))
            val preview = db.planner.plan(breakfast.ingredients, db.items(), 1.0)
            db.applyPlan(breakfast, 1.0, preview, true, false, placement)
            assertEquals("9 L", db.items().single().amount)
            remote.interrupted = true
            assertThrows(IOException::class.java) { sync.sync(remote) }
            db.save(db.items().single().copy(quantity = 8.toBigDecimal()))
            baseline
        }
        remote.interrupted = false
        remote.set(CloudRecords.food(food.copy(quantity = 7.toBigDecimal())))
        val cooked = CloudRecords.toMeal(remote.rows.getValue(meal.id))
        val whenCooked = requireNotNull(cooked.cookedAt)
        val outcome = remote.rows.values.single { it.type == CloudType.PantryOutcome }
        val dish = remote.rows.getValue(breakfast.id)
        assertEquals(whenCooked, dish.fields["lastCookedAt"])
        assertFalse(oats.id in remote.rows)
        val valid = remote.rows.toMap()
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            fun reject(change: () -> Unit) {
                change()
                assertEquals("UNCONFIRMED_WRITE", assertThrows(CloudFailure::class.java) { sync.sync(remote) }.code)
                assertEquals(original, db.readableDatabase.cloudBaseline())
                assertTrue(sync.awaitingReceipt())
                assertEquals(setOf(food.id, oats.id), db.readableDatabase.consumedLots())
                assertTrue(db.amountReviews().isEmpty())
                assertEquals(1, remote.requests)
                remote.rows.clear()
                remote.rows.putAll(valid)
            }
            reject { remote.set(CloudRecords.meal(cooked.copy(cookedAt = null))) }
            reject { remote.set(CloudRecords.meal(cooked.copy(recipeId = newId()))) }
            reject { remote.set(CloudRecords.meal(cooked.copy(createdAt = meal.createdAt + 10))) }
            reject { remote.set(dish.copy(fields = dish.fields + ("lastCookedAt" to whenCooked + 1))) }
            reject { remote.set(dish.copy(fields = dish.fields + ("title" to "New recipe"))) }
            reject { remote.rows.remove(outcome.id) }
            reject { remote.set(outcome.copy(fields = outcome.fields + ("outcomeRaw" to "wasted"))) }
            reject { remote.set(CloudRecords.food(oats.copy(quantity = 300.toBigDecimal()))) }
            remote.set(CloudRecords.meal(cooked.copy(note = "Shared", updatedAt = whenCooked + 1)))
            assertThrows(AmountConflict::class.java) { sync.sync(remote) }
            assertFalse(sync.awaitingReceipt())
            assertEquals(setOf(food.id), db.readableDatabase.consumedLots())
            assertFalse(oats.id in db.readableDatabase.cloudBaseline())
            assertEquals(outcome, db.readableDatabase.cloudBaseline()[outcome.id])
        }
        KitchenStore(app, key).use { db ->
            val review = db.amountReviews().single()
            assertEquals("9 L", review.attempted)
            assertEquals("8 L", review.mine.amount)
            assertEquals("7 L", review.theirs.amount)
            db.resolveAmount(review, keepMine = true)
            val sync = CloudSync(db, placement)
            assertEquals(1, sync.sync(remote))
            assertEquals(0, sync.sync(remote))
            assertEquals(2, remote.requests)
            assertEquals("8 L", CloudRecords.toFood(remote.rows.getValue(food.id)).amount)
            assertEquals(whenCooked, db.meals().single().cookedAt)
            assertEquals("Shared", db.meals().single().note)
            assertEquals(dish, remote.rows.getValue(breakfast.id))
            assertEquals(outcome, remote.rows.getValue(db.outcomes().single().id))
            assertNull(db.cookSession())
            assertTrue(db.readableDatabase.consumedLots().isEmpty())
        }
    }

    @Test fun lostOfflineCookWithNewRecipeAndGroceryRequiresMatchingCreations() {
        val breakfast = Recipe(title = "Porridge", ingredients = listOf(
            Ingredient("Oats", 30.0, "g"), Ingredient("Bananas", 1.0, "each")))
        val meal = PlannedMeal(breakfast.id, date)
        remote.set(CloudRecords.food(oats))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.saveRecipe(breakfast)
            db.saveMeal(meal)
            db.updateSession(CookSession(breakfast.id, 1.0, mealId = meal.id))
            val preview = db.planner.plan(breakfast.ingredients, db.items(), 1.0)
            assertEquals(1, db.applyPlan(breakfast, 1.0, preview, true, true, placement))
            remote.interrupted = true
            assertThrows(IOException::class.java) { sync.sync(remote) }
        }
        remote.interrupted = false
        remote.set(CloudRecords.food(oats.copy(quantity = 40.toBigDecimal())))
        val valid = remote.rows.toMap()
        val grocery = valid.values.single { it.type == CloudType.ShoppingItem }
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            for (id in listOf(breakfast.id, meal.id, grocery.id)) {
                remote.rows.remove(id)
                assertEquals("UNCONFIRMED_WRITE", assertThrows(CloudFailure::class.java) { sync.sync(remote) }.code)
                assertTrue(sync.awaitingReceipt())
                assertEquals(setOf(oats.id), db.readableDatabase.cloudBaseline().keys)
                remote.rows[id] = valid.getValue(id)
            }
            remote.set(grocery.copy(fields = grocery.fields + ("checked" to 1L)))
            assertEquals("UNCONFIRMED_WRITE", assertThrows(CloudFailure::class.java) { sync.sync(remote) }.code)
            assertTrue(sync.awaitingReceipt())
            remote.rows[grocery.id] = grocery
            assertThrows(AmountConflict::class.java) { sync.sync(remote) }
            assertFalse(sync.awaitingReceipt())
            db.resolveAmount(db.amountReviews().single(), keepMine = false)
            assertEquals(0, sync.sync(remote))
            assertEquals(1, remote.requests)
            assertEquals(0, sync.pending())
            assertEquals("40 g", db.items().single { !it.shopping }.amount)
            assertEquals(grocery.id, db.items().single { it.shopping }.id)
            assertEquals(meal.id, db.meals().single().id)
            assertNotNull(db.meals().single().cookedAt)
            assertEquals(breakfast.id, db.recipes().single().id)
        }
    }

    @Test fun unrelatedNewGroceryOnTheSamePageIsNotACookingReceipt() {
        finishOats(25.0)
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            val original = db.readableDatabase.cloudBaseline()
            db.save(Food(name = "Tea", shopping = true))
            remote.interrupted = true
            assertThrows(IOException::class.java) { sync.sync(remote) }
            remote.interrupted = false
            remote.set(CloudRecords.food(oats.copy(quantity = 50.toBigDecimal())))
            assertEquals("UNCONFIRMED_WRITE", assertThrows(CloudFailure::class.java) { sync.sync(remote) }.code)
            assertEquals(original, db.readableDatabase.cloudBaseline())
            assertTrue(sync.awaitingReceipt())
            assertTrue(db.amountReviews().isEmpty())
            assertEquals(1, remote.requests)
        }
    }

    @Test fun emptyOfflineLotPreservesRemoteRefillAndItsDateAfterLostReply() {
        finishOats()
        val refill = oats.copy(quantity = "350.125".toBigDecimal(), expires = date.plusDays(18),
            place = Place.Freezer, note = "Family pack")
        remote.set(CloudRecords.food(refill))
        remote.interrupted = true
        val gateway = object : CloudGateway by remote {
            override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
                val stock = operations.single { it.record.id == oats.id }
                assertEquals("update", stock.kind)
                assertEquals(setOf("quantity"), stock.keys)
                return remote.commit(operations)
            }
        }
        val expected = refill.copy(quantity = "250.125".toBigDecimal())
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            assertThrows(IOException::class.java) { sync.sync(gateway) }
            assertTrue(sync.awaitingReceipt())
            assertEquals(expected, db.items().single())
        }
        remote.interrupted = false
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            assertEquals(0, sync.sync(remote))
            assertEquals(1, remote.requests)
            assertEquals(0, sync.pending())
            assertEquals(expected, db.items().single())
            assertEquals(date, db.outcomes().single().expires)
            assertEquals(1, remote.rows.values.count { it.type == CloudType.PantryOutcome })
            assertTrue(db.readableDatabase.consumedLots().isEmpty())
        }
    }

    @Test fun refillRacingTaggedDeleteBecomesADeductionOnRetry() {
        finishOats()
        var attempts = 0
        val gateway = object : CloudGateway by remote {
            override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
                val stock = operations.single { it.record.id == oats.id }
                assertEquals(remote.rows.getValue(oats.id).tag, stock.record.tag)
                if (++attempts == 1) {
                    assertEquals("delete", stock.kind)
                    remote.set(CloudRecords.food(oats.copy(quantity = 350.toBigDecimal())))
                    throw CloudWriteConflict()
                }
                assertEquals("update", stock.kind)
                return remote.commit(operations)
            }
        }
        KitchenStore(app, key).use { db ->
            assertEquals(3, CloudSync(db, placement).sync(gateway))
            assertEquals(2, attempts)
            assertEquals("250 g", db.items().single().amount)
            assertEquals(250.0, remote.rows.getValue(oats.id).fields["quantity"])
        }
    }

    @Test fun anotherRefillAfterRejectedUpdateOnlySubtractsTheOriginalLotOnce() {
        finishOats()
        remote.set(CloudRecords.food(oats.copy(quantity = 350.toBigDecimal())))
        val denied = object : CloudGateway by remote {
            override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> =
                throw CloudFailure("WRITE_DENIED")
        }
        KitchenStore(app, key).use { db ->
            assertEquals("WRITE_DENIED", assertThrows(CloudFailure::class.java) {
                CloudSync(db, placement).sync(denied)
            }.code)
            assertEquals("250 g", db.items().single().amount)
            assertEquals(setOf(oats.id), db.readableDatabase.consumedLots())
        }
        remote.set(CloudRecords.food(oats.copy(quantity = 400.toBigDecimal())))
        KitchenStore(app, key).use { db ->
            assertEquals(3, CloudSync(db, placement).sync(remote))
            assertEquals("300 g", db.items().single().amount)
        }
    }

    @Test fun rejectedDeductionCannotOverwriteAReplacementMeasuredInKilograms() {
        finishOats()
        remote.set(CloudRecords.food(oats.copy(quantity = 350.toBigDecimal())))
        val replacement = oats.copy(quantity = 2.toBigDecimal(), unit = "kg", note = "Bulk")
        var attempts = 0
        val gateway = object : CloudGateway by remote {
            override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
                if (++attempts == 1) {
                    val stock = operations.single { it.record.id == oats.id }
                    assertEquals(250.0, stock.record.fields["quantity"])
                    remote.set(CloudRecords.food(replacement))
                    throw CloudWriteConflict()
                }
                assertTrue(operations.none { it.record.id == oats.id })
                return remote.commit(operations)
            }
        }
        KitchenStore(app, key).use { db ->
            assertEquals(2, CloudSync(db, placement).sync(gateway))
            assertEquals(2, attempts)
            assertEquals(replacement, db.items().single())
            assertTrue(db.readableDatabase.consumedLots().isEmpty())
        }
    }

    @Test fun deliberateDeletionSupersedesTheRejectedRefillDeduction() {
        finishOats()
        remote.set(CloudRecords.food(oats.copy(quantity = 350.toBigDecimal())))
        val denied = object : CloudGateway by remote {
            override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> =
                throw CloudFailure("WRITE_DENIED")
        }
        KitchenStore(app, key).use { db ->
            assertThrows(CloudFailure::class.java) { CloudSync(db, placement).sync(denied) }
            db.deleteFood(listOf(db.items().single()))
        }
        remote.set(CloudRecords.food(oats.copy(quantity = 400.toBigDecimal())))
        KitchenStore(app, key).use { db ->
            assertEquals(3, CloudSync(db, placement).sync(remote))
            assertFalse(remote.rows.containsKey(oats.id))
        }
    }

    @Test fun partialDeductionKeepsNewMeasurementAndMergesAnIndependentNote() {
        finishOats(50.0)
        val replacement = oats.copy(quantity = 2.toBigDecimal(), unit = "kg")
        remote.set(CloudRecords.food(replacement))
        KitchenStore(app, key).use { db ->
            db.save(db.items().single().copy(note = "Breakfast"))
            assertEquals(2, CloudSync(db, placement).sync(remote))
            assertEquals(replacement.copy(note = "Breakfast"), db.items().single())
            assertTrue(db.readableDatabase.consumedLots().isEmpty())
        }
    }

    @Test fun explicitRemovalAfterPartialCookStillDeletesARemotelyEditedLot() {
        finishOats(50.0)
        KitchenStore(app, key).use { db ->
            db.deleteFood(listOf(db.items().single()))
            remote.set(CloudRecords.food(oats.copy(quantity = 350.toBigDecimal())))
            assertEquals(2, CloudSync(db, placement).sync(remote))
            assertFalse(remote.rows.containsKey(oats.id))
        }
    }

    @Test fun consumedLotNeverSubtractsFromAReplacementOrAnIncompatibleUnit() {
        val original = CloudRecords.food(oats)
        for (change in listOf(oats.copy(name = "Oil"), oats.copy(unit = "kg"),
            oats.copy(createdAt = oats.createdAt + 1))) {
            val replacement = CloudRecords.food(change.copy(quantity = 2.toBigDecimal()))
            assertEquals(replacement, CloudMerge.reconcile(original, null, replacement, consumed = true))
            assertNull(CloudMerge.reconcile(original, null, replacement))
        }
        assertNull(CloudMerge.reconcile(original, null, null, consumed = true))
        assertNull(CloudMerge.reconcile(original, null, CloudRecords.food(oats.copy(quantity = 20.toBigDecimal())),
            consumed = true))
    }

    @Test fun cookAndRestockAreAtomicAcrossReopenAtAPageBoundary() {
        val shopping = Food(name = "Jam", shopping = true, checked = true)
        val breakfast = Recipe(title = "Breakfast", ingredients = listOf(
            Ingredient("Oats", 100.0, "g"), Ingredient("Peaches", 2.0, "each")))
        val meal = PlannedMeal(breakfast.id, date)
        remote.set(CloudRecords.food(oats))
        remote.set(CloudRecords.food(shopping))
        remote.set(CloudRecords.recipe(breakfast))
        remote.set(CloudRecords.meal(meal))
        val group: Set<String>
        val refill: String
        KitchenStore(app, key).use { db ->
            CloudSync(db, placement).sync(remote)
            db.putAway()
            refill = db.items().single { it.name == "Jam" }.id
            db.updateSession(CookSession(breakfast.id, 1.0, mealId = meal.id))
            val preview = db.planner.plan(breakfast.ingredients, db.items(), 1.0)
            assertEquals(1, db.applyPlan(breakfast, 1.0, preview, true, true, placement))
            group = setOf(oats.id, breakfast.id, meal.id, db.outcomes().single().id, db.items().single { it.shopping }.id)
            repeat(401) { db.save(Food(name = "Extra $it")) }
        }
        val pages = mutableListOf<Set<String>>()
        KitchenStore(app, key).use { db ->
            val gateway = object : CloudGateway by remote {
                override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
                    pages.add(operations.map { it.record.id }.toSet())
                    return remote.commit(operations)
                }
            }
            val sync = CloudSync(db, placement)
            assertEquals(408, sync.sync(gateway))
            assertTrue(pages.all { it.size <= SYNC_BATCH_LIMIT })
            assertEquals(3, pages.size)
            assertEquals(1, pages.count { it.containsAll(group) })
            assertEquals(1, pages.count { it.containsAll(setOf(shopping.id, refill)) })
            assertEquals(0, sync.pending())
            assertTrue(db.meals().single().cookedAt != null)
            assertFalse(remote.rows.containsKey(oats.id))
            assertFalse(remote.rows.containsKey(shopping.id))
            assertEquals(0, sync.sync(gateway))
        }
    }

    @Test fun longPlanSendsRecipeFirstAndDeletesItLastWithRestartAfterLostReceipt() {
        val meals = List(406) { PlannedMeal(recipe.id, date.plusDays(it.toLong())) }
        val pages = mutableListOf<List<CloudOperation>>()
        val gateway = object : CloudGateway by remote {
            override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
                pages.add(operations)
                assertTrue(operations.size <= SYNC_BATCH_LIMIT)
                val result = remote.commit(operations)
                // At every committed boundary, any visible meal has its recipe.
                for (row in result.values.filter { it.type == CloudType.PlannedMeal })
                    assertEquals(CloudType.Recipe, result[row.string("recipeUUID")]?.type)
                if (pages.size == 2 || pages.size == 4) throw IOException("Lost receipt")
                return result
            }
        }
        KitchenStore(app, key).use { db ->
            db.saveRecipe(recipe)
            meals.forEach(db::saveMeal)
            val sync = CloudSync(db, placement)
            assertThrows(IOException::class.java) { sync.sync(gateway) }
            assertTrue(sync.awaitingReceipt())
            assertTrue(pages.first().any { it.record.id == recipe.id })
            assertEquals(400, remote.rows.size)
        }
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            assertEquals(7, sync.sync(gateway))
            assertEquals(407, remote.rows.size)
            assertEquals(0, sync.pending())
            db.deleteRecipe(db.recipes().single())
            assertThrows(IOException::class.java) { sync.sync(gateway) }
            assertTrue(sync.awaitingReceipt())
            assertTrue(recipe.id in remote.rows)
            assertEquals(207, remote.rows.size)
        }
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            assertEquals(207, sync.sync(gateway))
            assertTrue(pages.last().any { it.record.id == recipe.id })
            assertTrue(remote.rows.isEmpty())
            assertFalse(sync.awaitingReceipt())
            assertEquals(0, sync.pending())
            assertEquals(0, sync.sync(gateway))
        }
        assertEquals(listOf(200, 200, 7, 200, 200, 7), pages.map { it.size })
        assertTrue(pages.flatten().groupBy { it.record.id }.values.all { ops ->
            ops.map { it.kind } == listOf("create", "delete")
        })
    }

    @Test fun largePlanPreservesTheCookAndItsStockAndOutcomeOnTheSamePage() {
        val flour = Food(name = "AP flour", quantity = 1.5.toBigDecimal(), unit = "cups", expires = date)
        val first = PlannedMeal(recipe.id, date)
        remote.set(CloudRecords.food(flour))
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            sync.sync(remote)
            db.saveRecipe(recipe)
            db.saveMeal(first)
            repeat(220) { db.saveMeal(PlannedMeal(recipe.id, date.plusDays(it + 1L))) }
            db.updateSession(CookSession(recipe.id, 1.0, mealId = first.id))
            val preview = db.planner.plan(recipe.ingredients, db.items(), 1.0)
            db.applyPlan(recipe, 1.0, preview, true, true, placement)
            val action = setOf(first.id, recipe.id, flour.id, db.outcomes().single().id) + db.items().map { it.id }
            val pages = mutableListOf<Set<String>>()
            val gateway = object : CloudGateway by remote {
                override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
                    pages.add(operations.map { it.record.id }.toSet())
                    return remote.commit(operations)
                }
            }
            sync.sync(gateway)
            assertEquals(2, pages.size)
            assertTrue(pages.first().containsAll(action))
            assertTrue(pages.last().intersect(action).isEmpty())
            assertEquals(0, sync.pending())
        }
    }

    @Test fun byteLimitedPlanKeepsTwoRecipesAheadOfOneSharedActionAndReversesForRemoval() {
        val parents = listOf(recipe, recipe.copy(id = newId(), title = "Second")).map(CloudRecords::recipe)
        val children = parents.map { CloudRecords.meal(PlannedMeal(it.id, date)) }
        KitchenStore(app, key).use { db ->
            val sql = db.writableDatabase
            sql.transaction { db.linkEdits(children.map { it.id }) }
            fun plan(rows: List<CloudRecord>, deleting: Boolean) = sql.syncBatches(
                rows, if (deleting) rows.associateBy { it.id } else emptyMap(), 10, { it }, { deleting }
            ) { 4 }.pages
            assertEquals(listOf(parents, children), plan(children + parents, false))
            assertEquals(listOf(children, parents), plan(parents + children, true))
        }
    }

    @Test fun oversizedAtomicGroupIsRejectedBeforeWritingAnyPage() {
        KitchenStore(app, key).use { db ->
            repeat(202) { db.save(Food(name = "Independent $it")) }
            db.saveRecipe(recipe)
            repeat(200) { db.saveMeal(PlannedMeal(recipe.id, date.plusDays(it.toLong()))) }
            db.writableDatabase.transaction {
                db.linkEdits(listOf(recipe.id) + db.meals().map { it.id })
            }
            val sync = CloudSync(db, placement)
            assertEquals("BATCH_TOO_LARGE", assertThrows(CloudFailure::class.java) { sync.sync(remote) }.code)
            assertEquals(0, remote.requests)
            assertFalse(sync.awaitingReceipt())
            assertEquals(403, sync.pending())
        }
    }

    @Test fun oldQueueSurvivesSchemaUpgradeAndRejectsAConflictOnLaterPage() {
        val original = List(215) { Food(name = "Row $it") }
        KitchenStore(app, key).use { db ->
            original.forEach(db::save)
            db.writableDatabase.execSQL("DROP TABLE sync_groups")
            db.writableDatabase.version = 15
        }
        KitchenStore(app, key).use { db ->
            assertEquals(17, db.readableDatabase.version)
            assertEquals(original.toSet(), db.items().toSet())
            var attempts = 0
            val gateway = object : CloudGateway by remote {
                override fun commit(operations: List<CloudOperation>): Map<String, CloudRecord> {
                    if (++attempts == 2) throw CloudFailure("CONFLICT")
                    return remote.commit(operations)
                }
            }
            val sync = CloudSync(db, placement)
            assertEquals("CONFLICT", assertThrows(CloudFailure::class.java) { sync.sync(gateway) }.code)
            assertEquals(15, sync.pending())
            assertFalse(sync.awaitingReceipt())
            val first = remote.rows.values.first()
            remote.set(first.copy(fields = first.fields + ("notes" to "Updated by owner")))
        }
        KitchenStore(app, key).use { db ->
            val sync = CloudSync(db, placement)
            assertEquals(15, sync.sync(remote))
            assertEquals(0, sync.pending())
            assertEquals(1, db.items().count { it.note == "Updated by owner" })
            assertEquals(215, remote.rows.size)
        }
    }

    @Test fun repeatedPhotosUseOneUploadSlotAndLargePhotosStartANewPage() {
        val records = List(3) { CloudRecords.food(Food(name = "Photo $it")) }
        KitchenStore(app, key).use { db ->
            val batches = db.readableDatabase.syncBatches(records, emptyMap(), 10000, { it }, { false },
                photo = { (if (it === records.last()) "second" else "first") to 12_000_000L }) { 100 }
            assertEquals(listOf(records.take(2), records.takeLast(1)), batches.pages)
        }
    }

    @Test fun upgradeOfCleanHouseholdAllowsIndependentLaterStockChanges() {
        repeat(201) { remote.set(CloudRecords.food(Food(name = "Stock $it"))) }
        KitchenStore(app, key).use { db ->
            CloudSync(db, placement).sync(remote)
            db.writableDatabase.execSQL("DROP TABLE sync_groups")
            db.writableDatabase.version = 15
        }
        KitchenStore(app, key).use { db ->
            db.items().forEach { db.save(it.copy(quantity = 2.toBigDecimal())) }
            assertEquals(201, CloudSync(db, placement).sync(remote))
            assertEquals(2, remote.requests)
            assertTrue(remote.rows.values.all { it.number("quantity") == 2.0 })
        }
    }

    @Test fun personalReturnPreservesDuplicateOpenRowsAndDoesNotSendOfflineChanges() {
        val personal = key.personalKey()
        val source = Server(personal)
        val tea = Food(name = "Tea", shopping = true)
        val second = tea.copy(id = newId(), quantity = 3.toBigDecimal())
        source.set(CloudRecords.food(tea))
        KitchenStore(app, personal).use { db ->
            val sync = CloudSync(db, placement)
            assertThrows(CloudFailure::class.java) { sync.restorePersonal(remote) }
            assertTrue(sync.restorePersonal(source))
            assertNotNull(sync.lastConfirmed())
            source.set(CloudRecords.food(second))
            assertTrue(sync.restorePersonal(source))
            assertEquals(setOf(tea.id, second.id), db.items().map { it.id }.toSet())
            assertEquals(0, sync.pending())
            db.save(tea.copy(note = "Offline edit"))
            source.rows.remove(tea.id)
            db.writableDatabase.execSQL("UPDATE cloud_status SET confirmed=42")
            assertFalse(sync.restorePersonal(source))
            assertEquals(42L, sync.lastConfirmed())
            assertEquals(0, source.requests)
            assertEquals(1, sync.pending())
            assertEquals("Offline edit", db.items().single { it.id == tea.id }.note)
        }
        KitchenStore(app, key).use { db ->
            assertThrows(CloudFailure::class.java) { CloudSync(db, placement).restorePersonal(remote) }
        }
    }

    @Test fun personalReturnCannotResolveOrReplayAnUnconfirmedWriteWhenTheDiffIsEmpty() {
        val personal = key.personalKey()
        val source = Server(personal)
        source.set(CloudRecords.food(food))
        KitchenStore(app, personal).use { db ->
            val sync = CloudSync(db, placement)
            sync.restorePersonal(source)
            source.interrupted = true
            db.save(food.copy(note = "Sent"))
            assertThrows(IOException::class.java) { sync.sync(source) }
            db.save(food)
        }
        KitchenStore(app, personal).use { db ->
            val sync = CloudSync(db, placement)
            assertEquals(0, sync.pending())
            assertTrue(sync.awaitingReceipt())
            assertFalse(sync.restorePersonal(source))
            assertEquals(1, source.requests)
            assertTrue(sync.awaitingReceipt())
            assertEquals(food.note, db.items().single().note)
            source.interrupted = false
            assertEquals(1, sync.sync(source))
            assertFalse(sync.awaitingReceipt())
            assertEquals(food.note, source.rows.getValue(food.id).string("notes"))
        }
    }

    @Test fun incompletePersonalDownloadLeavesExistingSnapshotAndBaselineUntouched() {
        val personal = key.personalKey()
        val source = Server(personal)
        source.set(CloudRecords.food(food))
        KitchenStore(app, personal).use { db ->
            val sync = CloudSync(db, placement)
            assertTrue(sync.restorePersonal(source))
            source.rows.clear()
            source.set(CloudRecords.recipe(recipe.copy(photo = "a".repeat(64))))
            assertThrows(CloudFailure::class.java) { sync.restorePersonal(source) }
            assertEquals(food.id, db.items().single().id)
            assertTrue(db.recipes().isEmpty())
            assertEquals(0, sync.pending())
            assertEquals(0, source.requests)
        }
    }
}
