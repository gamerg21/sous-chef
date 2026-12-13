package com.georgevina.souschef

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import java.util.concurrent.CopyOnWriteArrayList
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-mdpi")
class CommunityPantryFlowTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val stock = mutableStateOf(listOf(Food(name = "Tomatoes"), Food(name = "Basil")))
    private val feeds = CopyOnWriteArrayList<String>()
    private val scale = mutableFloatStateOf(1f)

    private fun show() {
        val app = ui.activity.application
        val model = ui.runOnIdle {
            ViewModelProvider(ui.activity, ViewModelProvider.AndroidViewModelFactory(app))[Kitchen::class.java]
        }
        val soup = """{"id":"soup","revision":1,"title":"Roasted tomato soup","author":{"id":"sam","name":"Sam"},
            "totalTimeMinutes":35,"rating":4.5,"ingredientNames":["Tomatoes","Cream"],"likeCount":3,
            "snapshot":{"version":1,"title":"Roasted tomato soup","totalTimeMinutes":35,"servings":2,
            "ingredients":[{"name":"Tomatoes","quantity":3,"note":"Roasted"},{"name":"Cream","unit":"cup","quantity":1}],
            "steps":[{"text":"Blend."}]}}"""
        val salad = """{"id":"salad","revision":1,"title":"Tomato and basil salad","author":{"id":"bea","name":"Bea"},
            "totalTimeMinutes":10,"ingredientNames":["Tomatoes","Basil"],"likeCount":7}"""
        val client = CommunityClient(COMMUNITY, app.cacheDir) { url ->
            when (url.pathSegments.last()) {
                "tags" -> JSONObject("""{"tags":[{"tag":"Dinner","count":2}]}""")
                "recipes" -> {
                    feeds.add(url.query.orEmpty())
                    if (url.queryParameter("search") == "soup") JSONObject("""{"recipes":[$soup]}""")
                    else JSONObject("""{"recipes":[$soup,$salad]}""")
                }
                "soup" -> JSONObject(soup)
                else -> error("Unexpected request")
            }
        }
        val config = model.communityConfig
        ui.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale.floatValue)) {
                MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF006A47), secondaryContainer = Color(0xFFD8F3E3),
                    surface = Color.White, onSurface = Color(0xFF1B3025))) {
                    Surface(Modifier.fillMaxSize(), color = Color(0xFFF7F8F2)) {
                        Column(Modifier.padding(horizontal = 20.dp)) {
                            PageTitle("Community")
                            CommunityBrowser(KitchenState(items = stock.value), model, client, config) {}
                        }
                    }
                }
            }
        }
    }
    private fun waitFor(text: String) {
        ui.waitUntil(6_000) { ui.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun tap(text: String) {
        waitFor(text)
        val node = ui.onNodeWithText(text)
        if (!node.isDisplayed()) node.performScrollTo()
        node.performClick()
    }

    @Test fun rankedGridReordersWithoutFetchingAndShowsIngredientStatus() {
        show()
        tap("From your pantry")
        waitFor("Missing Cream")
        ui.onNodeWithText("You have everything").assertExists()
        val salad = ui.onNodeWithText("Tomato and basil salad")
        val soup = ui.onNodeWithText("Roasted tomato soup")
        assertTrue(salad.fetchSemanticsNode().boundsInRoot.left < soup.fetchSemanticsNode().boundsInRoot.left)
        val chip = ui.onNodeWithText("From your pantry").fetchSemanticsNode()
        val originalWidth = chip.size.width
        assertEquals(originalWidth.toFloat(), chip.boundsInRoot.width, 1f)
        val count = feeds.size
        ui.runOnIdle { scale.floatValue = 2f }
        ui.waitUntil(6_000) {
            ui.waitForIdle()
            val resized = ui.onNodeWithText("From your pantry").fetchSemanticsNode()
            resized.size.width > originalWidth && resized.boundsInRoot.width >= resized.size.width - 1f
        }
        ui.runOnIdle { scale.floatValue = 1f }
        ui.waitForIdle()
        ui.runOnIdle { stock.value = listOf(Food(name = "Tomatoes"), Food(name = "Cream")) }
        waitFor("Missing Basil")
        assertTrue(salad.fetchSemanticsNode().boundsInRoot.left > soup.fetchSemanticsNode().boundsInRoot.left)
        assertEquals(count, feeds.size)
        ui.runOnIdle { stock.value = listOf(Food(name = "Tomatoes")) }
        waitFor("Missing Cream")
        tap("Roasted tomato soup")
        waitFor("You have 1 of 2 ingredients.")
        ui.onNodeWithContentDescription("In your pantry").assertExists()
        ui.onNodeWithContentDescription("Not in your pantry").assertExists()
        ui.onNodeWithText("Roasted").assertExists()
        tap("Back to recipes")
        waitFor("Missing Cream")
    }

    @Test fun searchOverridesPantryAndReturnsToSelectedTagWhenCleared() {
        show()
        tap("From your pantry")
        tap("Dinner · 2")
        waitFor("Missing Cream")
        assertTrue(feeds.last().contains("tag=Dinner"))
        ui.onNodeWithText("Search public recipes").performTextInput("soup")
        ui.mainClock.advanceTimeBy(550)
        ui.waitUntil(6000) { feeds.last().contains("search=soup") }
        assertFalse(feeds.last().contains("tag="))
        ui.onNodeWithText("From your pantry").assertDoesNotExist()
        ui.onNode(hasSetTextAction()).performTextClearance()
        waitFor("Missing Cream")
        assertTrue(feeds.last().contains("tag=Dinner"))
        tap("Following")
        waitFor("Follow your favorite cooks")
        ui.onNodeWithText("Dinner · 2").assertDoesNotExist()
    }

    @Test fun longPressCanCancelBlockingAndHideOnlyTheSelectedRecipe() {
        show()
        waitFor("Roasted tomato soup")
        ui.onNodeWithText("Roasted tomato soup").performTouchInput { longClick() }
        tap("Block Sam")
        tap("Cancel")
        ui.onNodeWithText("Roasted tomato soup").performTouchInput { longClick() }
        tap("Hide recipe")
        ui.onNodeWithText("Roasted tomato soup").assertDoesNotExist()
        ui.onNodeWithText("Tomato and basil salad").assertExists()
    }

    @Test fun largeTextStacksCardsAndKeepsMissingIngredientsVisible() {
        scale.floatValue = 2f
        show()
        tap("From your pantry")
        waitFor("Missing Cream")
        ui.onNodeWithText("Missing Cream").performScrollTo().assertIsDisplayed()
        val first = ui.onNodeWithText("Tomato and basil salad").fetchSemanticsNode().boundsInRoot
        val second = ui.onNodeWithText("Roasted tomato soup").fetchSemanticsNode().boundsInRoot
        assertTrue(first.bottom <= second.top)
        tap("Roasted tomato soup")
        waitFor("You have 1 of 2 ingredients.")
        ui.onNodeWithContentDescription("Not in your pantry").performScrollTo().assertIsDisplayed()
    }
}
