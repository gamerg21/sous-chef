import Foundation
import Synchronization

/// Whether a pantry item is the food a recipe ingredient names when the two
/// names aren't the same: "Pasture Raised Brown Eggs, 12 ct" is the recipe's
/// "large eggs", but "Egg noodles" isn't "eggs" and "Garlic salt" isn't "salt".
///
/// The words are in `IngredientWords.json`, the same file the web app reads
/// as `ingredient-words.json`, and both match them the same way. Both run the
/// cases in `tests/fixtures/ingredient-match-cases.json`.
nonisolated enum IngredientMatch {
    /// The words that name a food, as stems; the words in it that can clash
    /// ("salted", "nonfat"); and what it's packed in or served with ("water"
    /// in "Tuna in water"), after `joiner`.
    struct Food: Equatable, Sendable {
        var words: [String]
        var flags: [String]
        var tail: [String]
        var joiner = ""
        var purpose: [String] = []
        /// What the recipe's note asks for, apart from the name's own `flags`.
        var noted: [String] = []
    }

    /// A pantry name's food: without amounts, packaging and descriptions.
    /// Nil when the word list didn't load, so only exact names match.
    static func pantryFood(_ name: String) -> Food? {
        guard lists.loaded else { return nil }
        return remember(pantryFoods, name) { food(name, side: .pantry) }
    }

    /// A recipe ingredient's food, most specific first: as written ("egg whites")
    /// and, for part of a food, the whole food ("egg"). Preparation is left out.
    static func recipeFoods(_ name: String, note: String = "") -> [Food] {
        guard lists.loaded else { return [] }
        return remember(recipeFoodLists, name + "\u{0}" + note) {
            // A note like "cubed" or "separated" asks for the same things the name would.
            let extra = note.isEmpty ? [] : found(lists.conflictPhrases, in: affirmed(replace(lists.sameAs, in: FoodWords.stems(note))))
            var part = food(name, side: .part), whole = food(name, side: .recipe)
            part.noted = extra
            whole.noted = extra
            // A part ends the name: "egg yolks", not "egg yolk ravioli".
            return part.words.last == whole.words.last ? [part] : [part, whole]
        }
    }

    /// The pantry food has every word of the recipe's, ends in the same food
    /// word, its extra words don't make it another food, it's packed in what
    /// the recipe says and isn't mixed with something else, and neither says something the other contradicts
    /// ("salted" for "unsalted").
    static func covers(_ stock: Food, _ recipe: Food) -> Bool {
        guard let last = recipe.words.last, stock.words.last == last, Set(stock.words).isSuperset(of: recipe.words) else { return false }
        guard Set(stock.words).subtracting(recipe.words).isDisjoint(with: lists.differentFoods) else { return false }
        if !recipe.tail.isEmpty, recipe.tail != stock.tail { return false }
        // "Diced tomatoes with green chilies" isn't plain diced tomatoes; "Peaches in syrup" are peaches.
        if recipe.tail.isEmpty, stock.joiner == "with" { return false }
        // Both say what they're for, so a brand like "Food for Life" isn't all that's compared.
        if !recipe.purpose.isEmpty, !stock.purpose.isEmpty, recipe.purpose != stock.purpose { return false }
        // "Eggs in brine, hard-boiled" aren't eggs to bake with.
        if stock.tail.contains(where: { lists.processed.contains($0) && !recipe.tail.contains($0) }) { return false }
        if ruledOut(stock, recipe) { return false }
        return flagsAllow(stock, named: recipe.flags, noted: recipe.noted, food: recipe.words)
    }

    /// What the recipe asks for in so many words, by name (`named`) or in its
    /// note (`noted`), against what the pantry item's name says.
    private static func flagsAllow(_ stock: Food, named: [String], noted: [String], food: [String]) -> Bool {
        let asked = named + noted
        if asked.contains(where: { lists.needsSeparable.contains($0) }), (stock.words + stock.tail).contains(where: { lists.notSeparable.contains($0) }) { return false }
        if asked.contains(where: { lists.required.contains($0) && !stock.flags.contains($0) }) { return false }
        if named.contains(where: { lists.requiredInName.contains($0) && !stock.flags.contains($0) }) { return false }
        // "fresh tomatoes" aren't "Diced Tomatoes", but "Fresh Diced Tomatoes" are fine.
        if asked.contains(where: { flag in
            // ("Lemon juice" is still the "fresh lemon juice": juice is the food itself.)
            !stock.flags.contains(flag) && (lists.oneWay[flag] ?? []).contains { stock.flags.contains($0) && !food.contains($0) }
        }) { return false }
        return !lists.conflicts.contains { group in
            let theirs = Set(stock.flags).intersection(group), ours = Set(asked).intersection(group)
            // A pair of opposites: the pantry says the one the recipe doesn't ("Fresh Cooked Shrimp" for "fresh shrimp").
            if group.count == 2 { return !ours.isEmpty && !theirs.subtracting(ours).isEmpty }
            // A wider group: each says something the other doesn't: "1%" and "2%", even when both are "partly skimmed".
            return !ours.subtracting(theirs).isEmpty && !theirs.subtracting(ours).isEmpty
        }
    }

    /// What a note asks for: the words before it rules anything out ("raw, not
    /// cooked" doesn't ask for cooked), leaving out alternatives ("fresh or frozen").
    private static func affirmed(_ words: [String]) -> [String] {
        let negation = words.firstIndex { ["not", "no", "without"].contains($0) } ?? words.count
        let asked = Array(words[..<negation])
        return asked.indices.filter { index in
            asked[index] != "or" && (index == 0 || asked[index - 1] != "or") && (index + 1 == asked.count || asked[index + 1] != "or")
        }.map { asked[$0] }
    }

    /// Whether an exact pantry name still fits what the recipe's note asks for:
    /// "Shrimp" isn't the "shrimp" of "1 lb shrimp, lactose-free" (nor "Raw Shrimp" of "cooked").
    static func note(_ note: String, allows stockName: String, for ingredient: String) -> Bool {
        guard !note.isEmpty, let noted = recipeFoods(ingredient, note: note).first, !noted.noted.isEmpty, let stock = pantryFood(stockName) else { return true }
        // Only what the note adds: the name already matched exactly.
        return flagsAllow(stock, named: noted.flags, noted: noted.noted, food: noted.words)
    }

    /// A word that rules the pantry item out for any food the recipe names: "Chunk chicken" for "chicken breast".
    private static func ruledOut(_ stock: Food, _ recipe: Food) -> Bool {
        let everything = stock.words + stock.tail
        // Unless the recipe names it too: "Canned chicken" is the recipe's "canned chicken".
        // The name, not the note: "not packed in water" mustn't excuse "Chicken Breast in Water".
        let named = recipe.words + recipe.flags
        return recipe.words.contains { word in
            guard let notFor = lists.notFor[word] else { return false }
            return everything.contains { notFor.contains($0) && !named.contains($0) }
        }
    }

    /// What the planner would use: the food as written, or the whole food a part can be split from.
    static func stock(_ stockName: String, covers ingredient: String, note: String = "") -> Bool {
        guard let stock = pantryFood(stockName), let first = recipeFoods(ingredient, note: note).first else { return false }
        return covers(stock, first) || isWholeFood(stockName, for: ingredient, note: note)
    }

    /// The part of a food a recipe asks for, such as "yolk" in "egg yolks"; nil for a whole food.
    static func part(of ingredient: String) -> String? {
        let foods = recipeFoods(ingredient)
        return foods.count > 1 ? foods[0].words.last : nil
    }

    /// The pantry items that are the ingredient's food: `asWritten` ("Liquid
    /// egg whites" for "egg whites"), and `wholeFood` for part of a food ("Eggs"
    /// for "egg whites"), which only makes sense when the recipe counts them.
    static func loose<Item>(_ ingredient: String, note: String = "", among items: [Item], name: (Item) -> String) -> (asWritten: [Item], wholeFood: [Item]) {
        let foods = recipeFoods(ingredient, note: note)
        guard let first = foods.first else { return ([], []) }
        func fits(_ item: Item, _ recipe: Food) -> Bool { pantryFood(name(item)).map { covers($0, recipe) } ?? false }
        var asWritten: [Item] = [], wholeFood: [Item] = []
        for item in items {
            if fits(item, first) {
                asWritten.append(item)
            } else if isWholeFood(name(item), for: ingredient, note: note) {
                wholeFood.append(item)
            }
        }
        return (asWritten, wholeFood)
    }

    /// Whether a pantry item a part's line is linked to is the whole food, ignoring
    /// what else the line asks for: "kosher egg yolks" linked to "Eggs" cracks eggs.
    static func isLinkedWholeFood(_ stockName: String, for ingredient: String) -> Bool {
        let foods = recipeFoods(ingredient)
        guard foods.count > 1, let stock = pantryFood(stockName) else { return false }
        return stock.words.last == foods[1].words.last
            && Set(stock.words).subtracting(foods[1].words).isDisjoint(with: lists.differentFoods)
            && !ruledOut(stock, foods[1])
            && !(stock.words + stock.tail).contains { lists.notSeparable.contains($0) }
    }

    /// Whether a pantry item is the whole food a part comes from, and can be
    /// split: "Eggs" for "egg whites", not "Liquid whole eggs".
    static func isWholeFood(_ stockName: String, for ingredient: String, note: String = "") -> Bool {
        let foods = recipeFoods(ingredient, note: note)
        guard foods.count > 1, let stock = pantryFood(stockName) else { return false }
        return covers(stock, foods[1]) && !(stock.words + stock.tail).contains { lists.notSeparable.contains($0) }
    }

    // MARK: Cleaning a name

    private enum Side { case pantry, recipe, part }

    /// "Tuna in water", "yogurt with granola": the food comes before these.
    private static let prepositions: Set<String> = ["with", "in", "for", "from"]

    private static func food(_ name: String, side: Side) -> Food {
        var words = replace(lists.sameAs, in: FoodWords.stems(name))
        // Clashing words count wherever they are ("Bone-in", "Milk 2%").
        let flags = found(lists.conflictPhrases, in: words)
        words = replace(lists.beforeCut, in: words)
        var tail: [String] = []
        var joiner = ""
        if let cut = words.indices.dropFirst().first(where: { prepositions.contains(words[$0]) }) {
            joiner = words[cut]
            tail = Array(words[(cut + 1)...])
            words = Array(words[..<cut])
        }
        // "Butter for greasing", "Beef for stew" say what it's for, not what it is.
        var purpose: [String] = []
        if joiner == "for" { (joiner, tail, purpose) = ("", [], side == .pantry ? withoutAmounts(tail) : tail) }
        if side == .pantry { tail = withoutAmounts(tail) }
        // "Chicken with rice soup" is soup, and so is "… in mushroom sauce, ready to serve".
        if tail.contains(where: { lists.dishes.contains($0) }) { return Food(words: [], flags: flags, tail: tail, joiner: joiner, purpose: purpose) }
        if side == .pantry { words = withoutAmounts(words) } else { words = replace(lists.prep, in: words) }
        if side == .recipe { words = replace(lists.partOf, in: words) }
        words = replace(lists.descriptors, in: words)
        // Words that only describe one food go in front of it, wherever it is ("Brown Egg Whites").
        if let head = words.lastIndex(where: { lists.kinds[$0] != nil }) {
            words = replace(lists.kinds[words[head]]!, in: Array(words[..<head])) + words[head...]
        }
        return Food(words: words, flags: flags, tail: tail, joiner: joiner, purpose: purpose)
    }

    private static func isNumber(_ word: String) -> Bool { word.range(of: #"^\d+[a-z]*$"#, options: .regularExpression) != nil }

    /// A package's amount: "12 ct", "5 lb", "16oz", "2 x 12 fl oz", "1/2 gallon",
    /// "half gallon", a number at the end. A number stays when it isn't an
    /// amount ("Tipo 00 flour"), and so does a "%" ("2% milk").
    private static func withoutAmounts(_ words: [String]) -> [String] {
        var result: [String] = []
        var afterNumber = false
        for (index, word) in words.enumerated() {
            let next = index + 1 < words.count ? words[index + 1] : nil
            let amount = next.map { isNumber($0) || lists.measures.contains($0) || phrase(lists.packaging, in: words, at: index + 1) != nil } ?? true
            if isNumber(word), word.contains(where: \.isLetter) || amount {
                afterNumber = true
            } else if afterNumber, lists.measures.contains(word) {
                continue
            } else if lists.measures.contains(word), let next, lists.measures.contains(next) {
                afterNumber = true
            } else {
                afterNumber = false
                result.append(word)
            }
        }
        return replace(lists.packaging, in: result)
    }

    /// The phrase starting at `index`, the longest first.
    private static func phrase(_ phrases: [Phrase], in words: [String], at index: Int) -> Phrase? {
        phrases.first { words[index...].starts(with: $0.parts) }
    }

    /// Each phrase where it starts; other words stay as they are.
    private static func replace(_ phrases: [Phrase], in words: [String]) -> [String] {
        var result: [String] = []
        var index = 0
        while index < words.count {
            if let phrase = phrase(phrases, in: words, at: index) {
                result += phrase.replacement
                index += phrase.parts.count
            } else {
                result.append(words[index])
                index += 1
            }
        }
        return result
    }

    /// The phrases found in the words, as text.
    private static func found(_ phrases: [Phrase], in words: [String]) -> [String] {
        var result: [String] = []
        var index = 0
        while index < words.count {
            let phrase = phrase(phrases, in: words, at: index)
            if let phrase { result.append(phrase.parts.joined(separator: " ")) }
            index += phrase?.parts.count ?? 1
        }
        return result
    }

    // MARK: Remembering

    // The list never changes, so each name's food is worked out once.
    private static let pantryFoods = Mutex<[String: Food]>([:])
    private static let recipeFoodLists = Mutex<[String: [Food]]>([:])

    private static func remember<Value: Sendable>(_ cache: borrowing Mutex<[String: Value]>, _ key: String, make: () -> Value) -> Value {
        if let known = cache.withLock({ $0[key] }) { return known }
        let value = make()
        cache.withLock { known in
            if known.count > 5000 { known.removeAll() }
            known[key] = value
        }
        return value
    }

    // MARK: The list

    /// Words to find in a name and what they become; nothing, for words that are dropped.
    private struct Phrase {
        let parts: [String]
        let replacement: [String]
    }

    private struct Lists {
        var loaded = false
        var descriptors: [Phrase] = [], beforeCut: [Phrase] = [], packaging: [Phrase] = [], prep: [Phrase] = []
        var sameAs: [Phrase] = [], partOf: [Phrase] = [], conflictPhrases: [Phrase] = []
        var kinds: [String: [Phrase]] = [:]
        var measures: Set<String> = [], dishes: Set<String> = [], differentFoods: Set<String> = [], notSeparable: Set<String> = [], processed: Set<String> = []
        var conflicts: [Set<String>] = [], required: Set<String> = [], requiredInName: Set<String> = [], needsSeparable: Set<String> = []
        var notFor: [String: Set<String>] = [:], oneWay: [String: Set<String>] = [:]
    }

    private struct File: Decodable {
        var descriptors, packaging, measures, prep, required, requiredInName, needsSeparable, notSeparable, processed, dishes, differentFoods: [String]
        var sameAs, partOf, kinds, notFor, oneWay: [String: [String]]
        var conflicts: [[String]]
    }

    private static let lists: Lists = {
        guard let url = Bundle.main.url(forResource: "IngredientWords", withExtension: "json"),
              let data = try? Data(contentsOf: url),
              let file = try? JSONDecoder().decode(File.self, from: data) else {
            assertionFailure("IngredientWords.json is missing or unreadable; only exact names will match.")
            return Lists()
        }
        func stems(_ texts: [String]) -> Set<String> { Set(texts.flatMap { FoodWords.stems($0) }) }
        func sorted(_ phrases: [Phrase]) -> [Phrase] {
            phrases.filter { !$0.parts.isEmpty }.sorted { $0.parts.count > $1.parts.count }
        }
        func dropped(_ texts: [String]) -> [Phrase] {
            sorted(texts.map { Phrase(parts: FoodWords.stems($0), replacement: []) })
        }
        func becoming(_ groups: [String: [String]]) -> [Phrase] {
            sorted(groups.flatMap { food, names in names.map { Phrase(parts: FoodWords.stems($0), replacement: FoodWords.stems(food)) } })
        }
        var kinds: [String: [Phrase]] = [:]
        for (food, words) in file.kinds { if let key = FoodWords.stems(food).last { kinds[key] = dropped(words) } }
        let descriptors = dropped(file.descriptors)
        let conflicts = file.conflicts.map { Set($0.map { FoodWords.stems($0).joined(separator: " ") }) }
        // Said in the recipe, the pantry item has to say it too ("lactose free").
        let required = Set(file.required.map { FoodWords.stems($0).joined(separator: " ") })
        // Required only when the name says it: in a note, "cooked and crumbled" is a step, not pre-cooked food.
        let requiredInName = Set(file.requiredInName.map { FoodWords.stems($0).joined(separator: " ") })
        // Said in the recipe, the pantry item mustn't say these unless it says the recipe's word too.
        var oneWay: [String: Set<String>] = [:]
        for (word, others) in file.oneWay { oneWay[FoodWords.stems(word).joined(separator: " ")] = Set(others.map { FoodWords.stems($0).joined(separator: " ") }) }
        // Said in the recipe ("2 eggs, separated"), the pantry item has to be one that can be split.
        let needsSeparable = Set(file.needsSeparable.map { FoodWords.stems($0).joined(separator: " ") })
        // Words that rule a pantry item out for one food, wherever they are: "Eggs in brine" aren't eggs to bake with.
        var notFor: [String: Set<String>] = [:]
        for (food, words) in file.notFor { if let key = FoodWords.stems(food).last { notFor[key] = stems(words) } }
        var flagWords: [String] = conflicts.flatMap { Array($0) }
        flagWords += Array(required) + Array(requiredInName) + Array(needsSeparable)
        for (word, others) in oneWay { flagWords += [word] + Array(others) }
        return Lists(loaded: true, descriptors: descriptors,
                     // "Bone-in" is a description, not where the food is packed.
                     beforeCut: descriptors.filter { !$0.parts.allSatisfy { !prepositions.contains($0) } },
                     packaging: dropped(file.packaging), prep: dropped(file.prep),
                     sameAs: becoming(file.sameAs), partOf: becoming(file.partOf),
                     conflictPhrases: sorted(flagWords.map { Phrase(parts: $0.split(separator: " ").map(String.init), replacement: []) }),
                     kinds: kinds, measures: stems(file.measures), dishes: stems(file.dishes),
                     differentFoods: stems(file.differentFoods), notSeparable: stems(file.notSeparable), processed: stems(file.processed), conflicts: conflicts, required: required, requiredInName: requiredInName, needsSeparable: needsSeparable, notFor: notFor, oneWay: oneWay)
    }()
}
