package com.georgevina.souschef

import android.database.SQLException
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SmartAislesTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val rules by lazy { Placement(app.assets) }
    private val model = object : DeviceModel {
        var ready = ModelStatus.Available
        var answer: (String) -> String = { error("No prompt expected") }
        val calls = mutableListOf<String>()
        override suspend fun status() = ready
        override suspend fun download(progress: (Long) -> Unit) = error("Never download from this path")
        override suspend fun generate(prompt: String, tokens: Int): String {
            calls.add(prompt)
            return answer(prompt)
        }
    }

    @Test fun matchesIosChoicesAndOnlyAcceptsOneKnownCategoryForEachIndex() {
        val source = File("../../ios/SousChef/AI/KitchenAI.swift").readText()
            .substringAfter("enum ShoppingCategories").substringAfter("static let all = [").substringBefore(']')
        assertEquals(categories, Regex("\"([^\"]+)\"").findAll(source).map { it.groupValues[1] }.toList())
        assertEquals(listOf("Produce", "Dairy"), readAisles("```json\n{\"2\":\"dairy\",\"1\":\"Produce\"}\n```", 2))
        for (invalid in listOf("""{"2":"Produce"}""", """{"1":"Fish"}""", """{"1":111}""",
            """{"1":"Dairy","1":"Produce"}""", """{"1":"Produce"} extra""", """{"1":"Dairy","99":"Produce"}""")) {
            assertThrows(ModelIssue::class.java) { readAisles(invalid, 1) }
        }
    }

    @Test fun batchesFirstEightyNamesAndDoesNotSendNotesOrPrivateFields() {
        val items = (1..81).map { Food(name = "Product $it", shopping = true, note = "private", brand = "private") }
        val extra = items.first().copy(id = newId(), name = " PRODUCT   1 ")
        model.answer = { prompt ->
            val input = JSONObject(prompt.substringAfter("\nInput: ").substringBeforeLast("\nOutput:"))
            assertEquals(16, input.length())
            JSONObject().apply { for (key in input.keys()) put(key, "Pantry") }.toString()
        }
        val sorted = runBlocking { reviewAisles("local", items + extra, model) }
        assertTrue(sorted.limited && sorted.usedModel)
        assertEquals(5, model.calls.size)
        assertTrue(model.calls.none { "private" in it || "Product 81" in it || items.first().id in it })
        assertEquals(items.take(80) + extra, sorted.changes.map { it.item })
        assertTrue(sorted.changes.all { it.aisle == "Pantry" })
    }

    @Test fun rulesPreserveAssignedCategoriesAndCancellationNeverAppliesFallback() {
        val milk = Food(name = "Milk", shopping = true)
        val set = Food(name = "Bread", shopping = true, category = "Freezer shelf")
        val unknown = Food(name = "XYZ", shopping = true)
        val open = listOf(milk, set, unknown)
        model.ready = ModelStatus.Downloadable
        val absent = runBlocking { reviewAisles("local", open, model) }
        assertFalse(absent.usedModel)
        assertEquals(listOf(AisleChange(milk, "Dairy")), absent.changes)
        assertTrue(model.calls.isEmpty())
        model.ready = ModelStatus.Available
        model.answer = { """{"1":"Produce"}""" }
        assertEquals(absent.changes, runBlocking { reviewAisles("local", open, model) }.changes)
        model.answer = { throw CancellationException() }
        assertThrows(CancellationException::class.java) { runBlocking { reviewAisles("local", open, model) } }
    }

    @Test fun confirmedAislesOnlyChangeCategoryAndRollBackOnStaleRowsOrKitchen() {
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val milk = Food(name = "Soy milk", shopping = true, note = "Unsweetened", recipeId = newId())
        val fruit = Food(name = "Pears", shopping = true, category = "Other")
        val cart = Food(name = "Cookies", shopping = true, checked = true)
        val pantry = Food(name = "Kale")
        val original = listOf(milk, fruit, cart, pantry)
        val changes = listOf(AisleChange(milk, "Dairy"), AisleChange(fruit, "Produce"))
        val review = AisleReview(key.database, changes, true, false, null)
        KitchenStore(app, key).use { db ->
            original.forEach(db::save)
            assertThrows(SQLException::class.java) { db.applyAisles(review.copy(kitchen = "local"), rules) }
            for (bad in listOf(AisleChange(cart, "Bakery"), AisleChange(pantry, "Produce"), AisleChange(fruit, "Invalid"))) {
                assertThrows(SQLException::class.java) { db.applyAisles(review.copy(changes = changes.take(1) + bad), rules) }
            }
            assertEquals(original.toSet(), db.items().toSet())
            db.save(fruit.copy(checked = true))
            assertThrows(SQLException::class.java) { db.applyAisles(review, rules) }
            assertEquals(milk, db.items().single { it.id == milk.id })
            db.save(fruit)
            db.applyAisles(review, rules)
        }
        KitchenStore(app, key).use { db ->
            assertEquals(setOf(milk.copy(category = "Dairy"), fruit.copy(category = "Produce"), pantry, cart),
                db.items().toSet())
        }
    }

    @Test fun acceptsAislesBeyondFirstCloudPage() {
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val item = Food(name = "Milk", shopping = true)
        val review = AisleReview(key.database, listOf(AisleChange(item, "Dairy")), true, false, null)
        KitchenStore(app, key).use { db ->
            db.save(item)
            repeat(SYNC_BATCH_LIMIT) { db.save(Food(name = "Food $it")) }
            db.applyAisles(review, rules)
            assertEquals(item.copy(category = "Dairy"), db.items().single { it.shopping })
            assertEquals(SYNC_BATCH_LIMIT + 1, CloudSync(db, rules).pending())
        }
    }

    @Test fun storageUsesOnlyOneWordAndEscapesUntrustedNames() {
        assertNull(runBlocking { model.storage(" a ") })
        model.answer = { " Freezer\n" }
        assertEquals(Place.Freezer, runBlocking { model.storage("Name\n\"data\"") })
        assertTrue(model.calls.single().endsWith("""Item: "Name\n\"data\"""""))
        model.answer = { "fridge or pantry" }
        assertNull(runBlocking { model.storage("Yogurt") })
        model.answer = { "unsure" }
        assertNull(runBlocking { model.storage("Cleaner") })
        val prompt = aislePrompt(listOf("A\"\nB"))
        assertEquals("A\"\nB", JSONObject(prompt.substringAfter("\nInput: ").substringBeforeLast("\nOutput:")).getString("1"))
    }
}
