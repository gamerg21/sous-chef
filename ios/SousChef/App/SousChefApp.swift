import SwiftData
import SwiftUI

@main
struct SousChefApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var appDelegate
    @State private var kitchen = Kitchen.shared
    @State private var account = CommunityAccount.shared
    @Environment(\.scenePhase) private var scenePhase
    #if DEBUG
    /// False while a test sign-in (`-communityTestToken`) is being set up.
    @State private var testSessionReady = !CommunityTestSession.isRequested
    #endif

    init() {
        #if DEBUG
        CommunityTestSession.resetIfRequested()
        CommunityTestSession.removeLeftoverSession()
        #endif
        // Sample data in an in-memory kitchen skips onboarding without saving
        // that, so a test run never hides onboarding from the real app.
        let arguments = ProcessInfo.processInfo.arguments
        if arguments.contains("-uiTesting"), arguments.contains("-seedSample") {
            UserDefaults.standard.register(defaults: ["onboarding.done": true])
        }
        AppNotifications.shared.activate()
        // Before the first screen, so a recipe that was being cooked when the
        // app quit is there to resume, or back on screen, from the start.
        CookSessionStore.shared.restore { Kitchen.shared.recipe(id: $0) != nil }
    }

    var body: some Scene {
        WindowGroup {
            content
                .kitchenEnvironment(kitchen)
                .tint(.brand)
                .task { SampleKitchen.seedIfRequested(into: kitchen) }
                .task { await account.checkCredentialState() }
                .task { AppNavigator.shared.receiveSharedRecipes() }
                .task {
                    // Timers started before the app quit are still counting.
                    let cooking = CookSessionStore.shared
                    CookTimerAlerts.shared.adopt(cooking.session?.progress.timers ?? [])
                    cooking.refresh()
                    await CookTimerAlerts.shared.clearLeftovers()
                }
                .onOpenURL { url in
                    if HouseholdSharing.shared.open(inviteLink: url) { return }
                    if AppNavigator.shared.open(communityLink: url) { return }
                    AppNavigator.shared.open(url)
                    AppNavigator.shared.receiveSharedRecipes()
                }
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active {
                AppNavigator.shared.receiveSharedRecipes()
                Task {
                    await kitchen.server.syncNow()
                    // Also catches iCloud changes that arrived while away.
                    WidgetSnapshotWriter.refresh(kitchen)
                }
                Task { await account.checkCredentialState() }
                // Newer versions of saved community recipes; spaced out by the checker.
                Task { await CommunityUpdateChecker.shared.checkIfDue() }
                CookSessionStore.shared.refresh()
            }
            // Reminders reflect whatever synced or changed while the app was open.
            if phase != .inactive { ExpiryReminders.shared.reschedule(kitchen) }
            if phase == .background { WidgetSnapshotWriter.refresh(kitchen) }
            if phase != .inactive { Task { await KitchenIndex.refresh(kitchen) } }
        }
    }
}

extension SousChefApp {
    @ViewBuilder private var content: some View {
        #if DEBUG
        if testSessionReady {
            RootView()
        } else {
            ProgressView().task {
                await CommunityTestSession.installIfRequested()
                testSessionReady = true
            }
        }
        #else
        RootView()
        #endif
    }
}

enum AppTab: String, Hashable, CaseIterable {
    case pantry, recipes, cook, shopping, community

    var title: LocalizedStringKey {
        switch self {
        case .pantry: "Pantry"
        case .recipes: "Recipes"
        case .cook: "Cook"
        case .shopping: "Shopping"
        case .community: "Community"
        }
    }

    var systemImage: String {
        switch self {
        case .pantry: "cabinet"
        case .recipes: "book.pages"
        case .cook: "frying.pan"
        case .shopping: "cart"
        case .community: "person.2"
        }
    }
}

/// Where Siri and Shortcuts send the person when an intent opens the app.
@Observable
final class AppNavigator {
    static let shared = AppNavigator()

    /// `-startTab recipes` opens a tab directly, for screenshots.
    var tab: AppTab = UserDefaults.standard.string(forKey: "startTab").flatMap(AppTab.init(rawValue:)) ?? .pantry
    /// A recipe to push on the Recipes tab, taken by `RecipesView`.
    var recipeToOpen: UUID?
    /// A recipe to open straight into Cook mode, taken by its `RecipeDetailView`.
    var recipeToCook: UUID?
    /// Words to search the recipe library for, taken by `RecipesView`.
    var recipeSearch: String?

    /// A community recipe to show on the Community tab, from a share link; `CommunityView` takes it.
    var communityRecipeToOpen: String?
    /// iOS can deliver the same link to the scene and to SwiftUI.
    @ObservationIgnored private var lastCommunityLink: (id: String, at: Date)?

    /// Links and text shared from other apps, imported one at a time by `RecipesView`.
    var sharedRecipes: [SharedRecipeInbox.Item] = []

    /// Cook shows only recipes that use up food expiring soon.
    var cookShowsExpiring = false
    /// Asks Pantry to scroll to its "Use soon" section; Pantry clears it.
    var revealExpiringInPantry = false
    /// Asks Cook to show the week plan; Cook clears it.
    var showPlan = false

    /// A Settings page to open the next time Settings appears; Settings clears it.
    var settingsPage: SettingsPage?

    enum SettingsPage: Hashable { case household }

    /// Whether the Mac sidebar is showing.
    var showsSidebar = true

    func open(recipe id: UUID, cooking: Bool = false) {
        tab = .recipes
        recipeToCook = cooking ? id : nil
        recipeToOpen = id
    }

    /// Shows the recipe library filtered by a search.
    func search(recipes term: String) {
        tab = .recipes
        recipeSearch = term
    }

    /// Opens a community recipe's share link (`https://souschefkitchen.app/r/<id>`)
    /// on the Community tab. Returns false for any other link.
    @discardableResult
    func open(communityLink url: URL, now: Date = .now) -> Bool {
        guard let id = CommunityLink.recipeID(from: url) else { return false }
        if let last = lastCommunityLink, last.id == id, abs(now.timeIntervalSince(last.at)) < 2 { return true }
        lastCommunityLink = (id, now)
        tab = .community
        communityRecipeToOpen = id
        return true
    }

    /// Opens a `souschef://` link from a widget; other links are ignored.
    func open(_ url: URL) {
        guard let destination = KitchenLink.destination(of: url) else { return }
        go(to: destination)
    }

    /// The one place widget links and notification taps are routed.
    func go(to destination: KitchenLink.Destination) {
        switch destination {
        case .pantry: tab = .pantry
        case .recipes: tab = .recipes
        case .cook: tab = .cook
        case .shopping: tab = .shopping
        case .community: tab = .community
        case .useSoon:
            revealExpiringInPantry = true
            tab = .pantry
        case .useItUp:
            cookShowsExpiring = true
            tab = .cook
        case .plan:
            showPlan = true
            tab = .cook
        case .recipe(let id):
            open(recipe: id)
        case .cooking:
            CookSessionStore.shared.resume()
        }
    }

    /// Takes whatever the share extension left and switches to Recipes to import it.
    func receiveSharedRecipes() {
        let items = SharedRecipeInbox.take().filter { !sharedRecipes.contains($0) }
        guard !items.isEmpty else { return }
        sharedRecipes += items
        tab = .recipes
    }
}

struct RootView: View {
    @Environment(Kitchen.self) private var kitchen
    @Bindable private var navigator = AppNavigator.shared
    @State private var showSettings = false
    @AppStorage("onboarding.done") private var onboardingDone = false
    @AppStorage(WhatsNew.seenKey) private var whatsNewSeen: String?
    @State private var whatsNew: [WhatsNew.Feature]?
    @Query(filter: #Predicate<ShoppingItem> { !$0.checked }) private var openShopping: [ShoppingItem]

    var body: some View {
        Group {
            if kitchen.cloud.isClearingKitchen {
                ProgressView("Switching kitchens\u{2026}")
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if ProcessInfo.processInfo.isiOSAppOnMac {
                macLayout
            } else {
                tabs
            }
        }
        // Rebuild on the new store when iCloud sync is switched on or off.
        .id(kitchen.storeGeneration)
        .undoDeleteOnShake()
        .hostsCookMode()
        .sheet(isPresented: $showSettings) {
            SettingsView()
                .kitchenEnvironment(kitchen)
        }
        .fullScreenCover(isPresented: Binding(get: { !onboardingDone }, set: { onboardingDone = !$0 })) {
            OnboardingView { onboardingDone = true }
                .kitchenEnvironment(kitchen)
        }
        .householdPresentations(showSettings: $showSettings, ready: onboardingDone)
        .sheet(isPresented: Binding(get: { whatsNew != nil }, set: { if !$0 { whatsNew = nil } })) {
            WhatsNewView(version: WhatsNew.currentVersion, features: whatsNew ?? [],
                         onSetUpHousehold: HouseholdSharing.shared.householdActive || !kitchen.iCloudAvailable ? nil : {
                             navigator.settingsPage = .household
                             Task {
                                 try? await Task.sleep(for: .milliseconds(450))
                                 showSettings = true
                             }
                         })
        }
        .task(id: onboardingDone) { checkWhatsNew() }
        .task {
            // Screenshots of Settings > Household (with -demoHousehold).
            guard ProcessInfo.processInfo.arguments.contains("-uiTesting"),
                  ProcessInfo.processInfo.arguments.contains("-openHousehold") else { return }
            navigator.settingsPage = .household
            showSettings = true
        }
    }

    /// Shows "What's new" once after updating to a new major or minor
    /// version. Finishing onboarding counts as having seen this one.
    private func checkWhatsNew() {
        let version = WhatsNew.currentVersion
        guard !ProcessInfo.processInfo.arguments.contains("-uiTesting") || ProcessInfo.processInfo.arguments.contains("-showWhatsNew") else { return }
        if onboardingDone, let features = WhatsNew.features(version: version, seen: whatsNewSeen, onboarded: true) {
            whatsNew = features
        }
        if onboardingDone { whatsNewSeen = WhatsNew.release(of: version) }
    }

    private var tabs: some View {
        TabView(selection: $navigator.tab) {
            ForEach(AppTab.allCases, id: \.self) { tab in
                Tab(tab.title, systemImage: tab.systemImage, value: tab) { screen(for: tab) }
                    .badge(badge(for: tab))
            }
        }
        .tabViewStyle(.sidebarAdaptable)
        .tabBarMinimizeBehavior(.onScrollDown)
        .cookResumeAccessory()
    }

    /// On a Mac the adaptable tab view's sidebar button turns the sidebar into
    /// the iPad tab bar, which looks out of place, so the Mac gets an ordinary
    /// sidebar that simply hides and shows. The system toggle sits at the
    /// sidebar's trailing edge, so ours replaces it at the leading edge.
    private var macLayout: some View {
        NavigationSplitView(columnVisibility: Binding(
            get: { navigator.showsSidebar ? .all : .detailOnly },
            set: { navigator.showsSidebar = $0 != .detailOnly }
        )) {
            List(selection: Binding<AppTab?>(get: { navigator.tab }, set: { if let tab = $0 { navigator.tab = tab } })) {
                ForEach(AppTab.allCases, id: \.self) { tab in
                    Label(tab.title, systemImage: tab.systemImage)
                        .badge(badge(for: tab))
                        .tag(tab)
                }
            }
            .navigationSplitViewColumnWidth(min: 180, ideal: 220)
            .background(SystemSidebarToggleRemover())
            .toolbar { ToolbarItem(placement: .topBarLeading) { SidebarButton() } }
        } detail: {
            screen(for: navigator.tab)
        }
        .cookResumeOverlay()
    }

    @ViewBuilder private func screen(for tab: AppTab) -> some View {
        switch tab {
        case .pantry: PantryView(showSettings: $showSettings)
        case .recipes: RecipesView(showSettings: $showSettings)
        case .cook: CookView(showSettings: $showSettings)
        case .shopping: ShoppingView(showSettings: $showSettings)
        case .community: CommunityView(showSettings: $showSettings)
        }
    }

    private func badge(for tab: AppTab) -> Int { tab == .shopping ? openShopping.count : 0 }
}

extension View {
    /// The kitchen, community and store every screen expects.
    ///
    /// On a Mac, full-screen covers and sheets presented from other sheets
    /// don't inherit the environment, so every presentation passes it on
    /// again. Without it the app crashes on launch while showing onboarding.
    func kitchenEnvironment(_ kitchen: Kitchen = .shared) -> some View {
        environment(kitchen)
            .environment(CommunityModeration.shared)
            .environment(CommunityAccount.shared)
            .environment(CommunityClient.shared)
            .environment(CommunitySocial.shared)
            .modelContainer(kitchen.container)
    }
}

/// Hides the split view's own sidebar button so `SidebarButton` can sit at the
/// leading edge instead. `.toolbar(removing: .sidebarToggle)` would do this,
/// but on a Mac it also makes the sidebar ignore its column width.
private struct SystemSidebarToggleRemover: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> Probe { Probe() }
    func updateUIViewController(_ probe: Probe, context: Context) {}

    final class Probe: UIViewController {
        override func viewWillAppear(_ animated: Bool) {
            super.viewWillAppear(animated)
            var controller = parent
            while let current = controller, !(current is UISplitViewController) { controller = current.parent }
            (controller as? UISplitViewController)?.displayModeButtonVisibility = .never
        }
    }
}
