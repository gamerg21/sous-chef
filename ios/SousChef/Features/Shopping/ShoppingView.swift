import AppIntents
import SwiftData
import SwiftUI

struct ShoppingView: View {
    @Binding var showSettings: Bool
    @Environment(Kitchen.self) private var kitchen
    @Query(sort: \ShoppingItem.createdAt) private var items: [ShoppingItem]
    @Query private var recipes: [Recipe]
    @State private var newItem = ""
    @State private var editing: ShoppingItem?
    @State private var stocking = false
    @State private var sorting = false
    /// The bulk removal waiting for the person to confirm it.
    @State private var clearing: Clearing?
    /// Picking rows to delete together; the add bar becomes a Delete bar.
    @State private var editMode = EditMode.inactive
    @State private var selection = Set<ShoppingItem.ID>()
    private var selecting: Bool { editMode.isEditing }
    /// Still on the list: a selected item can be deleted on another device.
    private var selected: [ShoppingItem] { items.filter { selection.contains($0.id) } }
    @AppStorage(Kitchen.shakeToUndoKey) private var shakeToUndo = false
    @State private var error: String?
    @FocusState private var addFocused: Bool
    /// Unfolded or on a wide screen, the list's numbers sit beside or above it.
    @State private var layout = PaneLayout.single
    private var twoPane: Bool { layout.isSplit }
    /// The one aisle shown, picked from the pane beside the list.
    @State private var aisle: String?
    @Environment(\.dynamicTypeSize) private var typeSize

    private var open: [ShoppingItem] { items.filter { !$0.checked } }
    private var inCart: [ShoppingItem] { items.filter(\.checked) }

    private var groups: [(category: String, items: [ShoppingItem])] {
        let shown = aisle.map { aisle in open.filter { ($0.category ?? "Other") == aisle } } ?? open
        let grouped = Dictionary(grouping: shown) { $0.category ?? "Other" }
        let order = ShoppingCategories.all
        return grouped.keys.sorted { (order.firstIndex(of: $0) ?? 99, $0) < (order.firstIndex(of: $1) ?? 99, $1) }
            .map { ($0, grouped[$0]!) }
    }

    var body: some View {
        CompanionSplit(layout: layout) {
            list
        } companion: {
            ShoppingInsightsPane(items: items, aisle: $aisle)
        }
        .tracksPaneLayout($layout)
        // Folded, there's no pane to clear the filter from.
        .onChange(of: twoPane) { if !twoPane { aisle = nil } }
        // An aisle that empties out stops filtering.
        .onChange(of: open.map(\.category)) {
            if let aisle, !open.contains(where: { ($0.category ?? "Other") == aisle }) { self.aisle = nil }
        }
        // Nothing left to pick from.
        .onChange(of: items.isEmpty) { if items.isEmpty { stopSelecting() } }
    }

    private var list: some View {
        NavigationStack {
            List(selection: $selection) {
                if let aisle {
                    Section {
                        AdaptiveStack(verticalSpacing: 6) {
                            Label("Showing \(aisle)", systemImage: CategoryStyle.symbol(for: aisle, name: ""))
                                .font(.subheadline.weight(.medium))
                                .frame(maxWidth: .infinity, alignment: .leading)
                            Button("Show all") { withAnimation(.snappy) { self.aisle = nil } }
                                .font(.subheadline.weight(.semibold))
                        }
                    }
                }
                if items.isEmpty {
                    ContentUnavailableView {
                        Label("Your list is empty", systemImage: "cart")
                    } description: {
                        Text("Add items below, or add what a recipe is missing from its page.")
                    }
                    .listRowBackground(Color.clear)
                }
                if let error {
                    ErrorBanner(message: error).listRowBackground(Color.clear).listRowInsets(EdgeInsets())
                }
                ForEach(groups, id: \.category) { group in
                    Section {
                        ForEach(group.items) { row($0) }
                    } header: {
                        Eyebrow(group.category, systemImage: CategoryStyle.symbol(for: group.category, name: ""))
                    }
                }
                if !inCart.isEmpty {
                    Section {
                        ForEach(inCart) { row($0) }
                        if !selecting {
                            Button {
                                stocking = true
                            } label: {
                                Label("Put \(inCart.count) away in the pantry", systemImage: "cabinet")
                                    .font(.body.weight(.semibold))
                            }
                            .accessibilityIdentifier("stockPurchases")
                        }
                    } header: {
                        Eyebrow("In the cart · \(inCart.count)", systemImage: "checkmark.circle")
                    }
                }
            }
            .listStyle(.insetGrouped)
            // Tells Siri which list items are on screen.
            .appEntityRows(ShoppingItemEntity.self, ids: items.entityIDs(\.uuid))
            .environment(\.editMode, $editMode)
            .scrollDismissesKeyboard(.interactively)
            .navigationTitle("Shopping")
            // Inline on the lower half of an upright Duo, which is short.
            .paneTitleDisplayMode(layout == .stacked)
            .animation(.snappy, value: items.map(\.checked))
            .toolbar {
                if selecting {
                    ToolbarItem(placement: .topBarLeading) {
                        Button(selection.count == items.count ? "Deselect All" : "Select All") {
                            withAnimation(.snappy) {
                                selection = selection.count == items.count ? [] : Set(items.map(\.id))
                            }
                        }
                        .accessibilityIdentifier("selectAllShopping")
                    }
                    ToolbarItem(placement: .topBarTrailing) {
                        Button("Done", role: .confirm) { stopSelecting() }
                            .accessibilityIdentifier("doneSelectingShopping")
                    }
                } else {
                    SettingsToolbarButton(showSettings: $showSettings)
                    ToolbarItem(placement: .topBarTrailing) {
                        Menu {
                            if kitchen.ai.isAvailable {
                                Button { Task { await sortIntoAisles() } } label: { Label("Sort into aisles", systemImage: "apple.intelligence") }
                                    .disabled(open.isEmpty || sorting)
                            }
                            Button { stocking = true } label: { Label("Put purchases away", systemImage: "cabinet") }
                                .disabled(inCart.isEmpty)
                            ShareLink(item: shareText) { Label("Share list", systemImage: "square.and.arrow.up") }
                                .disabled(open.isEmpty)
                            Button { startSelecting() } label: { Label("Select items", systemImage: "checkmark.circle") }
                                .disabled(items.isEmpty)
                                .accessibilityIdentifier("selectShoppingItems")
                            Divider()
                            Button(role: .destructive) { clearing = .checked } label: { Label("Clear checked", systemImage: "trash") }
                                .disabled(inCart.isEmpty)
                                .tint(.red)
                            Button(role: .destructive) { clearing = .all } label: { Label("Clear list", systemImage: "trash.slash") }
                                .disabled(items.isEmpty)
                                .accessibilityIdentifier("clearShoppingList")
                                .tint(.red)
                        } label: {
                            if sorting { ProgressView() } else { Label("More", systemImage: "ellipsis") }
                        }
                    }
                }
            }
            .safeAreaInset(edge: .bottom) {
                if selecting { deleteBar } else { addBar }
            }
            .refreshable { await kitchen.server.syncNow() }
            .sheet(item: $editing) { ShoppingItemEditor(item: $0).kitchenEnvironment(kitchen) }
            .sheet(isPresented: $stocking) { StockPurchasesView(items: inCart).kitchenEnvironment(kitchen) }
            .sheet(item: $clearing) { clearing in
                let count = count(clearing)
                ConfirmSheet(systemImage: clearing.systemImage, title: clearing.title(count),
                             message: shakeToUndo && UIAccessibility.isShakeToUndoEnabled
                                 ? "\(count == 1 ? "It comes" : "They come") off your list. Shake your phone right after to bring \(count == 1 ? "it" : "them") back."
                                 : "\(count == 1 ? "It comes" : "They come") off your list.",
                             action: clearing.action, actionIdentifier: clearing.actionIdentifier) {
                    remove(clearing)
                }
            }
        }
    }

    private var addBar: some View {
        HStack(spacing: 10) {
            Image(systemName: "plus").foregroundStyle(Color.brand)
            TextField("Add an item, e.g. 2 lb chicken", text: $newItem)
                .focused($addFocused)
                .submitLabel(.done)
                .onSubmit(add)
                .accessibilityIdentifier("addShoppingItem")
            if !newItem.isEmpty {
                Button("Add", action: add).font(.body.weight(.semibold))
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .glassEffect(.regular.interactive(), in: .capsule)
        .padding(.horizontal)
        .padding(.bottom, 8)
    }

    private var deleteBar: some View {
        Button(role: .destructive) {
            clearing = .selected
        } label: {
            Label(selected.isEmpty ? "Select items to delete" : "Delete \(selected.count) item\(selected.count == 1 ? "" : "s")",
                  systemImage: "trash")
                .font(.body.weight(.semibold))
                .frame(maxWidth: .infinity)
                .padding(.vertical, 14)
        }
        .tint(.red)
        .disabled(selected.isEmpty)
        .glassEffect(.regular.interactive(), in: .capsule)
        .padding(.horizontal)
        .padding(.bottom, 8)
        .accessibilityIdentifier("deleteSelectedShopping")
    }

    enum Clearing: Identifiable {
        case checked, all, selected
        var id: Self { self }

        var systemImage: String {
            switch self {
            case .checked: "checklist.checked"
            case .all: "cart.badge.minus"
            case .selected: "checklist"
            }
        }

        func title(_ count: Int) -> String {
            switch self {
            case .checked: "Remove \(count) checked item\(count == 1 ? "" : "s")?"
            case .all: count == 1 ? "Clear your shopping list?" : "Clear all \(count) items from your list?"
            case .selected: "Delete \(count) item\(count == 1 ? "" : "s")?"
            }
        }

        var action: String {
            switch self {
            case .checked: "Clear checked"
            case .all: "Clear list"
            case .selected: "Delete"
            }
        }

        var actionIdentifier: String {
            switch self {
            case .checked: "confirmClearChecked"
            case .all: "confirmClearList"
            case .selected: "confirmDeleteSelected"
            }
        }
    }

    private func count(_ clearing: Clearing) -> Int {
        switch clearing {
        case .checked: inCart.count
        case .all: items.count
        case .selected: selected.count
        }
    }

    private func remove(_ clearing: Clearing) {
        withAnimation(.snappy) {
            switch clearing {
            case .checked: kitchen.clearChecked()
            case .all: kitchen.clearShoppingList()
            case .selected: kitchen.removeShopping(selected)
            }
        }
        if clearing != .checked { stopSelecting() }
    }

    private func startSelecting() {
        addFocused = false
        selection = []
        withAnimation(.snappy) { editMode = .active }
    }

    private func stopSelecting() {
        selection = []
        withAnimation(.snappy) { editMode = .inactive }
    }

    private func row(_ item: ShoppingItem) -> some View {
        // Tall rows at accessibility sizes keep the checkbox by the name.
        HStack(alignment: typeSize.isAccessibilitySize ? .top : .center, spacing: 12) {
            // Selecting, the list draws its own circle.
            if !selecting {
                Button {
                    withAnimation(.snappy) { kitchen.toggle(item) }
                } label: {
                    Image(systemName: item.checked ? "checkmark.circle.fill" : "circle")
                        .font(.title2)
                        .foregroundStyle(item.checked ? Color.brand : .secondary)
                        .contentTransition(.symbolEffect(.replace))
                }
                .buttonStyle(.plain)
                .accessibilityLabel(item.checked ? "Uncheck \(item.name)" : "Check \(item.name)")
            }
            Button { editing = item } label: {
                // With large text the amount drops below rather than
                // squeezing the name.
                TrailingDetailRow {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(item.name)
                            .strikethrough(item.checked)
                            .foregroundStyle(item.checked ? .secondary : .primary)
                        if let recipe = recipeTitle(for: item) {
                            Label(recipe, systemImage: "book.pages").font(.caption).foregroundStyle(.secondary).lineLimit(2)
                        }
                        // Shown beside the recipe too: the note may hold an
                        // amount the week's meals added (`MealPlanner.planNote`).
                        if let note = item.note?.nilIfEmpty {
                            Text(note).font(.caption).foregroundStyle(.secondary)
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    Text(Units.amount(item.quantity, item.unit)).font(.callout.monospacedDigit()).foregroundStyle(.secondary)
                }
            }
            .buttonStyle(.plain)
        }
        // Selecting, a tap picks the row instead of opening the item.
        .allowsHitTesting(!selecting)
        .swipeActions {
            Button(role: .destructive) {
                kitchen.delete(item, undoable: true)
                kitchen.changed()
            } label: { Label("Delete", systemImage: "trash") }
            .tint(.red)
        }
    }

    private func recipeTitle(for item: ShoppingItem) -> String? {
        guard let id = item.recipeUUID else { return nil }
        return recipes.first { $0.uuid == id }?.title
    }

    private var shareText: String {
        (["Shopping list"] + open.map { "☐ \([Units.amount($0.quantity, $0.unit), $0.name].filter { !$0.isEmpty }.joined(separator: " "))" }).joined(separator: "\n")
    }

    private func add() {
        guard newItem.nilIfEmpty != nil else {
            addFocused = false
            return
        }
        kitchen.addShopping(newItem)
        // Teaches Siri what goes on the list, for suggestions like "Add milk".
        _ = AddToShoppingListIntent(items: newItem).donate()
        newItem = ""
        addFocused = true
    }

    private func sortIntoAisles() async {
        sorting = true
        error = nil
        defer { sorting = false }
        do {
            let categories = try await kitchen.ai.categorize(open.map(\.name))
            for item in open {
                if let category = categories[normalizeName(item.name)], category != item.category {
                    item.category = category
                    item.touch()
                }
            }
            kitchen.changed()
        } catch {
            self.error = error.localizedDescription
        }
    }
}

struct ShoppingItemEditor: View {
    @Bindable var item: ShoppingItem
    @Environment(Kitchen.self) private var kitchen
    @Environment(\.dismiss) private var dismiss
    @State private var name = ""
    @State private var quantity: Double?
    @State private var unit = ""
    @State private var category: String?
    @State private var note = ""

    var body: some View {
        // Another device may delete the item while this is open.
        DeletedElsewhereGuard(item) { screen }
    }

    private var screen: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("Item", text: $name).font(.title3.weight(.semibold))
                    TextField("Amount", value: $quantity, format: .number.precision(.fractionLength(0...3))).keyboardType(.decimalPad)
                    UnitPicker(unit: $unit, allowNone: true)
                    Picker("Aisle", selection: $category) {
                        Text("None").tag(String?.none)
                        ForEach(ShoppingCategories.all, id: \.self) { Text($0).tag(String?.some($0)) }
                    }
                    TextField("Note", text: $note, axis: .vertical)
                }
                Section {
                    Button(role: .destructive) {
                        kitchen.delete(item, undoable: true)
                        kitchen.changed()
                        dismiss()
                    } label: { Label("Delete", systemImage: "trash") }
                }
            }
            .navigationTitle("Edit item")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel", role: .cancel) { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save", role: .confirm) {
                        item.name = name.trimmingCharacters(in: .whitespaces)
                        item.quantity = quantity.flatMap { $0 > 0 ? $0 : nil }
                        item.unit = unit.nilIfEmpty
                        item.category = category
                        item.note = note.nilIfEmpty
                        item.touch()
                        kitchen.changed()
                        dismiss()
                    }
                    .disabled(name.nilIfEmpty == nil)
                }
            }
            .onAppear {
                name = item.name
                quantity = item.quantity
                unit = item.unit ?? ""
                category = item.category
                note = item.note ?? ""
            }
        }
        .presentationDetents([.medium, .large])
    }
}

/// Reviews checked purchases and moves them into the pantry together.
struct StockPurchasesView: View {
    let items: [ShoppingItem]
    @Environment(Kitchen.self) private var kitchen
    @Environment(\.dismiss) private var dismiss
    @State private var purchases: [Kitchen.Purchase] = []

    var body: some View {
        NavigationStack {
            Form {
                ForEach($purchases) { $purchase in
                    Section {
                        HStack(spacing: 12) {
                            IconBadge(systemImage: purchase.location.symbol)
                            TrailingDetailRow(minimumLeadingWidth: 110) {
                                Text(purchase.item.name)
                                    .font(.headline)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                HStack(spacing: 8) {
                                    TextField("0", value: $purchase.quantity, format: .number.precision(.fractionLength(0...3)))
                                        .keyboardType(.decimalPad)
                                        .multilineTextAlignment(.trailing)
                                        .font(.system(.title3, design: .rounded, weight: .semibold).monospacedDigit())
                                        .fixedSize()
                                        .padding(.horizontal, 12)
                                        .padding(.vertical, 5)
                                        .background(.fill.tertiary, in: .capsule)
                                        .accessibilityLabel("Amount of \(purchase.item.name)")
                                    UnitMenu(unit: $purchase.unit)
                                }
                            }
                        }
                        Picker("Store in", selection: $purchase.location) {
                            ForEach(StorageLocation.allCases) { Label($0.title, systemImage: $0.symbol).tag($0) }
                        }
                        .pickerStyle(.segmented)
                        .labelsHidden()
                        ExpiryField(date: $purchase.expiresOn)
                    }
                }
            }
            .navigationTitle("Put away")
            .navigationSubtitle(purchases.count == 1 ? "1 item" : "\(purchases.count) items")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel", systemImage: "xmark", role: .cancel) { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Add to pantry", role: .confirm) {
                        kitchen.stock(purchases)
                        dismiss()
                    }
                    .disabled(purchases.contains { $0.quantity <= 0 || $0.unit.isEmpty })
                    .accessibilityIdentifier("confirmStock")
                }
            }
            .onAppear {
                guard purchases.isEmpty else { return }
                purchases = items.map { item in
                    Kitchen.Purchase(item: item, quantity: item.quantity ?? 1, unit: item.unit ?? "each",
                                     location: Self.guessLocation(item), expiresOn: nil)
                }
            }
        }
    }

    /// By name first ("Potatoes" keep in the pantry), then by aisle.
    static func guessLocation(_ item: ShoppingItem) -> StorageLocation {
        StoragePlacement.suggest(name: item.name, category: item.category) ?? .pantry
    }
}
