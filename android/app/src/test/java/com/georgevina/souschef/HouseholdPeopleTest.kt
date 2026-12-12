package com.georgevina.souschef

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HouseholdPeopleTest {
    private val key = HouseholdKey("guest", "owner", TEST_ZONE, true, "development")
    private val personal = key.copy(account = "owner", shared = false)
    private fun row(name: String? = null, owner: Boolean = false, me: Boolean = false, invited: Boolean = false) =
        JSONObject().put("name", name).put("owner", owner).put("me", me).put("invited", invited)

    @Test fun ownerMemberInviteOrderAndPrivacy() {
        val pending = row("Anya", invited = true).put("address", "private@example.org")
        val guestRows = JSONArray().put(pending).put(row("Will")).put(row(me = true))
            .put(row("Sam Rivera", owner = true)).put(row("Corey"))
        val people = requireNotNull(householdPeople(guestRows, key))
        assertEquals(listOf("Sam Rivera", "Corey", "Will", "You", "Anya"), people.map { it.name })
        assertEquals(listOf("Owner", "", "", "", "Invited"), people.map { it.badge })
        assertTrue(people.all { it.detail == null })
        assertEquals("Sam’s kitchen", people.kitchenSummary(true))
        assertFalse(people.toString().contains("Anya"))
        val ownerRows = JSONArray().put(row("Sam", owner = true, me = true)).put(pending)
        val owner = requireNotNull(householdPeople(ownerRows, personal))
        assertEquals("Owner · You", owner.first().badge)
        assertEquals("private@example.org", owner.last().detail)
        assertEquals("Invite waiting", owner.kitchenSummary(false))
        ownerRows.put(row(invited = true).put("address", "second@example.org"))
        assertEquals("2 invites waiting", householdPeople(ownerRows, personal)?.kitchenSummary(false))
        ownerRows.put(row("Samira").put("address", "ignored@example.org"))
        val waiting = requireNotNull(householdPeople(ownerRows, personal))
        assertEquals("Shared with 1 person", waiting.kitchenSummary(false))
        assertNull(waiting[1].detail)
        assertEquals("second@example.org", waiting.first { it.name.contains("@") }.name)
        ownerRows.put(row("Aki"))
        assertEquals("Shared with 2 people", householdPeople(ownerRows, personal)?.kitchenSummary(false))
    }

    @Test fun redactedNamesHaveSafeLabelsAndInvalidRolesAreIgnored() {
        val owner = row(owner = true)
        val rows = JSONArray().put(owner).put(row("Bad\nName")).put(row(invited = true))
        val people = requireNotNull(householdPeople(rows, key))
        assertEquals(listOf("Kitchen owner", "Household member", "Invited person"), people.map { it.name })
        assertEquals("Shared kitchen", people.kitchenSummary(true))
        assertEquals("Just you", householdPeople(JSONArray().put(row(owner = true, me = true)), personal)
            ?.kitchenSummary(false))
        assertNull(householdPeople(rows, personal))
        assertNull(householdPeople(JSONArray().put(row(owner = true, me = true)), key))
        for (malformed in listOf(row(me = true, invited = true), row().put("owner", "false"),
            row(owner = true), JSONObject(), "oops")) {
            assertNull(householdPeople(JSONArray().put(owner).put(malformed), key))
        }
        assertNull(householdPeople(JSONArray().put(owner).put(row(me = true)).put(row(me = true)), key))
        assertNull(householdPeople(JSONArray().put(row()), key))
    }

    @Test fun onlyTheLastVerifiedPageCanSetPeopleAndFailedRefreshForgetsThem() {
        val marker = CloudRecords.food(Food(name = TEST_MARKER)).copy(tag = "v1")
        val zone = JSONObject().put("zoneName", key.zone).put("ownerRecordName", key.owner)
        var active = key.account
        var marked = true
        val transport = object : CloudTransport {
            override val environment = key.environment
            override fun request(path: String, body: JSONObject): JSONObject {
                if (path == "public/users/caller") return JSONObject().put("userRecordName", active)
                assertEquals("shared/changes/zone", path)
                assertTrue(body.getBoolean("includePeople"))
                val first = !body.getJSONArray("zones").getJSONObject(0).has("syncToken")
                val rows = JSONArray().put(row(if (first) "Stale" else "Sam", owner = true)).put(row(me = true))
                val records = JSONArray().apply { if (first && marked) put(marker.wire()) }
                return JSONObject().put("zones", JSONArray().put(JSONObject().put("zoneID", zone)
                    .put("moreComing", first).put("syncToken", "page2").put("records", records).put("people", rows)))
            }
        }
        val api = CloudKitGateway(key, transport)
        assertNull(api.people)
        assertEquals(1, api.snapshot().size)
        assertEquals("Sam", api.people?.first()?.name)
        active = "other"
        assertEquals("ACCOUNT_CHANGED", assertThrows(CloudFailure::class.java) { api.snapshot() }.code)
        assertNull(api.people)
        active = key.account
        marked = false
        assertEquals("TEST_MARKER_REQUIRED", assertThrows(CloudFailure::class.java) { api.snapshot() }.code)
        assertNull(api.people)
    }
}
