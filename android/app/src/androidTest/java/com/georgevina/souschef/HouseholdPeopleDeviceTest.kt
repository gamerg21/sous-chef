package com.georgevina.souschef

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HouseholdPeopleDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    // Render the real Compose list in the debug test host. Never open the
    // main activity or the user's selected kitchen to test member identities.
    @Test fun memberListExpandsAndCollapsesWithGuestPrivacy() {
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val rows = JSONArray().put(JSONObject().put("name", "Fixture owner").put("owner", true)
            .put("me", false).put("invited", false))
        for (i in 1..5) rows.put(JSONObject().put("name", "Fixture cook $i").put("owner", false)
            .put("me", i == 1).put("invited", i == 5).put("address", "hidden@example.org"))
        val people = requireNotNull(householdPeople(rows, key))
        val state = KitchenState(selected = key.database, people = people)
        ui.setContent {
            MaterialTheme { Column(Modifier.padding(24.dp)) { HouseholdPeople(state) } }
        }
        ui.onNodeWithText("Fixture owner").assertIsDisplayed()
        ui.onNodeWithText("You").assertIsDisplayed()
        ui.onNodeWithText("Waiting to join").assertDoesNotExist()
        ui.onNodeWithText("Show all 6 people").performClick()
        ui.onNodeWithText("Waiting to join").assertIsDisplayed()
        ui.onNodeWithText("hidden@example.org", substring = true).assertDoesNotExist()
        ui.onNodeWithText("Show fewer").performClick()
        ui.onNodeWithText("Waiting to join").assertDoesNotExist()
    }
}
