package com.georgevina.souschef

import android.app.Application
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ScanTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()

    // Convert the reference examples from Vision's bottom-left origin.
    private fun fixture(name: String): String {
        val source = File("../../ios/SousChefTests/SousChefTests.swift").readText()
            .substringAfter("func $name()", "").substringBefore("        ]")
        val line = Regex("""block\("([^"]+)", x: ([.\d]+), y: ([.\d]+), width: ([.\d]+)(?:, height: ([.\d]+))?\)""")
        val blocks = line.findAll(source).map { match ->
            val (text, x, y, width, height) = match.destructured
            val bottom = 1f - y.toFloat()
            ScanLine(text, x.toFloat(), bottom - (height.toFloatOrNull() ?: .015f), x.toFloat() + width.toFloat(), bottom)
        }.toList()
        assertTrue(blocks.size >= 6)
        return ScannedRecipe.arrange(blocks, true, blocks.joinToString("\n") { it.text })
    }

    @Test fun twoColumnsAndDamagedStepNumbers() {
        val arranged = fixture("arrangesTwoColumnPages")
        assertFalse(arranged.contains("MAINS"))
        val draft = RecipeText.read(arranged)
        assertEquals("Lemon Chicken", draft.title)
        assertTrue(draft.summary.startsWith("This is the bright"))
        assertEquals(4, draft.servings)
        assertEquals(35, draft.totalTimeMinutes)
        assertEquals(listOf("dairy-free"), draft.tags)
        assertEquals(31.0, draft.proteinGrams)
        assertEquals(listOf("Zest of 1 lemon", "lemon juice", "chicken thighs", "Fresh parsley"),
            draft.ingredients.map { it.name })
        assertEquals(listOf("Heat the oven to 220°C.", "Toss the chicken with the lemon and roast for 25 minutes.",
            "Scatter with parsley and serve."), draft.steps.map { it.text })
    }

    @Test fun markerAfterStepInOcrOrder() {
        val draft = RecipeText.read(fixture("attachesStepNumbersBesideTheirSteps"))
        assertEquals(listOf("Heat the oven to 220°C.", "Roast the chicken with the lemon for 25 minutes."),
            draft.steps.map { it.text })
    }

    @Test fun textFallbackAndMultiplePages() {
        val raw = "Toast\nIngredients\n1 slice bread"
        assertEquals(raw, ScannedRecipe.arrange(emptyList(), true, raw))
        val next = listOf(ScanLine("Instructions", .1f, .1f, .6f, .14f),
            ScanLine("1. Toast the", .1f, .2f, .6f, .23f), ScanLine("bread.", .1f, .24f, .45f, .27f))
        val recipe = RecipeText.read(raw + "\n" + ScannedRecipe.arrange(next, false, "Instructions\nToast the bread."))
        assertEquals("Toast", recipe.title)
        assertEquals("bread", recipe.ingredients.single().name)
        assertEquals("Toast the bread.", recipe.steps.single().text)
    }

    @Test fun cacheCleanupDoesNotTouchAnotherScanOrKitchenPhoto() {
        val cache = ScanPages(app)
        val bytes = byteArrayOf(23, 42)
        val pages = List(3) { cache.add(bytes) }
        val dir = File(app.cacheDir, "recipe-pages")
        fun file(i: Int) = File(dir, pages[i] + ".jpg")
        val staged = KitchenStore(app).use { it.photos.stage(bytes) }
        cache.clear(listOf(pages[0]))
        assertFalse(file(0).exists())
        assertTrue(file(1).exists())
        assertTrue(file(2).setLastModified(1))
        cache.prune()
        assertTrue(file(1).exists())
        assertFalse(file(2).exists())
        KitchenStore(app).use { assertArrayEquals(bytes, it.photos.read(staged)) }
        assertThrows(IllegalArgumentException::class.java) { cache.clear(listOf("../kitchen")) }
    }
}
