import AuthenticationServices
import Foundation
import Testing
@testable import SousChef

struct UnitTests {
    @Test func convertsBetweenCompatibleUnits() {
        #expect(Units.convert(1, from: "kg", to: "g") == 1000)
        #expect(abs(Units.convert(1, from: "cup", to: "ml")! - 236.588) < 0.001)
        #expect(Units.convert(2, from: "tablespoons", to: "tbsp") == 2)
        #expect(Units.convert(1, from: "cup", to: "g") == nil)
        #expect(Units.convert(3, from: "banana", to: "banana") == 3)
    }

    @Test func parsesAmounts() {
        #expect(Units.parseAmount("1 1/2") == 1.5)
        #expect(Units.parseAmount("½") == 0.5)
        #expect(Units.parseAmount("1½") == 1.5)
        #expect(Units.parseAmount("0,5") == 0.5)
        #expect(Units.parseAmount("x") == nil)
    }

    @Test func formatsAmounts() {
        #expect(Units.amount(1.5, "cup") == "1½ cup")
        #expect(Units.amount(4, "each") == "4")
        #expect(Units.amount(nil, "to taste") == "to taste")
    }
}

struct CookingPlannerTests {
    private func stock(_ name: String, _ quantity: Double, _ unit: String, expires: Int? = nil) -> StockLine {
        StockLine(id: UUID(), name: name, quantity: quantity, unit: unit, expiresOn: expires.map { Date(timeIntervalSinceNow: Double($0) * 86_400) })
    }

    @Test func deductsAcrossUnitsAndReportsShortages() {
        let pasta = stock("Pasta", 0.5, "kg")
        let plan = CookingPlanner.plan(
            ingredients: [Ingredient(name: "pasta", quantity: 200, unit: "g"), Ingredient(name: "Basil", quantity: 1, unit: "bunch")],
            stock: [pasta])
        #expect(plan.deductions.count == 1)
        #expect(abs(plan.deductions[0].remaining - 0.3) < 0.000001)
        #expect(plan.missingIngredients == [.init(name: "Basil", quantity: 1, unit: "bunch")])
        #expect(plan.availableCount == 1)
    }

    @Test func usesSoonestExpiringBatchFirst() {
        let late = stock("Milk", 1, "l", expires: 10)
        let soon = stock("Milk", 1, "l", expires: 1)
        let plan = CookingPlanner.plan(ingredients: [Ingredient(name: "Milk", quantity: 500, unit: "ml")], stock: [late, soon])
        #expect(plan.deductions.map(\.id) == [soon.id])
    }

    @Test func skipsToTasteAndFlagsUnknownAmounts() {
        let plan = CookingPlanner.plan(
            ingredients: [Ingredient(name: "Salt", unit: "to taste"), Ingredient(name: "Eggs")],
            stock: [stock("Eggs", 6, "each")])
        #expect(plan.checks.map(\.name) == ["Eggs"])
        #expect(plan.missingIngredients.isEmpty)
        #expect(plan.deductions.isEmpty)
    }

    @Test func flagsIncomparableUnitsForManualCheck() {
        let plan = CookingPlanner.plan(ingredients: [Ingredient(name: "Butter", quantity: 2, unit: "tbsp")], stock: [stock("Butter", 1, "stick")])
        #expect(plan.checks.count == 1)
        #expect(plan.missingIngredients.isEmpty)
    }

    @Test func aFullerPantryNameCountsAsTheIngredient() {
        let eggs = stock("Pasture Raised Brown Eggs", 12, "each")
        let plan = CookingPlanner.plan(ingredients: [Ingredient(name: "Eggs", quantity: 4, unit: "each")], stock: [eggs])
        #expect(plan.isReady)
        #expect(plan.deductions == [.init(id: eggs.id, name: eggs.name, quantity: 4, unit: "each", remaining: 8)])
        // Another food that shares a word isn't a match.
        let noodles = CookingPlanner.plan(ingredients: [Ingredient(name: "Eggs", quantity: 2, unit: "each")], stock: [stock("Egg noodles", 1, "each")])
        #expect(noodles.missingIngredients.map(\.name) == ["Eggs"])
    }

    @Test func usesTheExactNameFirstThenAFullerOneEvenWhenTheExactOneIsOut() {
        let brown = stock("Pasture Raised Brown Eggs", 12, "each", expires: 1)
        let out = CookingPlanner.plan(ingredients: [Ingredient(name: "Eggs", quantity: 4, unit: "each")], stock: [stock("Eggs", 0, "each"), brown])
        #expect(out.isReady)
        #expect(out.deductions.map(\.id) == [brown.id])
        let plain = stock("Eggs", 2, "each", expires: 30)
        let some = CookingPlanner.plan(ingredients: [Ingredient(name: "Eggs", quantity: 4, unit: "each")], stock: [brown, plain])
        #expect(Set(some.deductions.map { "\($0.name) \($0.quantity)" }) == ["Eggs 2.0", "Pasture Raised Brown Eggs 2.0"])
    }

    @Test func poolsFullerNamesOfTheSameFoodPartStockFirst() {
        let happy = stock("Happy Egg Free Range Eggs", 2, "each", expires: 1)
        let vital = stock("Vital Farms Pasture-Raised Eggs", 12, "each", expires: 30)
        let plan = CookingPlanner.plan(ingredients: [Ingredient(name: "Eggs", quantity: 4, unit: "each")], stock: [happy, vital])
        #expect(plan.isReady)
        #expect(Set(plan.deductions.map { "\($0.name) \($0.quantity)" }) == ["Happy Egg Free Range Eggs 2.0", "Vital Farms Pasture-Raised Eggs 2.0"])
        let whites = stock("Liquid egg whites", 1, "each", expires: 60)
        let whole = stock("Eggs", 12, "each", expires: 1)
        let fromWhites = CookingPlanner.plan(ingredients: [Ingredient(name: "egg whites", quantity: 4, unit: "each")], stock: [whole, whites])
        #expect(fromWhites.isReady)
        #expect(Set(fromWhites.deductions.map { "\($0.name) \($0.quantity)" }) == ["Liquid egg whites 1.0", "Eggs 3.0"])
    }

    @Test func cracksEachEggOnceForItsYolkAndWhite() {
        let parts = [Ingredient(name: "egg yolks", quantity: 3, unit: "each"), Ingredient(name: "egg whites", quantity: 2, unit: "each")]
        let plenty = CookingPlanner.plan(ingredients: parts, stock: [stock("Pasture Raised Brown Eggs", 12, "each")])
        #expect(plenty.isReady)
        #expect(plenty.deductions.map(\.quantity) == [3])
        let justEnough = CookingPlanner.plan(ingredients: parts, stock: [stock("Eggs", 3, "each")])
        #expect(justEnough.isReady)
        #expect(justEnough.availableCount == 2)
        // Flan: whole eggs and extra yolks.
        let flan = CookingPlanner.plan(ingredients: [Ingredient(name: "Eggs", quantity: 3, unit: "each"), Ingredient(name: "egg yolks", quantity: 2, unit: "each")],
                                       stock: [stock("Pasture Raised Brown Eggs", 12, "each")])
        #expect(flan.isReady)
        #expect(flan.deductions.map(\.quantity) == [5])
    }

    @Test func keepsTheOtherPartOfACrackedEggForTheSameFoodWithinOneMeal() {
        let egg = [stock("Eggs", 1, "each")]
        let duck = CookingPlanner.plan(ingredients: [Ingredient(name: "egg yolk", quantity: 1, unit: "each"), Ingredient(name: "duck egg white", quantity: 1, unit: "each")], stock: egg)
        #expect(duck.missingIngredients.map(\.name) == ["duck egg white"])
        let noodles = CookingPlanner.plan(ingredients: [Ingredient(name: "egg yolk", quantity: 1, unit: "each"), Ingredient(name: "egg yolk noodles", quantity: 1, unit: "each")], stock: egg)
        #expect(noodles.missingIngredients.map(\.name) == ["egg yolk noodles"])
        // Only a yolk or white is a part, a leftover keeps its unit, and liquid egg can't be separated.
        let ravioli = CookingPlanner.plan(ingredients: [Ingredient(name: "egg yolk ravioli", quantity: 2, unit: "each"), Ingredient(name: "egg whites", quantity: 2, unit: "each")],
                                          stock: [stock("Egg Ravioli", 10, "each"), stock("Eggs", 12, "each")])
        #expect(ravioli.deductions.first { $0.name == "Eggs" }?.quantity == 2)
        let slices = CookingPlanner.plan(ingredients: [Ingredient(name: "egg yolk", quantity: 1, unit: "each"), Ingredient(name: "egg whites", quantity: 1, unit: "slice")], stock: egg)
        #expect(slices.missingIngredients.map(\.name) == ["egg whites"])
        let liquid = CookingPlanner.plan(ingredients: [Ingredient(name: "egg yolk", quantity: 1, unit: "each")], stock: [stock("Liquid Whole Eggs", 1, "each")])
        #expect(liquid.missingIngredients.map(\.name) == ["egg yolk"])
        // Yolks linked to a carton of eggs leave its whites too.
        let vital = stock("Vital Farms Eggs", 12, "each", expires: 30)
        let linked = CookingPlanner.plan(ingredients: [Ingredient(name: "egg yolks", quantity: 3, unit: "each", mappingLabel: "Vital Farms Eggs"), Ingredient(name: "egg whites", quantity: 2, unit: "each")],
                                         stock: [stock("Happy Egg Eggs", 12, "each", expires: 1), vital])
        #expect(linked.isReady)
        #expect(linked.deductions.map { [$0.name: $0.quantity] } == [["Vital Farms Eggs": 3]])
        // A leftover only goes to a plain, unlinked line, and processed eggs aren't split.
        let linkedWhite = CookingPlanner.plan(ingredients: [Ingredient(name: "egg yolk", quantity: 1, unit: "each"), Ingredient(name: "egg white", quantity: 1, unit: "each", mappingLabel: "Carton Egg Whites")], stock: egg)
        #expect(linkedWhite.missingIngredients.map(\.name) == ["egg white"])
        let kosher = CookingPlanner.plan(ingredients: [Ingredient(name: "egg yolk", quantity: 1, unit: "each"), Ingredient(name: "kosher egg white", quantity: 1, unit: "each")], stock: egg)
        #expect(kosher.missingIngredients.map(\.name) == ["kosher egg white"])
        let brine = CookingPlanner.plan(ingredients: [Ingredient(name: "egg white", quantity: 1, unit: "each")], stock: [stock("Eggs in Brine, Hard-Boiled", 1, "each")])
        #expect(brine.missingIngredients.map(\.name) == ["egg white"])
        // A leftover goes to any line its eggs could have filled.
        let fresh = CookingPlanner.plan(ingredients: [Ingredient(name: "fresh egg yolks", quantity: 3, unit: "each"), Ingredient(name: "egg whites", quantity: 2, unit: "each")],
                                        stock: [stock("Farm Fresh Eggs", 12, "each")])
        #expect(fresh.deductions.map(\.quantity) == [3])
        let kosherEggs = CookingPlanner.plan(ingredients: [Ingredient(name: "kosher egg yolks", quantity: 3, unit: "each"), Ingredient(name: "kosher egg whites", quantity: 2, unit: "each")],
                                             stock: [stock("Kosher Eggs", 3, "each")])
        #expect(kosherEggs.missingIngredients.isEmpty)
        // Both parts linked to the same carton crack each egg once.
        let bothLinked = CookingPlanner.plan(ingredients: [Ingredient(name: "egg yolks", quantity: 2, unit: "each", mappingLabel: "Eggs"), Ingredient(name: "egg whites", quantity: 2, unit: "each", mappingLabel: "Eggs")],
                                             stock: [stock("Eggs", 2, "each")])
        #expect(bothLinked.missingIngredients.isEmpty)
        let kosherLinked = CookingPlanner.plan(ingredients: [Ingredient(name: "kosher egg yolks", quantity: 3, unit: "each", mappingLabel: "Eggs"), Ingredient(name: "egg whites", quantity: 2, unit: "each")],
                                               stock: [stock("Eggs", 12, "each")])
        #expect(kosherLinked.deductions.map(\.quantity) == [3])
        // Leftovers go out in the order the eggs were drawn, every time.
        for _ in 0..<5 {
            let mixed = CookingPlanner.plan(ingredients: [Ingredient(name: "egg yolks", quantity: 2, unit: "each"), Ingredient(name: "egg white", quantity: 1, unit: "each"), Ingredient(name: "kosher egg white", quantity: 1, unit: "each")],
                                            stock: [stock("Farm Fresh Eggs", 1, "each", expires: 1), stock("Kosher Eggs", 1, "each", expires: 30)])
            #expect(mixed.missingIngredients.isEmpty)
        }
        // Half a yolk still takes a whole egg, and JUST Egg can't be separated.
        let half = CookingPlanner.plan(ingredients: [Ingredient(name: "egg yolks", quantity: 1.5, unit: "each")], stock: [stock("Eggs", 2, "each")])
        #expect(half.deductions.map(\.quantity) == [2])
        let just = CookingPlanner.plan(ingredients: [Ingredient(name: "egg yolk", quantity: 1, unit: "each", mappingLabel: "JUST Egg"), Ingredient(name: "egg white", quantity: 1, unit: "each", mappingLabel: "JUST Egg")],
                                       stock: [stock("JUST Egg", 1, "each")])
        #expect(just.missingIngredients.map(\.name) == ["egg white"])
        // A rounded-up egg's spare part fills a later line of that part, and only intact shells are cracked.
        let spare = CookingPlanner.plan(ingredients: [Ingredient(name: "egg yolks", quantity: 1.5, unit: "each"), Ingredient(name: "egg yolks", quantity: 0.5, unit: "each")], stock: [stock("Eggs", 12, "each")])
        #expect(spare.deductions.map(\.quantity) == [2])
        let halfShell = CookingPlanner.plan(ingredients: [Ingredient(name: "egg yolk", quantity: 0.5, unit: "each")], stock: [stock("Eggs", 0.5, "each")])
        #expect(halfShell.missingIngredients.map(\.name) == ["egg yolk"])
        // Linked lines don't crack eggs that aren't for baking.
        let scotch = CookingPlanner.plan(ingredients: [Ingredient(name: "egg yolks", quantity: 2, unit: "each", mappingLabel: "Scotch Eggs"), Ingredient(name: "egg whites", quantity: 2, unit: "each", mappingLabel: "Scotch Eggs")],
                                         stock: [stock("Scotch Eggs", 2, "each")])
        #expect(scotch.missingIngredients.map(\.name) == ["egg whites"])
        // What an imported note asks for counts too.
        let beef = CookingPlanner.plan(ingredients: [Ingredient(name: "beef", quantity: 1, unit: "lb", note: "cubed")], stock: [stock("Ground Beef", 2, "lb")])
        #expect(beef.deductions.isEmpty)
        let separated = CookingPlanner.plan(ingredients: [Ingredient(name: "eggs", quantity: 4, unit: "each", note: "large; separated")], stock: [stock("Liquid Whole Eggs", 12, "each")])
        #expect(separated.deductions.isEmpty)
        // An exact name has to fit the note too, and a "not" in the note rules a word out.
        let cooked = stock("Cooked Shrimp", 2, "lb")
        // In a note, "cooked and crumbled" is a step: an exact name still counts, but stock labelled raw doesn't.
        #expect(!CookingPlanner.plan(ingredients: [Ingredient(name: "bacon", quantity: 1, unit: "lb", note: "cooked and crumbled")], stock: [stock("Bacon", 2, "lb")]).deductions.isEmpty)
        #expect(CookingPlanner.plan(ingredients: [Ingredient(name: "shrimp", quantity: 1, unit: "lb", note: "cooked")], stock: [stock("Large Raw Shrimp", 2, "lb")]).deductions.isEmpty)
        // An exact name is checked only against what the note adds.
        #expect(CookingPlanner.plan(ingredients: [Ingredient(name: "pickled eggs", quantity: 2, unit: "each", note: "sliced")], stock: [stock("Pickled Eggs", 6, "each")]).isReady)
        #expect(CookingPlanner.plan(ingredients: [Ingredient(name: "tomatoes", quantity: 2, unit: "each", note: "diced")], stock: [stock("Fresh Tomatoes", 6, "each")]).missingIngredients.isEmpty)
        #expect(CookingPlanner.plan(ingredients: [Ingredient(name: "raw shrimp", quantity: 1, unit: "lb", note: "not pre-cooked")], stock: [stock("Raw Shrimp", 2, "lb")]).missingIngredients.isEmpty)
        #expect(!CookingPlanner.plan(ingredients: [Ingredient(name: "canned chicken", quantity: 1, unit: "lb", note: "in water, drained")], stock: [stock("Canned chicken", 2, "lb")]).deductions.isEmpty)
        // An exact name's own words don't clash with its note, "or" offers alternatives, and a negated note never lets stock in.
        #expect(CookingPlanner.plan(ingredients: [Ingredient(name: "fresh spinach", quantity: 1, unit: "lb", note: "cooked and drained")], stock: [stock("Fresh spinach", 2, "lb")]).missingIngredients.isEmpty)
        #expect(CookingPlanner.plan(ingredients: [Ingredient(name: "blueberries", quantity: 1, unit: "lb", note: "fresh or frozen")], stock: [stock("Frozen blueberries", 2, "lb")]).missingIngredients.isEmpty)
        #expect(CookingPlanner.plan(ingredients: [Ingredient(name: "chicken breast", quantity: 1, unit: "lb", note: "not packed in water")], stock: [stock("Chicken Breast in Water", 2, "lb")]).deductions.isEmpty)
        #expect(CookingPlanner.plan(ingredients: [Ingredient(name: "milk", quantity: 1, unit: "cup", note: "lactose-free")], stock: [stock("Milk", 4, "cup")]).deductions.isEmpty)
        #expect(CookingPlanner.plan(ingredients: [Ingredient(name: "raw shrimp", quantity: 1, unit: "lb", note: "not cooked")], stock: [cooked]).deductions.isEmpty)
        // Monday's yolks don't leave whites for Tuesday: cooking Monday uses the eggs up.
        let week = MealPlanner.shortages(for: [[Ingredient(name: "egg yolks", quantity: 3, unit: "each")], [Ingredient(name: "egg whites", quantity: 2, unit: "each")]],
                                         stock: [stock("Eggs", 3, "each")])
        #expect(week.missingIngredients.map(\.name) == ["egg whites"])
    }

    @Test func usesWholeEggsForWeighedYolksOnlyByHand() {
        let plan = CookingPlanner.plan(ingredients: [Ingredient(name: "egg yolks", quantity: 100, unit: "g")], stock: [stock("Eggs", 100, "g")])
        #expect(plan.deductions.isEmpty)
        #expect(plan.missingIngredients.map(\.name) == ["egg yolks"])
    }

    @Test func looksNoFurtherWhenTheExactNameHasEnough() {
        let eggs = stock("Eggs", 12, "each", expires: 14)
        let plan = CookingPlanner.plan(ingredients: [Ingredient(name: "Eggs", quantity: 2, unit: "each")], stock: [stock("Liquid eggs", 16, "oz", expires: 4), eggs])
        #expect(plan.isReady)
        #expect(plan.deductions.map(\.id) == [eggs.id])
    }

    @Test func keepsAChosenPantryLinkExact() {
        let plan = CookingPlanner.plan(ingredients: [Ingredient(name: "Eggs", quantity: 2, unit: "each", mappingLabel: "Chicken eggs")],
                                       stock: [stock("Pasture Raised Eggs", 12, "each")])
        #expect(plan.deductions.isEmpty)
        #expect(plan.missingIngredients.map(\.name) == ["Eggs"])
    }

    @Test func honorsIngredientMapping() {
        let plan = CookingPlanner.plan(ingredients: [Ingredient(name: "cheese", quantity: 50, unit: "g", mappingLabel: "Cheddar")],
                                       stock: [stock("Cheddar", 200, "g")])
        #expect(plan.isReady)
        #expect(plan.deductions.first?.remaining == 150)
    }

    @Test(arguments: [453.0, 454.0])
    func usesWholePackWithinConversionTolerance(grams: Double) {
        let plan = CookingPlanner.plan(ingredients: [Ingredient(name: "Beef", quantity: grams, unit: "g")], stock: [stock("Beef", 1, "lb")])
        #expect(plan.isReady)
        #expect(plan.deductions.first?.remaining == 0)
    }

    @Test func usesWholeCupForMetricVolume() {
        let plan = CookingPlanner.plan(ingredients: [Ingredient(name: "Milk", quantity: 240, unit: "ml")], stock: [stock("Milk", 1, "cup")])
        #expect(plan.isReady)
        #expect(plan.deductions.first?.remaining == 0)
    }

    @Test func leavesRestOutsideConversionTolerance() {
        let plan = CookingPlanner.plan(ingredients: [Ingredient(name: "Beef", quantity: 400, unit: "g")], stock: [stock("Beef", 1, "lb")])
        #expect(plan.isReady)
        #expect(abs((plan.deductions.first?.remaining ?? 0) - 53.592 / 453.592) < 0.000001)
    }

    @Test func keepsSameUnitAmountsExact() {
        let plan = CookingPlanner.plan(ingredients: [Ingredient(name: "Flour", quantity: 99.5, unit: "g")], stock: [stock("Flour", 100, "g")])
        #expect(plan.isReady)
        #expect(abs((plan.deductions.first?.remaining ?? 0) - 0.5) < 0.000001)
    }

    @Test func warnsWhenAnIncomparableBatchExpiresFirst() {
        let bunch = stock("Cilantro", 1, "bunch", expires: 1)
        let grams = stock("Cilantro", 50, "g")
        let plan = CookingPlanner.plan(ingredients: [Ingredient(name: "Cilantro", quantity: 10, unit: "g")], stock: [bunch, grams])
        #expect(plan.deductions.map(\.id) == [grams.id])
        #expect(plan.deductions.first?.remaining == 40)
        #expect(plan.missingIngredients.isEmpty)
        #expect(plan.availableCount == 1)
        #expect(plan.checks.count == 1)
        let date = bunch.expiresOn!.formatted(date: .abbreviated, time: .omitted)
        #expect(plan.checks.first?.reason == "The 1 bunch expiring \(date) can't be compared with the recipe's g, so later stock is used instead. Use the expiring one if you can and adjust the pantry by hand.")
    }

    @Test func staysQuietWhenTheIncomparableBatchExpiresLater() {
        let plan = CookingPlanner.plan(ingredients: [Ingredient(name: "Cilantro", quantity: 10, unit: "g")],
                                       stock: [stock("Cilantro", 1, "bunch", expires: 5), stock("Cilantro", 50, "g", expires: 1)])
        #expect(plan.isReady)
        #expect(plan.deductions.first?.remaining == 40)
    }
}

struct IngredientParserTests {
    @Test(arguments: [
        ("2 cups flour, sifted", "flour", 2.0, "cups", "sifted"),
        ("1 1/2 tsp salt", "salt", 1.5, "tsp", nil),
        ("½ cup milk", "milk", 0.5, "cup", nil),
        ("200g spaghetti", "spaghetti", 200.0, "g", nil),
        ("3 large eggs", "eggs", 3.0, "each", "large"),
        ("1 (14 oz) can tomatoes", "tomatoes", 1.0, "can", "14 oz"),
    ] as [(String, String, Double, String, String?)])
    func parsesLines(line: String, name: String, quantity: Double, unit: String, note: String?) {
        let parsed = IngredientParser.parse(line)
        #expect(parsed.name == name)
        #expect(parsed.quantity == quantity)
        #expect(parsed.unit == unit)
        #expect(parsed.note == note)
    }

    @Test func keepsRangesAsNotes() {
        let parsed = IngredientParser.parse("2-3 cloves garlic")
        #expect(parsed.name == "garlic")
        #expect(parsed.quantity == nil)
        #expect(parsed.note == "2–3 cloves")
    }

    @Test func neverInventsAmounts() {
        let parsed = IngredientParser.parse("Salt and pepper, to taste")
        #expect(parsed.quantity == nil)
        #expect(parsed.name == "Salt and pepper")
    }
}

struct RecipeImporterTests {
    @Test func readsSchemaOrgRecipes() throws {
        let html = """
        <html><head><title>Best Pancakes | Site</title>
        <script type="application/ld+json">{"@context":"https://schema.org","@graph":[{"@type":"WebPage"},{"@type":"Recipe","name":"Fluffy Pancakes",
        "description":"Light &amp; fluffy.","recipeYield":["4 servings"],"prepTime":"PT10M","cookTime":"PT15M",
        "recipeIngredient":["2 cups flour","2 eggs","1 1/2 cups milk"],
        "recipeInstructions":[{"@type":"HowToStep","text":"Mix everything."},{"@type":"HowToStep","text":"Fry in batches."}],
        "nutrition":{"calories":"320 kcal"},"keywords":"breakfast, sweet","image":["https://example.com/p.jpg"]}]}</script>
        </head><body></body></html>
        """
        let result = try #require(RecipeImporter.fromHTML(html, pageURL: URL(string: "https://www.example.com/pancakes")!))
        #expect(result.recipe.title == "Fluffy Pancakes")
        #expect(result.recipe.summary == "Light & fluffy.")
        #expect(result.recipe.servings == 4)
        #expect(result.recipe.totalTimeMinutes == 25)
        #expect(result.recipe.ingredients.count == 3)
        #expect(result.recipe.ingredients[2].quantity == 1.5)
        #expect(result.recipe.steps.map(\.text) == ["Mix everything.", "Fry in batches."])
        #expect(result.recipe.caloriesKcal == 320)
        #expect(result.recipe.tags == ["breakfast", "sweet"])
        #expect(result.photoURL?.absoluteString == "https://example.com/p.jpg")
    }

    @Test func readsPastedRecipeJSON() throws {
        let json = """
        ```json
        {
          "@context": "https://schema.org",
          "@type": "Recipe",
          "name": "Beef Skillet",
          "recipeYield": "3 servings",
          "totalTime": "PT40M",
          "recipeIngredient": ["1 lb ground beef", "3 medium potatoes, diced"],
          "recipeInstructions": [
            {"@type": "HowToStep", "name": "Preheat", "text": "Preheat the oven to 425°F."},
            {"@type": "HowToStep", "name": "Roast", "text": "Roast the potatoes."}
          ],
          "nutrition": {"@type": "NutritionInformation", "calories": "630 calories"},
          "recipeTips": ["Cut potatoes evenly."]
        }
        ```
        """
        let result = try #require(RecipeImporter.fromPastedJSON(json))
        #expect(result.recipe.title == "Beef Skillet")
        #expect(result.recipe.servings == 3)
        #expect(result.recipe.totalTimeMinutes == 40)
        #expect(result.recipe.ingredients.count == 2)
        #expect(result.recipe.steps.map(\.text) == ["Preheat the oven to 425°F.", "Roast the potatoes."])
        #expect(result.recipe.caloriesKcal == 630)
        #expect(result.recipe.notes == "Cut potatoes evenly.")
        #expect(result.recipe.sourceURL == nil)
        #expect(RecipeImporter.fromPastedJSON("Ingredients\n1 cup flour\nSteps\nMix.") == nil)
    }

    @Test func keepsStepsTheModelDropped() {
        var smart = RecipeDraft(title: "Biscuits")
        smart.ingredients = [Ingredient(name: "flour", quantity: 2, unit: "cups")]
        smart.steps = [RecipeStep(text: "Mix.")]
        var plain = RecipeDraft(title: "")
        plain.ingredients = [Ingredient(name: "flour", quantity: 2, unit: "cups")]
        plain.steps = [RecipeStep(text: "Mix."), RecipeStep(text: "Bake.")]
        let merged = RecipeTextReader.merged(smart: smart, plain: plain)
        #expect(merged.title == "Biscuits")
        #expect(merged.steps.map(\.text) == ["Mix.", "Bake."])
        #expect(RecipeTextReader.merged(smart: smart, plain: RecipeDraft()).steps.count == 1)
    }

    @Test func parsesDurations() {
        #expect(RecipeImporter.parseDuration("PT1H30M") == 90)
        #expect(RecipeImporter.parseDuration("P0DT45M") == 45)
        #expect(RecipeImporter.parseDuration("45 minutes") == nil)
        #expect(RecipeImporter.parseDuration("PT0M") == nil)
    }

    @Test func splitsInlineNumberedInstructions() {
        #expect(RecipeImporter.instructionLines("1. Mix. 2. Bake. 3. Serve.") == ["Mix.", "Bake.", "Serve."])
    }

    @Test func readsPlainTextRecipes() {
        let draft = RecipeTextReader.read("""
        Simple Omelette
        Serves 1
        Ingredients
        2 eggs
        10 g butter
        Instructions
        Whisk the eggs.
        Cook in butter for 3 minutes.
        """)
        #expect(draft.title == "Simple Omelette")
        #expect(draft.servings == 1)
        #expect(draft.ingredients.map(\.name) == ["eggs", "butter"])
        #expect(draft.steps.count == 2)
    }

    @Test func readsCookbookDetails() {
        let draft = RecipeTextReader.read("""
        Lemon Chicken
        Dairy-Free Gluten-Free
        SERVES 4 • PREP TIME: 10 MINUTES • COOK TIME: 25 MINUTES • TOTAL TIME: 35 MINUTES
        Ingredients
        4(6-ounce) chicken thighs, skin on
        For serving: chopped parsley, lemon wedges (optional)
        Instructions
        Roast the chicken.
        Nutrition per serving
        Protein: 31g
        Fat: 12g
        """)
        #expect(draft.servings == 4)
        #expect(draft.totalTimeMinutes == 35)
        #expect(draft.tags == ["dairy-free", "gluten-free"])
        #expect(draft.proteinGrams == 31)
        #expect(draft.fatGrams == 12)
        #expect(draft.ingredients.map(\.name) == ["chicken thighs", "chopped parsley, lemon wedges"])
        #expect(draft.ingredients[0].quantity == 4)
        #expect(draft.ingredients[0].note == "6-ounce; skin on")
        #expect(draft.ingredients[1].note == "for serving; optional")
        #expect(draft.steps.map(\.text) == ["Roast the chicken."])
    }
}

struct ScannedRecipeLayoutTests {
    private func block(_ text: String, x: Double, y: Double, width: Double, height: Double = 0.015) -> ScannedBlock {
        ScannedBlock(text: text, box: CGRect(x: x, y: y, width: width, height: 0.02), lineHeight: height)
    }

    /// A two-column cookbook page without section headings: ingredients on
    /// the left, the headnote and numbered method on the right.
    @Test func arrangesTwoColumnPages() {
        let page = [
            block("Dairy-Free", x: 0.07, y: 0.90, width: 0.07),
            block("Zest of 1 lemon", x: 0.07, y: 0.74, width: 0.19),
            block("¼ cup lemon juice", x: 0.07, y: 0.71, width: 0.19),
            block("4 chicken thighs", x: 0.07, y: 0.68, width: 0.2),
            block("Fresh parsley", x: 0.07, y: 0.65, width: 0.12),
            block("PER SERVING", x: 0.08, y: 0.11, width: 0.09),
            block("Protein: 31g", x: 0.08, y: 0.09, width: 0.08),
            block("30-MINUTE MAINS", x: 0.08, y: 0.03, width: 0.21),
            block("Lemon Chicken", x: 0.37, y: 0.81, width: 0.52, height: 0.038),
            block("SERVES 4 • TOTAL TIME: 35 MINUTES", x: 0.38, y: 0.78, width: 0.47),
            block("This is the bright, easy roast chicken I make on busy weeknights when everyone is hungry.", x: 0.38, y: 0.64, width: 0.56),
            block("1. Heat the oven to 220°C.", x: 0.38, y: 0.54, width: 0.53),
            block("2.", x: 0.38, y: 0.52, width: 0.02),
            block("Toss the chicken with the lemon and roast for 25 minutes.", x: 0.41, y: 0.515, width: 0.52),
            block("s. Scatter with parsley and serve.", x: 0.37, y: 0.27, width: 0.53),
            block("117", x: 0.9, y: 0.03, width: 0.02),
        ]
        let text = ScannedRecipeLayout.text(from: page)
        let draft = RecipeTextReader.read(text)
        #expect(draft.title == "Lemon Chicken")
        #expect(draft.summary?.hasPrefix("This is the bright") == true)
        #expect(draft.servings == 4)
        #expect(draft.totalTimeMinutes == 35)
        #expect(draft.tags == ["dairy-free"])
        #expect(draft.proteinGrams == 31)
        #expect(draft.ingredients.map(\.name) == ["Zest of 1 lemon", "lemon juice", "chicken thighs", "Fresh parsley"])
        #expect(draft.steps.map(\.text) == ["Heat the oven to 220°C.", "Toss the chicken with the lemon and roast for 25 minutes.", "Scatter with parsley and serve."])
        #expect(!text.contains("MAINS"))
    }

    /// A step number read on its own, without a period and after its step.
    @Test func attachesStepNumbersBesideTheirSteps() {
        let page = [
            block("Lemon Chicken", x: 0.1, y: 0.85, width: 0.5, height: 0.038),
            block("2 chicken thighs", x: 0.1, y: 0.75, width: 0.2),
            block("1 lemon", x: 0.1, y: 0.72, width: 0.1),
            block("1. Heat the oven to 220°C.", x: 0.1, y: 0.6, width: 0.6),
            block("Roast the chicken with the lemon for 25 minutes.", x: 0.14, y: 0.5, width: 0.6),
            block("2", x: 0.1, y: 0.51, width: 0.02),
            block("117", x: 0.9, y: 0.02, width: 0.02),
        ]
        let draft = RecipeTextReader.read(ScannedRecipeLayout.text(from: page))
        #expect(draft.steps.map(\.text) == ["Heat the oven to 220°C.", "Roast the chicken with the lemon for 25 minutes."])
    }

    @Test func dropsStepsWithoutWords() {
        let draft = RecipeTextReader.read("""
        Toast
        Ingredients
        1 slice bread
        Instructions
        1. Toast the bread.
        4.
        4
        """)
        #expect(draft.steps.map(\.text) == ["Toast the bread."])
    }
}

struct MiscTests {
    @Test func findsTimersInSteps() {
        #expect(CookTimer.durations(in: "Simmer for 10 minutes, then bake 1-2 hours.") == [600, 7200])
        #expect(CookTimer.durations(in: "Serve immediately.").isEmpty)
        #expect(CookTimer.clock(65) == "1:05")
        #expect(CookTimer.clock(600) == "10:00")
        #expect(CookTimer.clock(3700) == "1:01:40")
    }

    @Test func namesCookTimerAlarms() {
        #expect(CookTimerAlarms.title(for: CookTimer(label: "Rice", seconds: 600)) == "Rice is done")
        #expect(CookTimerAlarms.title(for: CookTimer(label: "Step 3", seconds: 60, customStep: 2)) == "Step 3 is done")
    }

    @Test func readsTheDuoPostureFromTheHingeAndFold() {
        #expect(FoldPosture.resolve(halfOpen: false, foldRunsAcross: false) == .flat)
        #expect(FoldPosture.resolve(halfOpen: false, foldRunsAcross: true) == .flat)
        #expect(FoldPosture.resolve(halfOpen: true, foldRunsAcross: false) == .book)
        #expect(FoldPosture.resolve(halfOpen: true, foldRunsAcross: true) == .laptop)
    }

    @Test func picksPaneLayoutFromTheWindowAndFold() {
        // Unfolded Duo held sideways, then upright; folded; a phone; an iPad.
        #expect(PaneLayout.resolve(size: CGSize(width: 951, height: 669), foldRunsAcross: false) == .sideBySide)
        #expect(PaneLayout.resolve(size: CGSize(width: 669, height: 951), foldRunsAcross: true) == .stacked)
        #expect(PaneLayout.resolve(size: CGSize(width: 466, height: 678), foldRunsAcross: true) == .single)
        #expect(PaneLayout.resolve(size: CGSize(width: 440, height: 956), foldRunsAcross: nil) == .single)
        #expect(PaneLayout.resolve(size: CGSize(width: 820, height: 1180), foldRunsAcross: nil) == .sideBySide)
        // A tall split-view window on an iPad has no fold to stack around.
        #expect(PaneLayout.resolve(size: CGSize(width: 678, height: 1032), foldRunsAcross: nil) == .single)
    }

    @Test func findsIngredientsInSteps() {
        let step = RecipeStep(text: "Toss the potatoes with olive oil, zest a lemon and add the berries.")
        #expect(step.mentions(Ingredient(name: "Potatoes")))
        #expect(step.mentions(Ingredient(name: "Olive oil")))
        #expect(step.mentions(Ingredient(name: "Lemons")))
        #expect(step.mentions(Ingredient(name: "berry")))
        #expect(!step.mentions(Ingredient(name: "Garlic")))
        #expect(!RecipeStep(text: "Bring to a boil.").mentions(Ingredient(name: "Olive oil")))
        #expect(!step.mentions(Ingredient(name: "")))
    }

    @Test func detectsInsecureRemoteServers() throws {
        #expect(!ServerClient.isInsecureRemote(try ServerClient.normalize("192.168.1.20:3000")))
        #expect(!ServerClient.isInsecureRemote(try ServerClient.normalize("http://kitchen.local")))
        #expect(!ServerClient.isInsecureRemote(try ServerClient.normalize("http://nas.tail1234.ts.net")))
        #expect(!ServerClient.isInsecureRemote(try ServerClient.normalize("https://kitchen.example.com")))
        #expect(ServerClient.isInsecureRemote(try ServerClient.normalize("http://kitchen.example.com")))
    }

    @Test func readsSessionCookie() {
        #expect(ServerClient.cookieValue(in: "sous_chef_session=abc123; Path=/; HttpOnly") == "abc123")
        #expect(ServerClient.cookieValue(in: "other=1") == nil)
    }

    @Test func readsOpenFoodFactsNutrition() {
        let nutrition = Nutrition(json: ["energy-kcal_100g": 250, "proteins_100g": "7.5", "fat_100g": -1])
        #expect(nutrition.energyKcal == 250)
        #expect(nutrition.proteinG == 7.5)
        #expect(nutrition.fatG == nil)
    }

    @Test func picksTheProductBrand() {
        #expect(PantryPrefill.primaryBrand("Fairlife, The Coca-Cola Company") == "Fairlife")
        #expect(PantryPrefill.primaryBrand("Wild Fork") == "Wild Fork")
    }

    @Test func ignoresBinariesWithoutASignature() {
        #expect(Entitlements.fromCodeSignature(Data()) == nil)
        #expect(Entitlements.fromCodeSignature(Data(repeating: 0, count: 64)) == nil)
    }

    @Test func expiryShortcutsCountFromToday() {
        let week = ExpiryField.day(in: 7)
        #expect(Calendar.current.dateComponents([.day], from: Calendar.current.startOfDay(for: .now), to: week).day == 7)
    }

    @Test func expiryCalendarKeepsOpenWhileChangingMonthOrYear() {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "UTC")!
        func date(_ y: Int, _ m: Int, _ d: Int) -> Date { calendar.date(from: DateComponents(year: y, month: m, day: d))! }
        // Wheel scrolls keep the day of the month, or clamp it to a shorter month.
        #expect(!ExpiryField.isDayTap(from: date(2026, 11, 23), to: date(2026, 12, 23), calendar: calendar))
        #expect(!ExpiryField.isDayTap(from: date(2026, 11, 23), to: date(2027, 11, 23), calendar: calendar))
        #expect(!ExpiryField.isDayTap(from: date(2027, 1, 31), to: date(2027, 2, 28), calendar: calendar))
        // Tapping a different day, or the selected day again, closes the drawer.
        #expect(ExpiryField.isDayTap(from: date(2026, 11, 23), to: date(2026, 11, 28), calendar: calendar))
        #expect(ExpiryField.isDayTap(from: date(2026, 11, 23), to: date(2026, 12, 4), calendar: calendar))
        #expect(ExpiryField.isDayTap(from: date(2026, 11, 23), to: date(2026, 11, 23), calendar: calendar))
    }

    @Test func infersCategories() {
        #expect(OpenFoodFacts.inferCategory(["en:dairies", "en:cheeses"]) == "Dairy")
        #expect(OpenFoodFacts.inferCategory(["en:unknown"]) == "Other")
    }
}

@MainActor
struct KitchenTests {
    @Test func cookingOfflineDeductsAndAddsShortages() async {
        let kitchen = Kitchen(inMemory: true)
        let pasta = PantryItem(name: "Pasta", quantity: 200, unit: "g")
        kitchen.context.insert(pasta)
        var draft = RecipeDraft(title: "Pasta")
        draft.ingredients = [Ingredient(name: "Pasta", quantity: 200, unit: "g"), Ingredient(name: "Basil", quantity: 1, unit: "bunch")]
        let recipe = kitchen.save(draft)
        let result = await kitchen.cook(recipe, addMissing: true)
        #expect(result.addedToShopping == 1)
        #expect(kitchen.fetch(PantryItem.self).isEmpty)
        #expect(kitchen.fetch(ShoppingItem.self).map(\.name) == ["Basil"])
        // The pasta is now used up, so it is newly missing; repeating the
        // action afterwards tops up rather than doubling the list.
        #expect(kitchen.addShortages(for: recipe) == 1)
        #expect(kitchen.addShortages(for: recipe) == 0)
        #expect(Set(kitchen.fetch(ShoppingItem.self).map(\.name)) == ["Basil", "Pasta"])
    }

    @Test func stockingFillsPlaceholdersAndLeavesTombstones() {
        let kitchen = Kitchen(inMemory: true)
        let placeholder = PantryItem(name: "Rice", quantity: 0, unit: "kg")
        kitchen.context.insert(placeholder)
        let bought = ShoppingItem(name: "rice", quantity: 2, unit: "kg")
        bought.serverID = "shoppingListItems_1"
        bought.checked = true
        kitchen.context.insert(bought)
        kitchen.stock([Kitchen.Purchase(item: bought, quantity: 2, unit: "kg", location: .pantry, expiresOn: nil)])
        #expect(kitchen.fetch(PantryItem.self).count == 1)
        #expect(placeholder.quantity == 2)
        #expect(kitchen.fetch(ShoppingItem.self).isEmpty)
        #expect(kitchen.fetch(Tombstone.self).map(\.serverID) == ["shoppingListItems_1"])
    }

    @Test func exportRoundTripsThroughImport() throws {
        let kitchen = Kitchen(inMemory: true)
        var draft = RecipeDraft(title: "Soup")
        draft.ingredients = [Ingredient(name: "Water", quantity: 1, unit: "l")]
        draft.steps = [RecipeStep(text: "Boil.")]
        kitchen.save(draft)
        let data = try kitchen.exportRecipes()
        let other = Kitchen(inMemory: true)
        #expect(try other.importRecipes(from: data) == 1)
        let imported = try #require(other.fetch(Recipe.self).first)
        #expect(imported.title == "Soup")
        #expect(imported.ingredients.first?.unit == "l")
        #expect(imported.steps.map(\.text) == ["Boil."])
    }
}

struct CommunityModerationTests {
    private func recipe(_ id: String, title: String = "Tomato soup", author: DTO.CommunityRecipe.Author? = .init(id: "user_1", name: "Ada"),
                        steps: [String] = ["Simmer."]) -> DTO.CommunityRecipe {
        DTO.CommunityRecipe(id: id, title: title, description: nil, tags: nil, servings: nil, totalTimeMinutes: nil, sourceUrl: nil,
                            photoUrl: nil, photoDataUrl: nil, ingredients: [.init(name: "Tomato", quantity: 4, unit: nil, note: nil)],
                            steps: steps.map { .init(text: $0) }, author: author, createdAt: nil)
    }

    private func isolatedDefaults() -> UserDefaults {
        let suite = "SousChefTests.moderation.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suite)!
        defaults.removePersistentDomain(forName: suite)
        return defaults
    }

    @Test func filterMatchesWholeWordsCaseInsensitively() throws {
        let term = try #require(ContentFilter.terms.sorted().first)
        #expect(ContentFilter.isObjectionable("What a \(term.uppercased()) recipe!"))
        #expect(ContentFilter.isObjectionable("\(term)s everywhere"))
        #expect(!ContentFilter.isObjectionable("Scunthorpe shiitake cocktail"))
        #expect(!ContentFilter.isObjectionable("\(term)xyz"))
        #expect(ContentFilter.isObjectionable(recipe("r1", steps: ["Stir, then \(term)."])))
        #expect(!ContentFilter.isObjectionable(recipe("r2")))
    }

    @Test func guidelinesAcceptancePersists() {
        let defaults = isolatedDefaults()
        let moderation = CommunityModeration(defaults: defaults)
        #expect(!moderation.hasAcceptedGuidelines)
        moderation.acceptGuidelines()
        #expect(CommunityModeration(defaults: defaults).hasAcceptedGuidelines)
        #expect(defaults.integer(forKey: "community.guidelinesAccepted") == CommunityModeration.guidelinesVersion)
    }

    @Test func hidingAndUnhidingPersist() {
        let defaults = isolatedDefaults()
        let moderation = CommunityModeration(defaults: defaults)
        let soup = recipe("r1"), salad = recipe("r2", title: "Salad", author: .init(id: "user_2", name: "Grace"))
        moderation.hide(soup)
        #expect(moderation.visible([soup, salad]).map(\.id) == ["r2"])
        let reloaded = CommunityModeration(defaults: defaults)
        #expect(reloaded.hiddenRecipes == ["r1": "Tomato soup"])
        reloaded.unhide(id: "r1")
        #expect(CommunityModeration(defaults: defaults).visible([soup, salad]).count == 2)
    }

    @Test func blockingHidesEveryRecipeByTheAuthor() {
        let defaults = isolatedDefaults()
        let moderation = CommunityModeration(defaults: defaults)
        let ada = DTO.CommunityRecipe.Author(id: "user_1", name: "Ada")
        let recipes = [recipe("r1", author: ada), recipe("r2", author: ada), recipe("r3", author: .init(id: "user_2", name: "Ada"))]
        moderation.block(ada)
        // Same display name, different id: not blocked.
        #expect(moderation.visible(recipes).map(\.id) == ["r3"])
        let reloaded = CommunityModeration(defaults: defaults)
        #expect(reloaded.blockedAuthors == ["id:user_1": "Ada"])
        reloaded.unblock(key: "id:user_1")
        #expect(CommunityModeration(defaults: defaults).visible(recipes).count == 3)
    }

    @Test func blockingFallsBackToDisplayName() {
        let moderation = CommunityModeration(defaults: isolatedDefaults())
        moderation.block(.init(id: nil, name: "Anon Cook"))
        let sameName = DTO.CommunityRecipe.Author(id: nil, name: "anon cook")
        let withID = DTO.CommunityRecipe.Author(id: "user_9", name: "Anon Cook")
        #expect(moderation.isBlocked(sameName))
        #expect(moderation.isBlocked(withID) == false)
    }

    @Test func reportIncludesRecipeDetails() throws {
        let report = CommunityReport(recipe: recipe("r1"), reason: .spam, note: "  Links to a shop ", origin: "https://example.convex.site")
        #expect(report.subject == "Sous Chef community report: r1")
        #expect(report.body.contains("Title: Tomato soup"))
        #expect(report.body.contains("Author: Ada (user_1)"))
        #expect(report.body.contains("Reason: Spam or scam"))
        #expect(report.body.contains("Note: Links to a shop"))
        #expect(report.body.contains("Recipe link: https://example.convex.site/api/v1/recipes/r1"))
        let viaServer = CommunityReport(recipe: recipe("r1"), reason: .spam, note: "", origin: "http://kitchen.local:3000 (via companion server)")
        #expect(viaServer.recipeLink == "http://kitchen.local:3000/api/community/recipes/r1")
        let url = try #require(report.mailtoURL)
        #expect(url.absoluteString.hasPrefix("mailto:community@souschefkitchen.app?subject="))
    }
}

final class MemorySecretStore: SecretStore {
    var items: [String: Data] = [:]
    func read(_ account: String) -> Data? { items[account] }
    func write(_ data: Data, account: String) { items[account] = data }
    func delete(_ account: String) { items[account] = nil }
}

struct CommunityAccountTests {
    private func isolatedDefaults() -> UserDefaults {
        let name = "CommunityAccountTests.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: name)!
        defaults.removePersistentDomain(forName: name)
        return defaults
    }

    private let session = CommunitySession(token: "token-1", userID: "user_1", name: "Ada", appleUserID: "000123.abc", origin: "https://example.convex.site")

    @Test func noncesAreRandomAndHashedAsHex() {
        let nonce = AppleNonce.random()
        #expect(nonce.count == 32)
        #expect(nonce != AppleNonce.random())
        #expect(nonce.allSatisfy { $0.isLetter || $0.isNumber || $0 == "-" || $0 == "_" })
        #expect(AppleNonce.sha256("abc") == "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")
    }

    @Test func buildsTheAppleSessionRequest() throws {
        let request = try CommunityAPI.sessionRequest(URL(string: "https://example.convex.site")!, identityToken: "id.token.sig",
                                                      authorizationCode: "code", rawNonce: "raw", fullName: nil)
        #expect(request.url?.absoluteString == "https://example.convex.site/api/v1/apple/session")
        #expect(request.httpMethod == "POST")
        #expect(request.value(forHTTPHeaderField: "Authorization") == nil)
        let httpBody = try #require(request.httpBody)
        let body = try #require(JSONSerialization.jsonObject(with: httpBody) as? [String: Any])
        #expect(body["identityToken"] as? String == "id.token.sig")
        #expect(body["authorizationCode"] as? String == "code")
        #expect(body["nonce"] as? String == "raw")
        #expect(body["fullName"] == nil)
    }

    @Test func buildsThePublishPayload() throws {
        let snapshot = CommunitySnapshot(title: "  Tomato soup ", summary: " ", tags: ["quick", " "], servings: 4, totalTimeMinutes: 0,
                                         sourceURL: "javascript:alert(1)", photo: nil,
                                         ingredients: [Ingredient(name: "Tomatoes", quantity: 800, unit: "g", note: "ripe"), Ingredient(name: "  ")],
                                         steps: [RecipeStep(text: "Simmer."), RecipeStep(text: "")])
        let id = UUID()
        let payload = PublishPayload(id: nil, sourceKey: PublishPayload.sourceKey(for: id), snapshot: snapshot, visibility: "public")
        #expect(payload.sourceKey == PublishPayload.sourceKey(for: id))
        #expect(payload.sourceKey.range(of: "^[a-f0-9]{64}$", options: .regularExpression) != nil)

        let request = try CommunityAPI.request(URL(string: "https://example.convex.site")!, "api/v1/publish", token: "secret", body: payload)
        #expect(request.value(forHTTPHeaderField: "Authorization") == "Bearer secret")
        let data = try #require(request.httpBody)
        #expect(String(decoding: data, as: UTF8.self).contains("null") == false)
        let json = try #require(JSONSerialization.jsonObject(with: data) as? [String: Any])
        #expect(json["id"] == nil)
        #expect(json["visibility"] as? String == "public")
        let body = try #require(json["snapshot"] as? [String: Any])
        #expect(body["version"] as? Int == 1)
        #expect(body["title"] as? String == "Tomato soup")
        #expect(body["description"] == nil)
        #expect(body["tags"] as? [String] == ["quick"])
        #expect(body["servings"] as? Int == 4)
        #expect(body["totalTimeMinutes"] == nil)
        #expect(body["sourceUrl"] == nil)
        let ingredients = try #require(body["ingredients"] as? [[String: Any]])
        #expect(ingredients.count == 1)
        #expect(ingredients[0]["name"] as? String == "Tomatoes")
        #expect(ingredients[0]["note"] as? String == "ripe")
        #expect(ingredients[0]["id"] == nil)
        #expect((body["steps"] as? [[String: Any]])?.count == 1)
    }

    @Test func persistsTheSessionAndForgetsItOnSignOut() {
        let store = MemorySecretStore()
        let defaults = isolatedDefaults()
        let account = CommunityAccount(store: store, defaults: defaults, observeRevocation: false)
        #expect(account.isSignedIn == false)
        account.save(session)

        let relaunched = CommunityAccount(store: store, defaults: defaults, observeRevocation: false)
        #expect(relaunched.session == session)

        relaunched.signOut()
        #expect(relaunched.isSignedIn == false)
        #expect(store.items.isEmpty)
        #expect(CommunityAccount(store: store, defaults: defaults, observeRevocation: false).session == nil)
    }

    @Test func freshInstallIgnoresLeftoverKeychainSession() throws {
        let store = MemorySecretStore()
        store.write(try JSONEncoder().encode(session), account: "community.session")
        let account = CommunityAccount(store: store, defaults: isolatedDefaults(), observeRevocation: false)
        #expect(account.session == nil)
        #expect(store.items.isEmpty)
    }

    @Test func cancellingSignInShowsNoError() {
        #expect(CommunitySignInButton.message(for: ASAuthorizationError(.canceled)) == nil)
        #expect(CommunitySignInButton.message(for: ASAuthorizationError(.unknown)) != nil)
    }
}
