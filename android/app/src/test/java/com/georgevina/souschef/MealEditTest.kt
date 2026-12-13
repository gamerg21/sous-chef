package com.georgevina.souschef

import android.app.Application
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MealEditTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val recipe = Recipe(title = "Stew", servings = 2)
    private val planned = PlannedMeal(recipe.id, LocalDate.now(), servings = 2, note = "Mild")
    private val stock = Food(name = "Lentils")

    @Test fun noteAndCookedDateSurviveIndependentChangesAndRepeatedMarking() {
        KitchenStore(app).use { db ->
            db.saveRecipe(recipe)
            db.save(stock)
            val live = planned.copy(cookedAt = 200L, slot = MealSlot.Lunch)
            db.saveMeal(live)
            val saved = db.saveReviewedMeal("local", planned, planned.copy(note = "Spicy", cookedAt = 400L))
            assertEquals(live.copy(note = "Spicy", updatedAt = saved.updatedAt), saved)
            assertEquals(saved, db.saveReviewedMeal("local", planned, planned.copy(cookedAt = 500L)))
            assertEquals(listOf(stock), db.items())
            val fields = CloudMerge.changes(mapOf(live.id to CloudRecords.meal(live)),
                mapOf(live.id to CloudRecords.meal(saved))).single().keys
            assertTrue("note" in fields && fields.all { it == "note" || it == "updatedAt" })
        }
    }

    @Test fun separateMovesNeedReviewAndApprovalOnlyAppliesToTheDisplayedChange() {
        KitchenStore(app).use { db ->
            db.saveRecipe(recipe)
            val remote = planned.copy(slot = MealSlot.Snack, note = "Reserve two")
            db.saveMeal(remote)
            val draft = planned.copy(day = planned.day.plusDays(2), servings = 5)
            assertTrue(assertThrows(MealChanged::class.java) {
                db.saveReviewedMeal("local", planned, draft)
            }.reviewable)
            assertEquals(remote, db.meals().single())
            val second = remote.copy(cookedAt = 330L)
            db.saveMeal(second)
            assertTrue(assertThrows(MealChanged::class.java) {
                db.saveReviewedMeal("local", planned, draft, MealDecision(remote, true))
            }.reviewable)
            assertEquals(second, db.meals().single())
            val kept = db.saveReviewedMeal("local", planned, draft, MealDecision(second, false))
            assertEquals(second.copy(servings = 5, updatedAt = kept.updatedAt), kept)
            val moved = db.saveReviewedMeal("local", planned, draft, MealDecision(kept, true))
            assertEquals(draft.copy(note = second.note, cookedAt = second.cookedAt, updatedAt = moved.updatedAt), moved)
        }
    }

    @Test fun deletedReassignedAndCrossKitchenMealsCannotBeRestoredByAnOldDraft() {
        KitchenStore(app).use { db ->
            db.saveRecipe(recipe)
            val draft = planned.copy(servings = 4)
            assertThrows(MealChanged::class.java) { db.saveReviewedMeal("local", planned, draft) }
            assertThrows(MealChanged::class.java) { db.saveReviewedMeal("elsewhere", null, planned) }
            assertTrue(db.meals().isEmpty())
            db.saveMeal(planned)
            assertThrows(MealChanged::class.java) { db.saveReviewedMeal("local", null, draft) }
            assertThrows(MealChanged::class.java) { db.saveReviewedMeal("local", planned.copy(id = newId()), draft) }
            val other = recipe.copy(id = newId())
            db.saveRecipe(other)
            db.saveMeal(planned.copy(recipeId = other.id))
            assertThrows(MealChanged::class.java) { db.saveReviewedMeal("local", planned, draft) }
            assertThrows(MealChanged::class.java) { db.deleteMeal(planned) }
            assertEquals(other.id, db.meals().single().recipeId)
            db.removeRecipe(recipe.id)
            assertThrows(MealChanged::class.java) { db.saveReviewedMeal("local", null, planned.copy(id = newId())) }
            assertEquals(other.id, db.meals().single().recipeId)
        }
    }

    @Test fun existingMealWithoutRecipeCanBeMovedAndMarkedButNeverRecreated() {
        KitchenStore(app).use { db ->
            db.saveMeal(planned)
            val draft = planned.copy(slot = MealSlot.Lunch, cookedAt = 45L)
            assertThrows(MealChanged::class.java) { db.saveReviewedMeal("local", planned, draft) }
            val saved = db.saveReviewedMeal("local", planned, draft, recipeWasMissing = true)
            assertEquals(draft.copy(updatedAt = saved.updatedAt), db.meals().single())
            db.deleteMeal(saved)
            assertThrows(MealChanged::class.java) {
                db.saveReviewedMeal("local", null, draft, recipeWasMissing = true)
            }
            assertThrows(MealChanged::class.java) {
                db.saveReviewedMeal("local", planned, draft, recipeWasMissing = true)
            }
            assertTrue(db.meals().isEmpty())
        }
    }

    @Test fun portionReviewUpdatesOnlyTheLinkedPauseAndLeavesStockAndTimersIntact() {
        val session = CookSession(recipe.id, 1.0, page = 2, showing = false, mealId = planned.id,
            timers = listOf(CookTimer("Simmer", 600)))
        KitchenStore(app).use { db ->
            db.saveRecipe(recipe)
            db.save(stock)
            db.saveMeal(planned)
            db.updateSession(session)
            val changed = planned.copy(servings = 3)
            db.saveMeal(changed)
            val draft = planned.copy(servings = 6)
            assertThrows(MealChanged::class.java) { db.saveReviewedMeal("local", planned, draft) }
            assertEquals(session, db.cookSession())
            db.saveReviewedMeal("local", planned, draft, MealDecision(changed, true))
        }
        KitchenStore(app).use { db ->
            assertEquals(session.copy(scale = 3.0), db.cookSession())
            val other = planned.copy(id = newId())
            db.saveReviewedMeal("local", null, other)
            db.saveReviewedMeal("local", other, other.copy(cookedAt = 123L))
            assertEquals(session.copy(scale = 3.0), db.cookSession())
            val current = db.meals().single { it.id == planned.id }
            db.saveReviewedMeal("local", current, current.copy(cookedAt = 456L))
            assertNull(db.cookSession())
            assertEquals(listOf(stock), db.items())
        }
    }

    @Test fun newerCookedDateCannotBeClearedByStaleUnmarkOrChangeAQueuedCook() {
        KitchenStore(app).use { db ->
            db.saveRecipe(recipe)
            val initial = planned.copy(cookedAt = 8L)
            val newer = initial.copy(cookedAt = 12L)
            val queued = CookSession(recipe.id, 1.0, mealId = planned.id, serverToken = newId())
            db.updateSession(queued)
            db.saveMeal(newer)
            assertThrows(MealChanged::class.java) { db.saveReviewedMeal("local", initial, planned) }
            assertEquals(newer, db.meals().single())
            db.saveReviewedMeal("local", newer, planned.copy(servings = 5))
            assertEquals(queued, db.cookSession())
        }
    }
}
