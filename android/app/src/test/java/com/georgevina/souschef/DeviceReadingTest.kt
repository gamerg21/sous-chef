package com.georgevina.souschef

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
class DeviceReadingTest {
    private val model = object : DeviceModel {
        var state = ModelStatus.Available
        var calls = 0
        var answer: (String) -> String = { error("Unexpected model use") }
        override suspend fun status() = state
        override suspend fun download(progress: (Long) -> Unit) = error("No implicit downloads")
        override suspend fun generate(prompt: String, tokens: Int): String {
            calls++
            return answer(prompt)
        }
    }

    private val recipe = """Tea bread
A quick loaf
Serves 3
Total time 45 minutes
Vegetarian
Ingredients
2 cups flour
1 cup milk
Method
1. Mix.
2. Bake.
Nutrition
Calories 320
Notes
Slice thinly."""
    private val complete = """{"title":1,"summary":[2],"ingredients":[[7],[8]],"steps":[[10],[11]]}"""
    private fun read(raw: String, answer: String): ImportedRecipe = runBlocking {
        model.answer = { answer }
        RecipeImporter.paste(raw).withDeviceReading(model)
    }

    @Test fun preservesListsMetadataAndQuantitiesWhenModelMissesRows() {
        val result = read(recipe, """{"title":1,"summary":[2],"ingredients":[[7]],"steps":[[10]]}""")
        assertTrue(result.assisted)
        assertNull(result.readingText)
        with(result.draft) {
            assertEquals("Tea bread", title)
            assertEquals(listOf("vegetarian"), tags)
            assertEquals(3, servings)
            assertEquals(45, totalTimeMinutes)
            assertEquals(320.0, caloriesKcal)
            assertEquals("Slice thinly.", notes)
            assertEquals(listOf(2.0, 1.0), ingredients.map { it.quantity })
            assertEquals(listOf("Mix.", "Bake."), steps.map { it.text })
        }
    }

    @Test fun unstructuredTextUsesSourceOnlyAndJoinsWrappedInstructions() {
        val source = "Fruit salad\nA quick lunch.\nApple\nPear\nSlice both\nand chill."
        val result = read(source, """{"title":1,"summary":[2],"ingredients":[[3],[4]],"steps":[[5,6]]}""")
        assertTrue(result.assisted)
        assertEquals("A quick lunch.", result.draft.summary)
        assertEquals(listOf("Apple", "Pear"), result.draft.ingredients.map { it.name })
        assertEquals("Slice both and chill.", result.draft.steps.single().text)
        assertTrue(result.draft.ingredients.all { it.quantity == null })
    }

    @Test fun recipeReferencesCanQuoteExactSourceRowsWithoutChangingAmounts() {
        val input = "Berry salad\nIngredients\n1 cup berries\n2 apples\nMethod\nChop apples.\nMix fruit."
        val answer = """{"title":"Berry salad","summary":[],"ingredients":[["1 cup berries","2 apples"]],"steps":[["Chop apples."],["Mix fruit."]]}"""
        val mixed = """{"title":1,"summary":[],"ingredients":["1 cup berries",4],"steps":[6,"Mix fruit."]}"""
        for (response in listOf(answer, mixed)) {
            val result = read(input, response)
            assertTrue(result.assisted)
            assertEquals("Berry salad", result.draft.title)
            assertEquals(listOf(1.0, 2.0), result.draft.ingredients.map { it.quantity })
            assertEquals(listOf("berries", "apples"), result.draft.ingredients.map { it.name })
            assertEquals(listOf("Chop apples.", "Mix fruit."), result.draft.steps.map { it.text })
        }
        for (bad in listOf(answer.replace("2 apples", "3 apples"), answer.replace("Chop apples.", "Chop"),
            answer.replace("Berry salad", "berry salad"), mixed.replace(",4]", ",3]"),
            mixed.replace("6,", "7,"), mixed.replace("Mix fruit.", "Mix fruit. Serve."))) {
            assertFalse(read(input, bad).assisted)
        }
        assertFalse(read(input + "\nMix fruit.", answer).assisted)
    }

    @Test fun omitsModelSelectedHeadingsIncludingWrappedHeadings() {
        val input = "Lemon Toast\nServes 2\nIngredients\n2 slices bread\n1 tbsp butter\n1 lemon\nInstructions:\n1. Toast.\n2. Spread.\n3. Sprinkle."
        val response = """{"title":1,"summary":[],"ingredients":[[3],[4],[5],[6]],"steps":[[7],[8],[9],[10]]}"""
        for (answer in listOf(response, response.replace("[3],[4]", "[3,4]").replace("[7],[8]", "[7,8]"))) {
            val result = read(input, answer)
            assertTrue(result.assisted)
            assertEquals(listOf("bread", "butter", "lemon"), result.draft.ingredients.map { it.name })
            assertEquals(listOf("Toast.", "Spread.", "Sprinkle."), result.draft.steps.map { it.text })
        }
    }

    @Test fun invalidOrInventedFieldsAndAmbiguousGroupsFallBackToOriginal() {
        for (answer in listOf(complete.dropLast(1), complete + "trailing", complete.replace("[8]", "[7]"),
            complete.replace("[8]", "[100]"), complete.replace("[8]", "[8,10]"),
            complete.replace("[7]", "[0]"), complete.replace("[7]", "[\"1 kg salt\"]"),
            complete.replace("[7]", "[7.5]"), complete.replace("[7]", "[2]"),
            complete.replace("\"title\":", "\"title\":2,\"title\":"),
            complete.dropLast(1) + ""","sourceURL":"https://bad.invalid"}""")) {
            val result = read(recipe, answer)
            assertFalse(result.assisted)
            assertEquals("milk", result.draft.ingredients.last().name)
            assertEquals("", result.draft.sourceURL)
        }
    }

    @Test fun unavailableLongOrCancelledReadsNeverForwardARequest() {
        model.state = ModelStatus.Downloadable
        assertFalse(read(recipe, complete).assisted)
        model.state = ModelStatus.Available
        assertFalse(read(recipe + "\n" + "x".repeat(6000), complete).assisted)
        assertEquals(0, model.calls)
        model.answer = { throw IllegalStateException("private response") }
        assertFalse(runBlocking { RecipeImporter.paste(recipe).withDeviceReading(model) }.assisted)
        model.answer = { throw CancellationException() }
        assertThrows(CancellationException::class.java) {
            runBlocking { RecipeImporter.paste(recipe).withDeviceReading(model) }
        }
    }

    @Test fun jsonAndStructuredWebPagesAlwaysBypassModelAndPlainPagesKeepTheirSource() = runBlocking {
        val json = """{"@type":"Recipe","name":"Toast","recipeIngredient":["1 slice bread"]}"""
        assertEquals("Toast", RecipeImporter.paste(json).withDeviceReading(model).draft.title)
        val url = "https://example.org/toast"
        val html = """<script type="application/ld+json">$json</script>"""
        assertFalse(RecipeImporter.page(html, url)!!.withDeviceReading(model).assisted)
        assertEquals(0, model.calls)
        val fallback = "<h1>Toast</h1><p>Ingredients</p><p>1 slice bread</p><p>Method</p><p>Toast.</p><p>Comments</p><p>Private review</p>"
        model.answer = {
            assertFalse(it.contains("Private review") || it.contains("example.org"))
            """{"title":0,"summary":[],"ingredients":[[2]],"steps":[[4]]}"""
        }
        val result = RecipeImporter.page(fallback, url)!!.withDeviceReading(model)
        assertTrue(result.assisted)
        assertEquals(url, result.draft.sourceURL)
        assertEquals("Toast", result.draft.title)
    }

    private val label = """FARM MILL
Rolled oats
Net weight 500 g
Keep in a cool dry place
Serving size 1/2 cup (40 g)
Calories 150
Total Fat 3g 4%
Total Carbohydrate 27 g
Dietary Fiber 4g
Sugars 1g
Protein 5 g
Sodium 80 mg"""
    private val extracted = """{"name":"Rolled oats","brand":"FARM MILL","category":"Grains & Rice","net":3,"storage":4,"serving":5,"nutrition":[6,7,8,9,10,11,12]}"""

    @Test fun labelQuantitiesComeFromPrintedRowsAndNormalizeToOneHundred() = runBlocking {
        model.answer = { extracted }
        val reading = readPackage(label, model)
        assertTrue(reading.assisted)
        assertEquals("Rolled oats", reading.name)
        assertEquals("Farm Mill", reading.brand)
        assertEquals("Grains & Rice", reading.category)
        assertEquals(PackageChoice(500.0, "g"), reading.amount)
        assertEquals(Place.Pantry, reading.place)
        assertEquals(mapOf(Nutrient.Energy to 375.0, Nutrient.Protein to 12.5, Nutrient.Fat to 7.5,
            Nutrient.Fiber to 10.0, Nutrient.Carbs to 67.5, Nutrient.Sugars to 2.5, Nutrient.Salt to 0.5),
            reading.nutrition)
        assertEquals(reading.nutrition, readPackage(label, null).nutrition)
        val split = label.replace("Protein 5 g", "Protein\n5 g")
        assertEquals(12.5, readPackage(split, model).nutrition[Nutrient.Protein])
        assertNull(readPackage("Bread\nNet carbs 7g\nProtein 5g", null).amount)
    }

    @Test fun labelIdentityCanUsePrintedRowsButNeverFactsOrAnInventedBrand() = runBlocking {
        val numbered = extracted.replace("\"Rolled oats\"", "2").replace("\"FARM MILL\"", "1")
        model.answer = { numbered }
        val item = readPackage(label, model)
        assertTrue(item.assisted)
        assertEquals("Rolled oats", item.name)
        assertEquals("Farm Mill", item.brand)
        model.answer = { numbered.replace("brand\":1", "brand\":0") }
        assertEquals("", readPackage(label, model).brand)
        val plain = readPackage(label, null)
        for (invalid in listOf("2", "3", "4", "5", "6", "500", "\"Made up\"")) {
            model.answer = { numbered.replace("brand\":1", "brand\":$invalid") }
            assertEquals(plain, readPackage(label, model))
        }
    }

    @Test fun labelIgnoresAmbiguousServingSizesMissingPrintedRowsAndInventedData() = runBlocking {
        for (answer in listOf(extracted.replace("Rolled oats", "Honey"), extracted.replace("FARM MILL", "Unprinted"),
            extracted.replace("\"net\":3", "\"net\":500"), extracted.replace("Grains & Rice", "Made up"),
            extracted.dropLast(1) + ""","calories":0}""")) {
            model.answer = { answer }
            assertEquals(readPackage(label, null), readPackage(label, model))
        }
        assertTrue(readPackage(label + "\nPer 100 g", null).nutrition.isEmpty())
        assertTrue(readPackage("Oats\nNet weight 400 g\nProtein 4 g", null).nutrition.isEmpty())
        val drink = readPackage("Milk\nPer 100 ml\nEnergy 140 kJ\nSodium 30 mg\nProtein 4g\nAdded sugars 2g\nRefrigerate after opening", null)
        assertTrue(drink.liquid)
        assertEquals(mapOf(Nutrient.Salt to 0.1, Nutrient.Protein to 4.0), drink.nutrition)
        assertNull(drink.place)
        assertEquals("100ml", JSONObject(drink.facts()!!).getString("nutritionBasis"))
    }

    @Test fun scannedNutritionSurvivesOfflineReopenAndCloudRoundTripWithoutChangingAnotherBatch() {
        val app = RuntimeEnvironment.getApplication()
        val key = HouseholdKey(newId(), newId(), TEST_ZONE, true, "development")
        val original = Food(name = "Rolled oats", nutritionJSON = """{"energyKcal":100,"other":42}""")
        val scanned = Food(name = original.name, foodFactsJSON = runBlocking { readPackage(label, null) }.facts())
        KitchenStore(app, key).use { db -> db.save(original); db.saveEdit(scanned) }
        KitchenStore(app, key).use { db ->
            assertEquals(original, db.items().single { it.id == original.id })
            val saved = db.items().single { it.id == scanned.id }
            assertEquals(375.0, saved.effectiveNutrition()[Nutrient.Energy])
            val roundTrip = CloudRecords.toFood(CloudRecords.food(saved))
            assertEquals(saved.foodFactsJSON, roundTrip.foodFactsJSON)
            assertNull(roundTrip.nutritionJSON)
        }
    }
}
