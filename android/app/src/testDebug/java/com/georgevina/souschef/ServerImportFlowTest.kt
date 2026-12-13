package com.georgevina.souschef

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp")
class ServerImportFlowTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun reviewNamesDestinationAndOnlySendsOnExplicitConfirmation() {
        val home = ServerHome("first", "Family kitchen", "member", true)
        val key = ServerSession(serverAddress("https://example.org")!!, "cook@example.org", "A".repeat(43)).key(home)
        val review = ServerImportReview(key, home.name, "a".repeat(64), listOf(
            ImportEntry(newId(), CloudType.Recipe, "Noodles", "existing", "{}", "image"),
            ImportEntry(newId(), CloudType.PantryItem, "Rice", null, "{}", null)), 0, 0, 0, 0)
        var status by mutableStateOf(ServerStatus(true, "https://example.org", selected = home))
        val commands = mutableListOf<ServerCommand>()
        fun send(command: ServerCommand) {
            commands.add(command)
            status = status.copy(importReview = if (command == ServerCommand.ReviewImport) review else null)
        }
        ui.setContent {
            MaterialTheme {
                ServerSettings(KitchenState(selected = key.database), status, send = ::send)
                status.importReview?.let { ServerImportDialog(it, true, ::send) }
            }
        }
        ui.onNodeWithText("Import local kitchen").performScrollTo().performClick()
        ui.onNodeWithText("Import to Family kitchen?").assertIsDisplayed()
        ui.onNodeWithText("Add photo · Noodles").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Add · Rice").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Cancel").performClick()
        ui.runOnIdle { assertEquals(listOf(ServerCommand.ReviewImport, ServerCommand.CancelImport), commands) }
        ui.onNodeWithText("Import local kitchen").performScrollTo().performClick()
        ui.onNodeWithText("Import now").performClick()
        ui.runOnIdle { assertSame(review, (commands.last() as ServerCommand.ConfirmImport).expected) }
    }
}
