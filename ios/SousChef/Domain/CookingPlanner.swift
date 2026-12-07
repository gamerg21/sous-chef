import Foundation

/// One deterministic allocation shared by the preview and the inventory
/// update. A line-for-line port of `src/lib/cooking-plan.ts`.
struct CookingPlan: Equatable {
    struct Missing: Equatable, Hashable { var name: String; var quantity: Double?; var unit: String? }
    struct Check: Equatable, Hashable { var name: String; var reason: String }
    struct Deduction: Equatable, Hashable { var id: UUID; var name: String; var quantity: Double; var unit: String; var remaining: Double }

    var missingIngredients: [Missing] = []
    var checks: [Check] = []
    var deductions: [Deduction] = []
    var availableCount = 0

    var isReady: Bool { missingIngredients.isEmpty && checks.isEmpty }
}

struct StockLine {
    var id: UUID
    var name: String
    var quantity: Double
    var unit: String
    var expiresOn: Date?
}

enum CookingPlanner {
    private static let epsilon = 0.000001
    /// Converted amounts within this share of a pantry item count as the whole item:
    /// 453 g or 454 g of a 1 lb pack, or 240 ml of a 1 cup carton, uses it up instead
    /// of leaving a sliver or asking for a little more. Only applies across units,
    /// where factors and recipes round.
    private static let conversionTolerance = 0.02

    /// `mealStarts`: where each meal after the first begins, when several are planned together.
    static func plan(ingredients: [Ingredient], stock: [StockLine], mealStarts: Set<Int> = []) -> CookingPlan {
        struct Remaining { var line: StockLine; var quantity: Double; let original: Double }
        var remaining = stock
            .map { Remaining(line: $0, quantity: $0.quantity, original: $0.quantity) }
            .sorted { ($0.line.expiresOn ?? .distantFuture) < ($1.line.expiresOn ?? .distantFuture) }
        var plan = CookingPlan()
        if ingredients.isEmpty {
            plan.checks.append(.init(name: "Recipe", reason: "This recipe has no ingredients. Add them before tracking inventory automatically."))
        }

        // Whites left from eggs cracked for yolks, and the other way round, within one meal, with the
        // pantry item they came from. `same` is the spare of the part used: 1.5 yolks cracks 2 eggs.
        var cracked: [(name: String, part: String, same: Bool, unit: String?, count: Double)] = []

        for (position, ingredient) in ingredients.enumerated() {
            if mealStarts.contains(position) { cracked.removeAll() }
            let note = ingredient.note ?? ""
            let unit = ingredient.unit ?? ""
            if note.range(of: #"\boptional\b|to taste"#, options: [.regularExpression, .caseInsensitive]) != nil
                || Units.find(unit)?.kind == .qualitative
                || unit.range(of: "^(to taste|as needed)$", options: [.regularExpression, .caseInsensitive]) != nil {
                continue
            }
            let wanted = normalizeName(ingredient.pantryName)
            // The same name first. When that's short, a fuller name for the same food too
            // ("Pasture Raised Brown Eggs" for "Eggs"); a pantry link the person chose stays exact.
            let linked = ingredient.mappingLabel?.isEmpty == false
            // An exact name still has to fit what the note asks for, unless the person linked it.
            let exact = remaining.indices.filter {
                normalizeName(remaining[$0].line.name) == wanted
                    && (linked || IngredientMatch.note(note, allows: remaining[$0].line.name, for: ingredient.pantryName))
            }
            let measured = ingredient.quantity.map { $0.isFinite && $0 > 0 } ?? false
            // A whole egg is one white and one yolk, but its weight isn't theirs.
            let counted = (ingredient.unit ?? "").isEmpty || Units.find(ingredient.unit)?.kind == .count
            let part = measured && counted ? IngredientMatch.part(of: ingredient.name) : nil
            var fromCracked = 0.0
            if let part, let quantity = ingredient.quantity {
                // The other part, from eggs this line could have used itself ("kosher egg white" needs kosher eggs),
                // or from the very item a linked line names.
                for index in cracked.indices where (cracked[index].part == part) == cracked[index].same
                    && Units.convert(1, from: cracked[index].unit, to: ingredient.unit) != nil
                    && (linked ? normalizeName(cracked[index].name) == normalizeName(ingredient.mappingLabel)
                               : IngredientMatch.isWholeFood(cracked[index].name, for: ingredient.name, note: note)) {
                    let use = min(Units.convert(cracked[index].count, from: cracked[index].unit, to: ingredient.unit)!, quantity - fromCracked)
                    cracked[index].count -= Units.convert(use, from: ingredient.unit, to: cracked[index].unit)!
                    fromCracked += use
                }
            }
            let onHand = exact.reduce(0.0) { $0 + (Units.convert(remaining[$1].quantity, from: remaining[$1].line.unit, to: ingredient.unit) ?? 0) }
            let short = if measured, let quantity = ingredient.quantity {
                onHand < quantity - fromCracked - epsilon
            } else {
                !exact.contains { remaining[$0].quantity > epsilon }
            }
            var loose: [Int] = []
            // Eggs a yolk line is linked to leave their whites too.
            var wholeFood = part != nil && linked ? exact.filter { IngredientMatch.isLinkedWholeFood(remaining[$0].line.name, for: ingredient.name) } : []
            if short, !linked {
                let found = IngredientMatch.loose(ingredient.pantryName, note: note,
                                                  among: remaining.indices.filter { remaining[$0].quantity > epsilon && !exact.contains($0) },
                                                  name: { remaining[$0].line.name })
                wholeFood = counted ? found.wholeFood : []
                loose = found.asWritten + wholeFood
            }
            let matchIndexes = exact + loose
            func addMissing(_ quantity: Double?) {
                plan.missingIngredients.append(.init(name: ingredient.name, quantity: quantity, unit: ingredient.unit))
            }
            guard let quantity = ingredient.quantity, quantity.isFinite, quantity > 0 else {
                plan.checks.append(.init(name: ingredient.name, reason: "Recipe amount is unspecified. Check it manually; inventory will not be deducted."))
                if !matchIndexes.contains(where: { remaining[$0].quantity > epsilon }) { addMissing(nil) }
                continue
            }
            var needed = quantity - fromCracked
            // Eggs cracked for this line, by pantry item in the order drawn: shells opened, and how much of this part is spare.
            var wholeTaken: [(name: String, shells: Double, spare: Double)] = []
            func took(_ index: Int, shells: Double, spare: Double) {
                let name = remaining[index].line.name
                if let known = wholeTaken.firstIndex(where: { $0.name == name }) {
                    wholeTaken[known].shells += shells
                    wholeTaken[known].spare += spare
                } else {
                    wholeTaken.append((name, shells, spare))
                }
            }
            let compatible = matchIndexes.filter { Units.convert(1, from: ingredient.unit, to: remaining[$0].line.unit) != nil }
            var drawnFrom: [Int] = []
            for index in compatible {
                if needed <= epsilon { break }
                if remaining[index].quantity > epsilon { drawnFrom.append(index) }
                if wholeFood.contains(index) {
                    // Eggs cracked for a yolk or white are whole shells, from the whole ones on hand: 1.5 yolks takes 2 eggs.
                    let intact = (Units.convert(remaining[index].quantity, from: remaining[index].line.unit, to: ingredient.unit)! + epsilon).rounded(.down)
                    let shells = min((needed - epsilon).rounded(.up), intact)
                    if shells <= 0 { continue }
                    remaining[index].quantity = max(0, remaining[index].quantity - Units.convert(shells, from: ingredient.unit, to: remaining[index].line.unit)!)
                    took(index, shells: shells, spare: max(0, shells - needed))
                    needed = max(0, needed - shells)
                    continue
                }
                let wanted = Units.convert(needed, from: ingredient.unit, to: remaining[index].line.unit)!
                if Units.find(ingredient.unit) != Units.find(remaining[index].line.unit),
                   abs(wanted - remaining[index].quantity) <= remaining[index].quantity * conversionTolerance {
                    remaining[index].quantity = 0
                    needed = 0
                    break
                }
                let taken = min(wanted, remaining[index].quantity)
                remaining[index].quantity -= taken
                needed -= Units.convert(taken, from: remaining[index].line.unit, to: ingredient.unit)!
            }
            if let part {
                for taken in wholeTaken {
                    cracked.append((taken.name, part, false, ingredient.unit, taken.shells))
                    if taken.spare > epsilon { cracked.append((taken.name, part, true, ingredient.unit, taken.spare)) }
                }
            }
            if needed > epsilon {
                let uncertain = matchIndexes.contains { remaining[$0].quantity > epsilon && Units.convert(1, from: ingredient.unit, to: remaining[$0].line.unit) == nil }
                let rounded = Double(String(format: "%.6g", needed)) ?? needed
                if uncertain {
                    plan.checks.append(.init(name: ingredient.name, reason: "Cannot compare the remaining \(Units.format(rounded)) \(ingredient.unit ?? "units") with the pantry units. Check and adjust that stock manually."))
                } else {
                    addMissing(rounded)
                }
            } else {
                plan.availableCount += 1
                // Stock goes soonest-expiring first, but a batch in units the recipe can't be compared with is skipped.
                // Expiry dates are calendar days, so compare days as the web's YYYY-MM-DD strings do.
                func day(_ date: Date) -> Date { Calendar.current.startOfDay(for: date) }
                let passedOver = matchIndexes.first { index in
                    guard let expires = remaining[index].line.expiresOn, remaining[index].quantity > epsilon, !compatible.contains(index) else { return false }
                    return drawnFrom.contains { other in remaining[other].line.expiresOn.map { day($0) > day(expires) } ?? true }
                }
                if let passedOver, let expires = remaining[passedOver].line.expiresOn {
                    let item = remaining[passedOver]
                    let amount = [Units.format(item.quantity), item.line.unit].filter { !$0.isEmpty }.joined(separator: " ")
                    plan.checks.append(.init(name: ingredient.name, reason: "The \(amount) expiring \(expires.formatted(date: .abbreviated, time: .omitted)) can't be compared with the recipe's \(ingredient.unit ?? "amount"), so later stock is used instead. Use the expiring one if you can and adjust the pantry by hand."))
                }
            }
        }
        plan.deductions = remaining
            .filter { $0.original - $0.quantity > epsilon }
            .map { .init(id: $0.line.id, name: $0.line.name, quantity: $0.original - $0.quantity, unit: $0.line.unit, remaining: $0.quantity) }
        return plan
    }
}
