import Foundation
import Testing
@testable import SousChef

/// Hands-free cooking: what Siri reads for each page of cook mode, and Siri
/// turning the page without cook mode on screen.
@MainActor
struct CookStepIntentTests {
    private let now = Date(timeIntervalSinceReferenceDate: 800_000_000)

    private func recipe() -> Recipe {
        let recipe = Recipe(title: "Lemon Rice")
        recipe.ingredients = [Ingredient(name: "Rice", quantity: 1, unit: "cup"), Ingredient(name: "Lemon", quantity: 1, unit: "each")]
        recipe.steps = [RecipeStep(text: "Simmer the rice for 15 minutes."), RecipeStep(text: "Stir in the lemon juice.")]
        return recipe
    }

    @Test func readsTheStepWithItsPlace() {
        let speech = CookStepSpeech(recipe: recipe(), page: 1, timers: [], now: now)
        #expect(speech.full == "Step 1 of 2. Simmer the rice for 15 minutes.")
        #expect(speech.supporting == "Step 1 of 2")
    }

    @Test func readsTheIngredientsBeforeTheFirstStep() {
        let speech = CookStepSpeech(recipe: recipe(), page: 0, timers: [], now: now)
        #expect(speech.full == "For Lemon Rice you need Rice and Lemon.")
        #expect(speech.supporting == "Ingredients")
    }

    @Test func saysWhenTheLastStepIsDone() {
        let speech = CookStepSpeech(recipe: recipe(), page: 3, timers: [], now: now)
        #expect(speech.full == "That was the last step of Lemon Rice. Open Sous Chef to update your pantry.")
    }

    @Test func addsRunningTimersSoonestFirst() {
        let rice = CookTimer(label: "Rice", seconds: 900, started: now.addingTimeInterval(-630))
        let oven = CookTimer(label: "Oven", seconds: 3600, started: now)
        let speech = CookStepSpeech(recipe: recipe(), page: 2, timers: [oven, rice], now: now)
        #expect(speech.full == "Step 2 of 2. Stir in the lemon juice. Your Rice timer has 4 minutes, 30 seconds left. Your Oven timer has 1 hour left.")
    }

    @Test func turningThePageFromOutsideCookModeIsSavedAndAnnounced() throws {
        let suite = "cook-step-tests-\(UUID().uuidString)"
        let defaults = try #require(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        let store = CookSessionStore(defaults: defaults, now: { self.now }, syncAlerts: { _, _ in })

        #expect(store.turn(to: 1) == nil)
        store.start(CookSession(recipeID: UUID(), recipeTitle: "Lemon Rice", stepCount: 2, scale: 1))
        let edits = store.outsideEdits

        #expect(store.turn(to: 1)?.progress.page == 1)
        #expect(store.outsideEdits == edits + 1)
        // Past the end stops at finishing up, before the start at the ingredients.
        #expect(store.turn(to: 9)?.progress.page == 3)
        #expect(store.turn(to: -2)?.progress.page == 0)
        // Staying put isn't an edit cook mode has to take up.
        let settled = store.outsideEdits
        store.turn(to: 0)
        #expect(store.outsideEdits == settled)
        // A relaunch picks up the page Siri turned to.
        store.turn(to: 2)
        let relaunched = CookSessionStore(defaults: defaults, now: { self.now }, syncAlerts: { _, _ in })
        #expect(relaunched.session?.progress.page == 2)
    }
}
