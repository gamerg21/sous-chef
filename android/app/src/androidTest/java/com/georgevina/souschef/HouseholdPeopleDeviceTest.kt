package com.georgevina.souschef

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HouseholdPeopleDeviceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun ownerReviewNeedsConfirmationAndUpdatesOnlyAfterTheBoundReceipt() {
        val account = newId()
        val key = HouseholdKey(account, account, TEST_ZONE, false, "development")
        var requests = 0
        var people by androidx.compose.runtime.mutableStateOf(listOf(
            HouseholdPerson("Fixture owner", true, false, true),
            HouseholdPerson("Fixture invite", false, true, false, "pending@example.org"),
        ))
        fun review() {
            lateinit var input: TabMessages
            val peer = TabMessages { input.accept(it) }
            input = TabMessages { data ->
                peer.accept(data)
                val command = peer.receive(2)
                if (command.optBoolean("done")) {
                    assertTrue(command.getBoolean("success"))
                    return@TabMessages
                }
                val index = command.getInt("sequence")
                assertEquals(++requests, index)
                val body = command.getJSONObject("body")
                val zone = body.getJSONObject("zoneID")
                assertEquals(TEST_ZONE, zone.getString("zoneName"))
                val reply = JSONObject().put("account", account).put("zoneID", zone).put("action", "cancel")
                if (index == 1) {
                    assertEquals("private/household/review", command.getString("path"))
                } else {
                    assertEquals("private/household/confirm", command.getString("path"))
                    assertEquals("cancel", body.getString("action"))
                    assertEquals(2, people.size)
                    reply.put("confirmed", true).put("people", JSONArray().put(JSONObject().put("owner", true)
                        .put("name", "Fixture owner").put("me", true).put("invited", false)))
                }
                peer.send(JSONObject().put("sequence", index).put("response", reply))
            }
            TabExchange(CloudSite.Development, key, input, managing = true).use { session ->
                assertEquals("manage", JSONObject(session.startMessage()).getString("mode"))
                peer.send(JSONObject().put("sequence", 0).put("managing", true).put("account", account)
                    .put("owner", account).put("shared", false).put("resume", false)
                    .put("zone", TEST_ZONE).put("environment", key.environment))
                val gateway = session.open()
                assertEquals("cancel", gateway.manage())
                session.finish(true)
                people = requireNotNull(gateway.people)
            }
        }
        ui.setContent {
            MaterialTheme {
                Column(Modifier.padding(24.dp)) {
                    HouseholdPeople(KitchenState(selected = key.database, people = people))
                    OwnerControls(true, ::review)
                }
            }
        }
        ui.onNodeWithText("Manage household").performClick()
        ui.onNodeWithText("Cancel").performClick()
        assertEquals(0, requests)
        ui.onNodeWithText("Waiting to join · pending@example.org").assertIsDisplayed()
        ui.onNodeWithText("Manage household").performClick()
        ui.onNodeWithText("Continue in Chrome").performClick()
        ui.onNodeWithText("Fixture invite").assertDoesNotExist()
        ui.onNodeWithText("Owner · You").assertIsDisplayed()
        assertEquals(2, requests)
    }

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
