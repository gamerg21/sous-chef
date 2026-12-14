import AppIntents
import Foundation

// Hands-free cooking: with flour on their hands, a cook can ask for the next
// step, hear it read aloud, and hear how long their timers have left, whether
// cook mode is on screen or set aside. Apple's clock schemas would also make
// Sous Chef answer for alarms and stopwatches, so these stay custom intents.

nonisolated enum CookStepAction: String, AppEnum {
    case next, previous, current

    static let typeDisplayRepresentation: TypeDisplayRepresentation = "Cooking Step"
    static let caseDisplayRepresentations: [Self: DisplayRepresentation] = [
        .next: DisplayRepresentation(title: "Next", synonyms: ["Following", "Continue to the next"]),
        .previous: DisplayRepresentation(title: "Previous", synonyms: ["Last", "Go back a"]),
        .current: DisplayRepresentation(title: "Repeat", synonyms: ["Current", "Read the", "What's this"]),
    ]
}

struct CookStepIntent: AppIntent {
    static let title: LocalizedStringResource = "Read Cooking Step"
    static let description = IntentDescription("Reads the next, previous or current step of the recipe you're cooking, with how long your timers have left.")
    static let supportedModes: IntentModes = .background

    @Parameter(title: "Step", default: .next)
    var action: CookStepAction

    init() {}

    init(action: CookStepAction) {
        self.action = action
    }

    static var parameterSummary: some ParameterSummary {
        Summary("Read the \(\.$action) step")
    }

    @MainActor
    func perform() async throws -> some IntentResult & ProvidesDialog {
        let sessions = CookSessionStore.shared
        guard let session = sessions.session, let recipe = Kitchen.shared.recipe(id: session.recipeID) else {
            throw KitchenIntentError.notCooking
        }
        let page = switch action {
        case .next: session.progress.page + 1
        case .previous: session.progress.page - 1
        case .current: session.progress.page
        }
        let turned = sessions.turn(to: page) ?? session
        let speech = CookStepSpeech(recipe: recipe, page: turned.progress.page,
                                    timers: turned.runningTimers(at: .now), now: .now)
        return .result(dialog: IntentDialog(full: "\(speech.full)", supporting: "\(speech.supporting)"))
    }
}

/// What Siri says for a page of cook mode, kept apart from the intent so the
/// wording can be tested without running it.
struct CookStepSpeech {
    /// Everything, read aloud: the page and the timers.
    var full: String
    /// The shorter line shown above the page when the answer is on screen.
    var supporting: String

    init(recipe: Recipe, page: Int, timers: [CookTimer], now: Date) {
        let steps = recipe.steps
        let text: String
        if page <= 0 {
            let names = recipe.ingredients.map(\.name)
            text = names.isEmpty
                ? "\(recipe.title) has no ingredients listed."
                : "For \(recipe.title) you need \(Kitchen.spokenList(names, limit: 8))."
            supporting = "Ingredients"
        } else if page > steps.count {
            text = "That was the last step of \(recipe.title). Open Sous Chef to update your pantry."
            supporting = "Finishing up"
        } else {
            text = "Step \(page) of \(steps.count). \(steps[page - 1].text)"
            supporting = "Step \(page) of \(steps.count)"
        }
        full = ([text] + timers.sorted { $0.ends < $1.ends }.map { Self.sentence(for: $0, now: now) }).joined(separator: " ")
    }

    /// "Your Rice timer has 4 minutes, 30 seconds left."
    static func sentence(for timer: CookTimer, now: Date) -> String {
        let left = Duration.seconds(timer.remaining(at: now))
            .formatted(.units(allowed: [.hours, .minutes, .seconds], width: .wide, maximumUnitCount: 2))
        return "Your \(timer.label) timer has \(left) left."
    }
}

// MARK: Search

/// Searches the recipe library, under Apple's in-app search schema so Apple
/// Intelligence can send "find my curry recipes" straight to Sous Chef.
@available(iOS 27.0, *)
@AppIntent(schema: .system.searchInApp)
struct SearchRecipesIntent {
    var criteria: StringSearchCriteria

    @MainActor
    func perform() async throws -> some IntentResult {
        AppNavigator.shared.search(recipes: criteria.term)
        return .result()
    }
}
