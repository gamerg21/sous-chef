import Foundation
import Testing
@testable import SousChef

/// Recipe ingredients against pantry names, from the same case file as the
/// web's `tests/ingredient-match.test.ts`.
struct IngredientMatchTests {
    private struct Group: Decodable {
        struct Case: Decodable { var pantry: String; var recipe: String; var matches: Bool }
        var about: String
        var cases: [Case]
    }

    /// The simulator reads the repository's copy straight from disk.
    private static let fixture = URL(fileURLWithPath: #filePath)
        .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
        .appending(path: "tests/fixtures/ingredient-match-cases.json")

    @Test func matchesTheSharedCases() throws {
        let groups = try JSONDecoder().decode([Group].self, from: Data(contentsOf: Self.fixture))
        #expect(groups.flatMap(\.cases).count > 80)
        for group in groups {
            for item in group.cases {
                #expect(IngredientMatch.stock(item.pantry, covers: item.recipe) == item.matches,
                        "\(group.about): pantry \"\(item.pantry)\" for recipe \"\(item.recipe)\"")
            }
        }
    }
}
