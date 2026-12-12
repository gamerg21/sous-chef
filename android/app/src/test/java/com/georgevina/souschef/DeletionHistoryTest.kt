package com.georgevina.souschef

import android.app.Application
import android.database.SQLException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeletionHistoryTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val recipe = Recipe(title = "Pesto pasta", favorited = true, notes = "Family",
        ingredients = listOf(Ingredient("Basil", 20.0, "g")), steps = listOf(RecipeStep("Blend")))
    private val day = LocalDate.of(2030, 7, 1)
    private val lunch = PlannedMeal(recipe.id, day, MealSlot.Lunch, 3, note = "Packed", cookedAt = 1234L)
    private val dinner = PlannedMeal(recipe.id, day.plusDays(1))
    private fun KitchenStore.undo() = deletions.undo(this, requireNotNull(deletions.latest))

    @Test fun recipeUndoRestoresItsMealsPhotoAndCommunityLinkWithoutRestartingCooking() {
        val bytes = byteArrayOf(1, 2, 3)
        KitchenStore(app).use { db ->
            val saved = recipe.copy(photo = db.photos.stage(bytes))
            db.photos.attach(saved.photo)
            db.saveRecipe(saved)
            db.writableDatabase.execSQL("INSERT INTO community_links(origin,remote,revision,recipe) VALUES('server','42',8,?)", arrayOf(saved.id))
            db.saveMeal(lunch)
            db.saveMeal(dinner)
            val other = dinner.copy(id = newId(), recipeId = newId())
            db.saveMeal(other)
            db.updateSession(CookSession(saved.id, 1.0, mealId = dinner.id))
            db.deleteRecipe(saved)
            assertTrue(db.recipes().isEmpty())
            assertEquals(listOf(other), db.meals())
            assertTrue(db.communityLinks().isEmpty())
            assertEquals("Pesto pasta", db.deletions.latest?.name)
            db.photos.prune(db.items(), db.recipes(), retained = db.deletions.photos())
            db.undo()
            assertEquals(saved, db.recipes().single())
            assertEquals(setOf(lunch, dinner, other), db.meals().toSet())
            assertEquals(saved.id, db.communityLinks()["server" to "42"])
            assertArrayEquals(bytes, db.photos.read(saved.photo!!))
            assertNull(db.cookSession())
            assertNull(db.deletions.latest)
        }
        KitchenStore(app).use { db ->
            assertEquals(recipe.id, db.recipes().single().id)
            assertEquals(3, db.meals().size)
        }
    }

    @Test fun skipRestoredIdsAndNeverOverwriteNewerRowsOrPublication() {
        KitchenStore(app).use { db ->
            db.saveRecipe(recipe)
            db.saveMeal(lunch)
            db.saveMeal(dinner)
            db.writableDatabase.execSQL("INSERT INTO community_links(origin,remote,revision,recipe) VALUES('server','42',8,?)", arrayOf(recipe.id))
            db.deleteRecipe(recipe)
            val newer = recipe.copy(id = newId(), title = "Fresh copy")
            db.saveRecipe(newer)
            db.writableDatabase.execSQL("INSERT INTO community_links(origin,remote,revision,recipe) VALUES('server','42',9,?)", arrayOf(newer.id))
            val edited = lunch.copy(note = "Changed elsewhere")
            db.saveMeal(edited)
            db.undo()
            assertEquals(listOf(edited, dinner), db.meals())
            assertEquals(newer.id, db.communityLinks()["server" to "42"])
            val items = listOf(Food(name = "Bread", shopping = true), Food(name = "Salt", shopping = true, checked = true))
            items.forEach(db::save)
            db.deleteFood(items, "the shopping list")
            assertEquals("the shopping list", db.deletions.latest?.name)
            val changed = items.first().copy(note = "Newer")
            db.save(changed)
            db.undo()
            assertEquals(setOf(changed, items.last()), db.items().toSet())
        }
    }

    @Test fun deletionAndRestoreRollbackAsOneAndTheSameNoticeCanRetry() {
        KitchenStore(app).use { db ->
            db.saveRecipe(recipe)
            db.saveMeal(lunch)
            db.saveMeal(dinner)
            assertThrows(SQLException::class.java) { db.deleteMeal(lunch.copy(note = "stale")) }
            db.writableDatabase.execSQL("""CREATE TRIGGER reject_delete BEFORE DELETE ON recipes
                BEGIN SELECT RAISE(ABORT,'stop'); END""")
            assertThrows(SQLException::class.java) { db.deleteRecipe(recipe) }
            assertEquals(listOf(lunch, dinner), db.meals())
            assertNull(db.deletions.latest)
            db.writableDatabase.execSQL("DROP TRIGGER reject_delete")
            db.deleteRecipe(recipe)
            val notice = db.deletions.latest
            db.writableDatabase.execSQL("""CREATE TRIGGER reject_insert BEFORE INSERT ON meals
                BEGIN SELECT RAISE(ABORT,'stop'); END""")
            assertThrows(SQLException::class.java) { db.undo() }
            assertTrue(db.recipes().isEmpty())
            assertTrue(db.meals().isEmpty())
            assertEquals(notice, db.deletions.latest)
            db.writableDatabase.execSQL("DROP TRIGGER reject_insert")
            db.undo()
            assertEquals(recipe, db.recipes().single())
            assertEquals(listOf(lunch, dinner), db.meals())
        }
    }

    @Test fun mealUndoPreservesExistingUnresolvedPlansButNeverRecreatesNewOrphans() {
        KitchenStore(app).use { db ->
            db.saveMeal(lunch)
            db.deleteMeal(lunch)
            db.undo()
            assertEquals(lunch, db.meals().single())
            db.saveRecipe(recipe)
            db.deleteMeal(lunch)
            db.removeRecipe(recipe.id)
            db.undo()
            assertTrue(db.meals().isEmpty())
        }
    }

    @Test fun historyFollowsUserDeletesOnlyAndCannotCrossKitchenBoundaries() {
        val key = HouseholdKey("a", "a", "SousChefAndroidTest", false, "development")
        KitchenStore(app).use { db ->
            val food = Food(name = "Cereal", foodFactsJSON = """{"abc":true}""",
                nutritionJSON = """{"proteinG":1}""", expires = day, quantity = "2.00".toBigDecimal())
            db.save(food)
            db.saveRecipe(recipe)
            db.saveMeal(lunch)
            db.deleteFood(listOf(food))
            val first = requireNotNull(db.deletions.latest)
            db.deleteMeal(lunch)
            db.deletions.undo(db, first)
            assertTrue(db.items().isEmpty())
            assertTrue(db.meals().isEmpty())
            db.undo()
            assertEquals(listOf(lunch), db.meals())
            val grocery = Food(name = "Apples", shopping = true, checked = true)
            db.save(grocery)
            db.putAway()
            assertEquals(first, db.deletions.latest)
            KitchenStore(app, key).use { other ->
                assertThrows(IllegalArgumentException::class.java) { db.deletions.undo(other, first) }
                assertTrue(other.items().isEmpty())
            }
            db.undo()
            assertEquals(food, db.items().single { it.id == food.id })
            assertNull(db.deletions.latest)
            db.deleteFood(listOf(food))
        }
        KitchenStore(app).use { assertNull(it.deletions.latest) }
    }
}
