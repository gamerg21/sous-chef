package com.georgevina.souschef

import java.math.BigDecimal
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeviceIdeasTest {
    private val valid = """{"title":"Rice bowl","summary":"A simple supper.","servings":2,"totalTimeMinutes":20,"ingredients":[{"name":"Rice","quantity":1.5,"unit":"cup"}],"steps":["Cook rice.","Serve."],"tags":["Dinner","Quick"]}"""
    private fun data(prompt: String) = JSONObject(prompt.substringAfter("\nInput: "))

    @Test fun limitsPantryToSixtyPositiveRowsAndExcludesPrivateFields() {
        val first = Food(name = "Carrots", expires = LocalDate.now(), note = "secret", brand = "secret")
        val stock = listOf(first, Food(name = "secret", shopping = true),
            Food(name = "secret", quantity = BigDecimal.ZERO)) + (1..65).map { Food(name = "Food $it") }
        assertEquals(66, ideaStock(stock).size)
        val prompt = deviceIdeaPrompt(stock, "Use what expires soon", emptyList())
        val array = data(prompt).getJSONArray("pantry")
        assertEquals(60, array.length())
        assertEquals("Carrots", array.getJSONArray(0).getString(0))
        assertEquals("1 each", array.getJSONArray(0).getString(1))
        assertFalse("secret" in prompt || first.id in prompt)
        val unrestricted = data(deviceIdeaPrompt(null, "Pasta\n\"any\"", emptyList()))
        assertFalse(unrestricted.has("pantry"))
        assertEquals("Pasta\n\"any\"", unrestricted.getString("request"))
        assertTrue(data(deviceIdeaPrompt(emptyList(), "", emptyList())).getJSONArray("pantry").length() == 0)
    }

    @Test fun recentIdeasRespectKitchenAndMode() {
        val history = IdeaHistory()
        repeat(10) { history.remember("a", true, "Dinner $it") }
        assertTrue(history.recent("a", false).isEmpty())
        assertEquals((2..9).map { "Dinner $it" }, history.recent("a", true))
        assertTrue(history.recent("b", true).isEmpty())
        assertTrue(history.recent("a", true).isEmpty())
    }

    @Test fun parsesOnlyGeneratedFieldsWithFreshLocalIdentities() {
        val recipe = readDeviceIdea("```json\n$valid\n```")
        assertEquals("Rice bowl", recipe.title)
        assertEquals(listOf("dinner", "quick"), recipe.tags)
        assertEquals(1.5, recipe.ingredients.single().quantity)
        assertEquals("Serve.", recipe.steps.last().text)
        assertEquals(20, recipe.totalTimeMinutes)
        assertNotEquals(recipe.id, readDeviceIdea(valid).id)
        assertEquals(recipe, RecipeCodec.decode(RecipeCodec.encode(recipe)))
        assertNull(recipe.caloriesKcal)
    }

    @Test fun rejectsMalformedBoundsDuplicatesAndAdditionalFieldsWithoutEchoingThem() {
        for (bad in listOf(valid.dropLast(1), valid + "suffix", valid.replace("1.5", "-1"),
            valid.replace("1.5", "1e999"), valid.replace("1.5", "\"1\""), valid.replace("1.5", "0.001"),
            valid.replace("20,", "481,"), valid.replace(":2,", ":13,"), valid.replace(":2,", ":2.1,"),
            valid.replace("Cook rice.", ""), valid.replace("Rice bowl", "  "),
            valid.replace("\"title\":", "\"title\":\"secret\",\"title\":"),
            valid.replace("\"name\":", "\"id\":\"secret\",\"name\":"),
            valid.dropLast(1) + ""","caloriesKcal":500}""", valid.replace("Dinner", "a,b"),
            valid.replace("\"Dinner\"", "\"a\",\"b\",\"c\",\"d\""), "x".repeat(17000))) {
            val error = assertThrows(ModelIssue::class.java) { readDeviceIdea(bad) }
            assertFalse(error.explanation.contains("secret"))
        }
    }

    @Test fun retriesMalformedOutputOnceWithoutReplayingItOrRetryingApiErrors() {
        val prompts = mutableListOf<String>()
        val previews = mutableListOf<IdeaProgress>()
        var failure: Exception? = null
        val model = object : DeviceModel {
            override suspend fun status() = ModelStatus.Available
            override suspend fun download(progress: (Long) -> Unit) = error("No download")
            override suspend fun generate(prompt: String, tokens: Int) = error("Expected stream")
            override suspend fun streamRecipe(prompt: String, onText: (String) -> Unit): String {
                prompts.add(prompt)
                failure?.let { throw it }
                val result = if (prompts.size == 1) """{"title":"Discarded","steps":""" else valid
                onText(result)
                return result
            }
        }
        fun draft() = runBlocking { model.draftIdea(null, "Supper", emptyList()) { previews.add(it) } }
        assertEquals("Rice bowl", draft().title)
        assertEquals(2, prompts.size)
        assertEquals(data(prompts.first()).toString(), data(prompts.last()).toString())
        assertFalse("Discarded" in prompts.last())
        assertTrue(previews.any { it.retrying && it.title.isEmpty() })
        assertEquals("Rice bowl", previews.last().title)
        for (error in listOf(ModelIssue("Busy"), kotlinx.coroutines.CancellationException())) {
            failure = error
            prompts.clear()
            assertSame(error, assertThrows(error.javaClass) { draft() })
            assertEquals(1, prompts.size)
        }
    }

    @Test fun streamingUsesOnlyCompletedFieldsAndRequiresAnIndependentFinalAnswer() {
        val previews = mutableListOf<IdeaProgress>()
        val model = object : DeviceModel {
            override suspend fun status() = ModelStatus.Available
            override suspend fun download(progress: (Long) -> Unit) = error("No download")
            override suspend fun generate(prompt: String, tokens: Int) = error("Expected stream")
            override suspend fun streamRecipe(prompt: String, onText: (String) -> Unit): String {
                valid.chunked(7).forEach(onText)
                return valid.dropLast(1)
            }
        }
        assertThrows(ModelIssue::class.java) {
            runBlocking { model.draftIdea(null, "", emptyList()) { previews.add(it) } }
        }
        assertTrue(previews.any { it.title == "Rice bowl" && it.lines.isEmpty() })
        assertTrue(previews.last().lines.single().contains("Rice"))
        assertEquals("A simple supper.", previews.last().summary)
    }
}
