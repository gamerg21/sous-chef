package com.georgevina.souschef

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RecipeQuestionTest {
    private val recipe = Recipe(title = "Lemon oats", notes = "PRIVATE notes", sourceURL = "PRIVATE source",
        servings = 2, photo = "PRIVATE photo", communityAuthor = "PRIVATE person",
        ingredients = listOf(Ingredient("oats", 2.0, "cups", "PRIVATE note", "PRIVATE mapping")),
        steps = listOf(RecipeStep("Mix in a bowl.")))

    @Test fun includesOnlyTheDisplayedRecipeAndRecentConversation() {
        val turns = (1..7).map { RecipeTurn("Request $it", "Response $it") }
        val prompt = recipeQuestion(recipe, turns, "  Can I double it?  ")
        assertFalse(prompt.contains("PRIVATE"))
        assertFalse(prompt.contains(recipe.id))
        val input = JSONObject(prompt.substringAfter("Context: "))
        val data = input.getJSONObject("recipe")
        assertEquals(2, data.getInt("servings"))
        assertEquals("Lemon oats", data.getString("title"))
        val ingredient = data.getJSONArray("ingredients").getString(0)
        assertTrue(ingredient.contains("oats") && ingredient.contains("2"))
        assertEquals("Mix in a bowl.", data.getJSONArray("steps").getString(0))
        assertFalse(data.getBoolean("partial"))
        assertEquals("Can I double it?", input.getString("question"))
        val history = input.getJSONArray("conversation")
        assertEquals(4, history.length())
        assertEquals("Request 4", history.getJSONObject(0).getString("question"))
        assertEquals("Response 7", history.getJSONObject(3).getString("answer"))
    }

    @Test fun marksTruncationWithoutCuttingInstructionsOrChangingTheQuestion() {
        val question = "Quote \"this\"?\nAnd then?"
        val long = recipe.copy(servings = null, steps = recipe.steps + RecipeStep("X".repeat(5000)))
        val turns = listOf(RecipeTurn("old", "Z".repeat(4000)), RecipeTurn("new", "reply"))
        val prompt = recipeQuestion(long, turns, question)
        val input = JSONObject(prompt.substringAfter("Context: "))
        assertEquals(question, input.getString("question"))
        assertEquals(1, input.getJSONArray("conversation").length())
        val data = input.getJSONObject("recipe")
        assertTrue(data.getBoolean("partial"))
        assertTrue(data.isNull("servings"))
        assertEquals(1, data.getJSONArray("steps").length())
        assertThrows(IllegalArgumentException::class.java) { recipeQuestion(recipe, turns, "   ") }
        assertThrows(IllegalArgumentException::class.java) { recipeQuestion(recipe, turns, "a".repeat(QUESTION_LIMIT + 1)) }
    }

    @Test fun incompleteOrCancelledRepliesNeverBecomeAnswers() {
        val model = object : DeviceModel {
            var response = ""
            override suspend fun status() = ModelStatus.Available
            override suspend fun download(progress: (Long) -> Unit) = error("No download")
            override suspend fun generate(prompt: String, tokens: Int) = error("No fallback")
            override suspend fun streamChat(prompt: String, onText: (String) -> Unit): String {
                onText("A")
                onText(" test")
                if (response == "cancel") throw CancellationException()
                return response
            }
        }
        val updates = mutableListOf<String>()
        fun ask() = runBlocking { model.askRecipe(recipe, emptyList(), "What next?") { updates.add(it) } }
        assertThrows(ModelIssue::class.java) { ask() }
        assertEquals(listOf("A", "A test"), updates)
        model.response = "a".repeat(4097)
        assertThrows(ModelIssue::class.java) { ask() }
        model.response = "cancel"
        assertThrows(CancellationException::class.java) { ask() }
        model.response = "  A test.  "
        assertEquals("A test.", ask())
    }
}
