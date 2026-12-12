package com.georgevina.souschef

import java.io.File
import java.io.IOException
import java.net.InetAddress
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RecipeImportTest {
    private fun sample(name: String): String {
        val reference = File("../../ios/SousChefTests/SousChefTests.swift").readText()
        val marker = "\"\"\""
        return reference.substringAfter("func $name()", "").substringAfter(marker, "")
            .substringBefore(marker, "").trimIndent().also { assertTrue(it.isNotBlank()) }
    }

    @Test fun schemaOrgGraphFromIos() {
        val parsed = RecipeImporter.page(sample("readsSchemaOrgRecipes"), "https://www.example.com/pancakes")!!
        with(parsed.draft) {
            assertEquals("Fluffy Pancakes", title)
            assertEquals("Light & fluffy.", summary)
            assertEquals(4, servings)
            assertEquals(25, totalTimeMinutes)
            assertEquals(3, ingredients.size)
            assertEquals(1.5, ingredients.last().quantity)
            assertEquals(listOf("Mix everything.", "Fry in batches."), steps.map { it.text })
            assertEquals(320.0, caloriesKcal)
            assertEquals(listOf("breakfast", "sweet"), tags)
        }
        assertEquals("https://example.com/p.jpg", parsed.image)
    }

    @Test fun fencedJsonFromIos() {
        with(RecipeImporter.paste(sample("readsPastedRecipeJSON")).draft) {
            assertEquals("Beef Skillet", title)
            assertEquals(3, servings)
            assertEquals(40, totalTimeMinutes)
            assertEquals(2, ingredients.size)
            assertEquals(listOf("Preheat the oven to 425°F.", "Roast the potatoes."), steps.map { it.text })
            assertEquals(630.0, caloriesKcal)
            assertEquals("Cut potatoes evenly.", notes)
            assertEquals("", sourceURL)
        }
    }

    @Test fun plainAndCookbookTextFromIos() {
        with(RecipeImporter.paste(sample("readsPlainTextRecipes")).draft) {
            assertEquals("Simple Omelette", title)
            assertEquals(1, servings)
            assertEquals(listOf("eggs", "butter"), ingredients.map { it.name })
            assertEquals(2, steps.size)
        }
        with(RecipeImporter.paste(sample("readsCookbookDetails")).draft) {
            assertEquals(4, servings)
            assertEquals(35, totalTimeMinutes)
            assertEquals(listOf("dairy-free", "gluten-free"), tags)
            assertEquals(31.0, proteinGrams)
            assertEquals(12.0, fatGrams)
            assertEquals(listOf("chicken thighs", "chopped parsley, lemon wedges"), ingredients.map { it.name })
            assertEquals(4.0, ingredients[0].quantity)
            assertEquals("6-ounce; skin on", ingredients[0].note)
            assertEquals("for serving; optional", ingredients[1].note)
            assertEquals(listOf("Roast the chicken."), steps.map { it.text })
        }
    }

    @Test fun durationsInlineSectionsAndMultipleCandidates() {
        assertEquals(90, RecipeImporter.duration("PT1H30M"))
        assertEquals(45, RecipeImporter.duration("P0DT45M"))
        assertNull(RecipeImporter.duration("PT0M"))
        assertNull(RecipeImporter.duration("45 minutes"))
        val page = """<h1>Berry toast | Example</h1><script type="application/ld+json">bad</script>
            <script type="application/ld+json">[{"@type":"Recipe","ingredients":["milk"]},
            {"mainEntity":{"@type":["HowTo","https://schema.org/Recipe"],"image":{"url":"/toast.jpg"},
            "ingredients":["1 slice bread","2 strawberries"],"recipeInstructions":[{"@type":"HowToSection",
            "name":"Toast","itemListElement":["1. Mix. 2. Bake. 3. Serve."]}]}}]</script>"""
        val parsed = RecipeImporter.page(page, "https://example.org/a")!!
        assertEquals("Berry toast", parsed.draft.title)
        assertEquals(listOf("Toast: Mix.", "Bake.", "Serve."), parsed.draft.steps.map { it.text })
        assertEquals("https://example.org/toast.jpg", parsed.image)
    }

    @Test fun textFallbackIgnoresNavigationAndReviews() {
        val page = """<title>Toast - Kitchen</title><nav>Ingredients</nav><h2>Ingredients</h2>
            <ul><li>2 slices bread</li></ul><h2>Method</h2><p>Toast bread.</p>
            <h2>Comments</h2><p>Never mind.</p>"""
        val result = RecipeImporter.page(page, "https://example.org/")!!
        assertTrue(result.fallback)
        assertEquals("Toast", result.draft.title)
        assertEquals("bread", result.draft.ingredients.single().name)
        assertEquals("Toast bread.", result.draft.steps.single().text)
        assertNull(RecipeImporter.page("<p>No recipe</p>", "https://example.org/"))
    }

    @Test fun limitsAndUrlHandling() {
        for (invalid in listOf("content://test", "file:///tmp/foo", "https://x:y@example.com", "https://example.com:9000",
                "https://localhost", "https://printer.local", "javascript:alert(1)")) assertNull(RecipeWeb.link(invalid))
        assertEquals("https://example.org/a", RecipeWeb.link("http://example.org/a#recipe").toString())
        for (address in listOf("127.0.0.1", "192.168.1.2", "10.0.0.1", "169.254.2.4", "::1", "fc00::1"))
            assertFalse(RecipeWeb.publicAddress(InetAddress.getByName(address)))
        assertArrayEquals(byteArrayOf(1, 2), RecipeWeb.read(byteArrayOf(1, 2, 3).inputStream(), 2, true))
        assertThrows(IOException::class.java) { RecipeWeb.read(ByteArray(3).inputStream(), 2, false) }
        assertThrows(IllegalArgumentException::class.java) { RecipeImporter.paste("A".repeat(MAX_RECIPE_INPUT + 1)) }
        assertThrows(IllegalArgumentException::class.java) { RecipeImporter.paste("{\"item\":" + "[".repeat(4000)) }
    }
}
