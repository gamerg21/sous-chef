# Sous Chef for iOS

A native SwiftUI port of Sous Chef for iPhone and iPad (iOS 26+). It works on
its own, syncs through the person's iCloud, and can optionally act as a
companion to a self-hosted Sous Chef server.

## What's in it

| Tab | Web equivalent | Notes |
| --- | --- | --- |
| Pantry | Inventory | Pantry, fridge and freezer with brand, amounts, expiry (quick durations or a calendar) and nutrition; VisionKit barcode scanning with Open Food Facts lookup, and label scanning for products it doesn't know. |
| Recipes | Recipes | Library, editor, import from a link (schema.org JSON-LD), pasted text, or photos and screenshots of cookbook pages, pantry readiness, nutrition, sharing. |
| Cook | Cooking, Plan | Recipes ranked by what you have, cook mode with timers, and pantry deduction. "This week's plan" plans recipes by day and meal, shows their readiness, and adds the week's combined shortages to the shopping list, one row per food, showing what's already on it. |
| Shopping | Shopping list | Aisle grouping, AI aisle sorting, putting purchases away into the pantry, and clearing the list or deleting selected items together. |
| Community | Community | Browse new, trending, top and pantry-matched recipes, like, rate, leave tips and follow cooks; save recipes and take their updates; publish with Sign in with Apple or through a server. |

Settings (the toolbar button on every tab) covers iCloud, the companion server,
Apple Intelligence, Open Food Facts, expiry reminders, and recipe import/export
in the same JSON format as the web app.

## Expiry reminders

Pantry's "Use soon" section and Cook's **Use it up** list use the window set in
Settings (3 days unless changed). The opt-in daily reminder is a local
notification at the chosen time, 09:00 by default. The app schedules one per day
for the next 14 days, each built from that day's list. Days with nothing expiring
get no notification. Pantry changes and bringing the app to the foreground
reschedule them. Expired food appears in reminders through the day after its
date ("expired yesterday"), then stops; "Use soon" keeps listing it. Tapping a reminder opens Cook's **Use it up** list; **Show in
Pantry** opens "Use soon". The rules (`Shared/ExpiringFood.swift`, Foundation
only) and the schedule (`Domain/ExpiryReminderSchedule.swift`) are unit tested.
See [expiry reminders](../docs/EXPIRY_REMINDERS.md).

The main navigation is the system `TabView`, so it gets the Liquid Glass tab bar,
minimizes while scrolling, and becomes a sidebar on iPad.

## Build and run

Open `ios/SousChef.xcodeproj` in Xcode 27 and run the **SousChef** scheme. The
project uses folder-synchronized groups, so new files under `SousChef/` are
picked up without editing the project file.

From the command line:

```sh
cd ios
xcodebuild -scheme SousChef -destination 'platform=iOS Simulator,name=iPhone 18 Pro' build
xcodebuild -scheme SousChef -destination 'platform=iOS Simulator,name=iPhone 17' test
```

Launch arguments: `-seedSample` fills an empty kitchen with sample data, and
`-uiTesting` uses an in-memory store.

### On a Mac

The App Store also offers the iPad app on Apple silicon Macs ("Designed for
iPad"). To run it there, choose the **My Mac (Designed for iPad)** destination in
Xcode; the Mac has to be registered to the team, which Xcode offers to do the first
time.

On a Mac the app uses an ordinary sidebar (`NavigationSplitView`) instead of the
adaptable tab view, whose sidebar button turns into the iPad tab bar there.
Its toggle, `SidebarButton`, sits at the leading edge like other Mac apps and
moves into the content toolbar when the sidebar is hidden.

On a Mac, full-screen covers and sheets presented from other sheets don't
inherit the SwiftUI environment. Views that read `Kitchen`, the community objects
or the model container crash when that happens, so every `.sheet` and
`.fullScreenCover` passes them on again with `.kitchenEnvironment()`. Test new
sheets on a Mac, including onboarding on a fresh install.

### Signing and capabilities

The target uses team `X423ZKYPDN` and bundle ID `com.georgevina.souschef`. The first
signed device build registers these capabilities for the App ID:

- **Sign in with Apple** (`com.apple.developer.applesignin`), for the optional
  community account.
- **iCloud (CloudKit)** with container `iCloud.com.georgevina.souschef`, plus push
  notifications and the remote-notification background mode for CloudKit changes.
  `CKSharingSupported` in the Info.plist lets the app accept kitchen invitations.
- **iCloud key-value storage** (`com.apple.developer.ubiquity-kvstore-identifier`),
  so a person's other devices follow when they join or leave a household.

Private Cloud Compute (`com.apple.developer.private-cloud-compute`) is a managed
entitlement Apple granted to the George Vina team (X423ZKYPDN). Automatic signing
can't add it on its own: enable it on the App ID under Additional Capabilities
in the developer portal, then let Xcode refresh the profile. Builds signed by a
team without it fail to sign; remove the key from `SousChef.entitlements` to
fall back to the on-device model.

iCloud containers can't be deleted once created, so choose the final bundle ID
and container name before the first signed build. Unsigned simulator builds
detect the missing entitlements and fall back to local storage and the
on-device model instead of crashing.

## Data

Everything lives in a local SwiftData store. With iCloud on, `Cloud/CloudSync.swift`
syncs it with `CKSyncEngine` to the "Kitchen" zone in the person's private
CloudKit database (or, for a household member, the owner's shared zone). There
is no Sous Chef-operated backend.

- Each synced model is one record: type = model name, record name = the model's
  `uuid`. `Cloud/CloudRecordMapping.swift` lists the synced fields (unit tested);
  `needsPush`, `syncBase`, `photoNeedsUpload`, `syncedFavorited` and `Tombstone`
  stay on the device. Photos travel as `CKAsset`s.
- Local edits are read from SwiftData's history; CloudSync's own writes are
  saved under the `CloudSync` author and skipped. Conflicts merge field by
  field against the last fetched copy (`CloudRecordMeta`): an edit on one side
  wins, the same field edited on both keeps this device's value, and pantry
  amounts add both changes. Duplicate unchecked shopping items are collapsed.
- The first sync of a zone (including the upgrade from SwiftData's built-in
  mirroring, whose `com.apple.coredata.cloudkit.zone` is left in place for
  older versions) uploads everything on the device.
- New models and fields need no setup step: CKSyncEngine creates record types
  and fields in the CloudKit development environment as it saves. Deploy the
  schema to production from the CloudKit Console before a TestFlight or App
  Store build. A field is only created once a value is saved in it, so first
  compare the development schema with `CloudRecordType.schema`
  (`xcrun cktool export-schema --team-id X423ZKYPDN --container-id
  iCloud.com.georgevina.souschef --environment development`, with a management
  token saved by `xcrun cktool save-token --type management`) and import any
  missing fields; a field missing in production fails every save that uses it.

### What's new

`Features/Onboarding/WhatsNew.swift` shows "What's new" once after an update
to a new major or minor version (1.1, 2.0), never for a patch (1.1.x), whose
App Store update notes are enough. Fresh installs finish onboarding instead and
it's recorded as seen (`whatsNew.seenRelease`). Add an entry to
`WhatsNew.releases` for each feature release; a release without one shows
nothing. `-uiTesting -showWhatsNew` shows it in tests.

For App Store screenshots of Settings > Household, launch with
`-uiTesting -seedSample -demoHousehold -openHousehold`: a made-up shared
kitchen (`HouseholdSharing.isDemo`), since the simulator has no iCloud account.

### Households

A household is the owner's "Kitchen" zone shared with other Apple IDs through
a zone-wide `CKShare`; no server is involved, and members need an iPhone, iPad
or Mac. `Cloud/HouseholdSharing.swift` creates the share (read-write,
invited people only), invites, resends, removes, stops sharing and leaves.
The share is saved only together with its first invitee, and removing the last
person (or finding a share with no one else in it) deletes it, so a kitchen
with no one invited is never shared.
A member's device checks the shared zone at launch and on returning to the
app (CloudKit doesn't always report a removal promptly); when it's gone, the
device clears the shared kitchen behind a "Switching kitchens" placeholder,
since deleting items a screen still shows crashes SwiftData, and refetches its
own kitchen.
Items deleted on another device (a household member, or the companion server)
are marked in `Kitchen.deletedElsewhere` before they're deleted here, and
CloudSync waits a moment before deleting. Every screen about one item wraps its
body in `DeletedElsewhereGuard`, which shows "Deleted on another device"
instead of reading the item. Wrap new single-item screens the same way.

Shake to undo: deletes the person makes (`delete(_:undoable: true)`, and
Clear checked) register on `Kitchen.deletionUndo`, which restores the items
from their synced fields under the same ids, so the household gets them back
too. A `UIWindow` shake override shows `UndoDeleteOnShake`'s sheet ("Bring
back Lemons?"). It's separate from the window's undo, which text fields use,
and it's cleared when the device switches kitchens.
Settings > "Undo button after deleting" (`undo.showsBar`, off by default) also
shows a "Deleted … · Undo" bar at the top for five seconds after each delete.
Inviting (`Cloud/HouseholdInvites.swift`) picks a person from Contacts with one
tap (`CNContactPickerViewController`, no Contacts permission); it's the only
way to invite from iOS. A contact's addresses are tried best first (iPhone and
mobile numbers, other numbers, emails) with `shareParticipant(forPhoneNumber:)`
/ `forEmailAddress:`, and the first whose identity `hasiCloudAccount` becomes the
participant (else the first CloudKit accepted). The share carries the kitchen's
title and the app logo as its thumbnail. The link sent is
`souschefkitchen.app/join#<token>` (`InviteLink`), not the icloud.com one, so
Messages shows Sous Chef's own preview; the token stays in the fragment, the
website (`sous-chef-website`, `/join` and `/.well-known/apple-app-site-association`)
never receives it, and the app (`applinks:souschefkitchen.app`) rebuilds only an
icloud.com share link from it, fetches its metadata and checks the container
before showing the join sheet. Messages opens addressed to them with the link;
without Messages it falls back to the share sheet. CloudKit doesn't name a
participant until they accept, so the name picked from Contacts is remembered
by address (UserDefaults and iCloud key-value storage) and shown for pending
invitations. `App/AppDelegate.swift` hands accepted
invitations to it, and `JoinHouseholdSheet` asks whether to bring the
member's kitchen along (uploaded into the shared zone) or start fresh with the
owner's (the device is cleared only once its kitchen is safely in the
member's personal zone). Either way the member's personal zone is left as it
was and comes back if they leave or the owner stops sharing.

A member's device syncs only the shared zone, through their shared database;
the scope is saved per device and in iCloud key-value storage. Households and
the companion server are one or the other: the server can't be connected
while a kitchen is shared or joined, and households are unavailable while a
server is connected.

Test with two Apple IDs on two signed devices: invite by contact (one with
several numbers and emails too), check the pending name, resend, cancel an
invitation, accept from Messages
with the app closed and open, both join choices, simultaneous edits to the
same pantry item and shopping list offline, leaving, removing a person, and
stopping sharing.

## Apple Intelligence

`AI/KitchenAI.swift` picks the first available engine:

1. **Private Cloud Compute** (iOS 27+): Apple's larger model, run on Apple silicon
   servers that don't retain requests. No API key or third-party service.
2. **On-device Foundation Model** (iOS 26+).
3. **The connected Sous Chef server**, using the AI provider configured there.

It powers recipe ideas, from the pantry or open-ended (streamed with guided generation), reading package labels, reading recipes
from pasted text or pages without structured data, aisle sorting, and the
"Ask Sous Chef" chat in recipe and cook views. Ingredient amounts from pasted
text are parsed deterministically, so the model can't invent them.

Recipe and label scanning read photos on device with Vision. For recipe pages,
the plain text reader's ingredient and step lists win when the page has clear
sections and the model returns fewer lines. For package labels, the model
extracts name, brand, net contents, storage and the nutrition panel. Nutrition
is rescaled to per 100 g in code, and a value is kept only when its row appears
in the label text.

Brands are stored on the device and in iCloud. The server keeps brands only on
barcode records, so a connected server doesn't receive hand-entered brands.

## Siri and Shortcuts

`Intents/` exposes the kitchen through App Intents, so the same actions work
in Siri, Shortcuts, Spotlight and the Action button. Everything runs on the
device against the local store; no API key is involved.

Apple's app schema domains don't include food, recipes or grocery lists, so
most of these are custom intents. Siri reaches them through the App Shortcut
phrases in `SousChefShortcuts.swift` (Apple allows ten), which work as soon as
the app is installed:

| Say | Intent |
| --- | --- |
| "What can I make with Sous Chef" | Ranks saved recipes by pantry coverage, favoring food that expires soon |
| "What's in my fridge in Sous Chef" | Lists what's on hand, optionally by location |
| "What's expiring in Sous Chef" | Food expiring in the next few days |
| "Add to my Sous Chef shopping list" | Siri asks what; "milk, eggs and bread" becomes three items |
| "What's on my Sous Chef shopping list" | Reads the open items |
| "I ran out of something in Sous Chef" | Empties the pantry item and adds it to the list; asks before acting on a close name match |
| "Give me a new recipe idea in Sous Chef" | Apple Intelligence drafts a pantry-first recipe and saves it if you say yes |
| "Shop for Pesto Pasta in Sous Chef" | Adds the recipe's missing ingredients to the list |
| "Save this recipe to Sous Chef" | Imports a recipe link, such as one Siri found or the page open in Safari, and saves it; a link already saved isn't duplicated |
| "Next step in Sous Chef" | Hands-free cooking: turns cook mode's page (also "previous" and "repeat") and reads the step, then how long each running timer has left |

"Check off" an item, Open Recipe, Start Cooking, and Save Recipe from Text
(copied or dictated recipe text; text that's only a link imports the page) are
available in Shortcuts. The save actions take a link or text parameter, which
is what lets Siri pass along a recipe it found or content from the screen;
whether it chains those steps is up to Siri.

### Apple Intelligence on iOS 27

Apple's clock (timers, alarms and stopwatches together) and reminders schemas
don't fit a kitchen, so Sous Chef adopts only the generic `system` domain, which
Apple Intelligence uses without a fixed phrase:

- `.system.open`: `OpenRecipeAssistantIntent` opens a recipe. It replaced Open
  Recipe's App Shortcut in 1.4.0, so on iOS 26 opening a recipe by voice needs
  a shortcut.
- `.system.searchInApp`: `SearchRecipesIntent` shows the recipe library filtered
  by a search.

Siri's personal context comes from Spotlight's semantic index. `KitchenIndex`
keeps three indexes (recipes, food on hand, and the open shopping list), rebuilt
a couple of seconds after any change to the shared kitchen and when the app
changes scene phase. On iOS 27 the entity queries also adopt
`IndexedEntityQuery`, so the system can ask for a rebuild.

Onscreen awareness tells Siri what "this" means: the recipe page and cook mode
annotate their `NSUserActivity`, and the recipe grid, pantry list and shopping
list map their rows to entities with `appEntityRows`
(`.appEntityIdentifier(forSelectionType:)`; the iOS 27.2 simulator's
`viewAnnotations()` doesn't report those, so only the activity annotations are
tested). Expiry reminders list their pantry items in
`appEntityIdentifiers` (iOS 27). Starting to cook, adding a recipe's missing
ingredients and adding to the list in the app donate the matching intents,
since App Intents only donates the actions Siri and Shortcuts run.

`SousChefUITests` runs every intent out of process through Apple's App Intents
Testing framework (iOS 27 simulator), against a kitchen seeded by the
debug-only `ResetKitchenForTestsIntent`:

```sh
xcodebuild -scheme SousChef -destination 'platform=iOS Simulator,name=iPhone 18 Pro' -only-testing:SousChefUITests test
```

Spoken phrases still need checking by voice on a device with Siri, since
automated tests can't exercise speech recognition.

## Widgets and Live Activities

The `SousChefWidgets` extension (`SousChefWidgets/`, bundle ID
`com.georgevina.souschef.widgets`) adds Home Screen and Lock Screen widgets and
cook mode's Live Activity. Like the share extension, it's signed with the
`group.com.georgevina.souschef` App Group and carries the app's
`MARKETING_VERSION` and `CURRENT_PROJECT_VERSION`. Code both targets need lives
in `WidgetShared/`.

| Widget | Sizes | Tap opens |
| --- | --- | --- |
| Tonight's Meal | small, medium, Lock Screen rectangular and inline | The week plan (medium also links the recipe) |
| Use Soon | small, medium, Lock Screen rectangular | Pantry's "Use soon" section |
| Shopping List | small, Lock Screen rectangular, circular and inline | Shopping |

Widgets never open the iCloud-synced SwiftData store. The app writes a small
JSON `KitchenSnapshot` (`WidgetShared/KitchenSnapshot.swift`) to the App Group
after each kitchen change, including meal plan changes (`Kitchen.changed()`),
after a server sync, when it becomes active, and when it goes to the
background, and reloads the widget timelines only when the snapshot changed
(`Domain/WidgetSnapshotWriter.swift`). Widgets add an entry at each midnight so
day counts stay right between changes.

Use Soon lists what `ExpiringFood.find(in:within:)` (`Shared/ExpiringFood.swift`)
finds with the "expiring soon" window from Settings, read from the App Group, so
it matches the Pantry's "Use soon" section and the reminders. Changing the window
refreshes the snapshot.

**Tonight's Meal** shows `Kitchen.tonightsMeal(now:)`: today's uncooked dinner,
otherwise today's next uncooked meal. It shows the recipe, meal, servings and
pantry readiness at the planned servings ("Ready" or "Missing 2"). The snapshot
also carries tomorrow's meal, so the widget moves on at midnight before the app
runs again. Cooked meals drop out as soon as they're cooked. When nothing is
planned it says "Nothing planned" and opens the plan. Recipe photos are shrunk
to a small JPEG in the App Group (`WidgetPhotos/`, named after the photo's
contents, old ones removed); without one it shows an icon.

Older snapshots decode without the newer sections (`tonight`, `tomorrow`,
`expiringWindowDays`), and an unreadable section is dropped rather than losing
the whole snapshot. To add a widget for new data, add an optional property to
`KitchenSnapshot`, decode it in `init(from:)`, fill it in
`WidgetSnapshotWriter.snapshot(of:)`, and add a widget to `SousChefWidgetsBundle`.

**Links.** Widgets and notifications lead to the same places through
`KitchenLink` and `AppNavigator.go(to:)`: `souschef://pantry`, `recipes`, `cook`,
`shopping`, `community`, `souschef://pantry/use-soon`,
`souschef://cook/use-it-up`, `souschef://plan` (Cook's week plan) and
`souschef://recipe/<id>`.

**Notifications.** `Domain/AppNotifications.swift` is the app's one
notification delegate and registers every category together (expiry
reminders' `expiry-reminder` and cook timers' `SOUSCHEF_COOK_TIMER`), since
`setNotificationCategories` replaces the whole set. Expiry reminder taps are
routed as described under Expiry reminders.

**Resuming a recipe.** Cook mode's state (the page, the ingredients ticked
off, the timers and the planned meal) lives in a `CookSession` kept by
`CookSessionStore` (`Features/Cook/CookSession.swift`), not in the screen.
Every "Cook" button calls `CookSessionStore.start`, and `RootView` presents
cook mode from the store (`hostsCookMode()` in `Features/Cook/CookResume.swift`).
Closing cook mode sets the recipe aside: a bar above the tab bar
(`CookResumeBar`, a `tabViewBottomAccessory`; a floating bar on iOS 26.0 and
on a Mac) shows the recipe, the step and the next timer, and reopens cook mode
where it was. "Finish", "Finish without updating" and the bar's Stop button end
the session and its timers; so does closing cook mode after the pantry update.
A recipe that was only opened, with nothing ticked, no timer and no step past
the first, isn't kept. One recipe is in flight at a time: starting another asks
before replacing it. The session is saved in `UserDefaults` (`cook.session`,
not with `-uiTesting`), so quitting the app keeps it; a relaunch returns to cook
mode if the app quit there. It's dropped at launch or on returning to the app
once the recipe is gone or 12 hours have passed since it was touched or its
last timer finished. Covered by `CookSessionTests` and the `ResumeCookingTests`
UI tests.

**Cook timers.** Starting a timer in cook mode starts one Live Activity for the
recipe (`NSSupportsLiveActivities` is in `SousChef-Info.plist`). It lists every
timer, counts down the next to finish in the Dynamic Island, and uses
`Text(timerInterval:)` and `ProgressView(timerInterval:)` so it ticks without
updates from the app. Removing timers updates it, and ending the recipe ends it;
closing cook mode leaves it and the timers running. After a relaunch the
restored session's timers take back their activity, notifications and alarms
(`adopt`), and any that belong to no timer are cleared (`clearLeftovers`, in
`Features/Cook/CookTimerAlerts.swift`). Tapping the activity, a timer's
notification or the alarm's Open button goes back into cook mode
(`souschef://cook/now`). Each timer also schedules a local
notification with sound (identifiers `souschef.cook-timer.<id>`, category
`SOUSCHEF_COOK_TIMER`), so it's heard with the app in the background or the phone
locked. Notification permission is asked the first time a timer starts. With
the app in the foreground the alert still shows as a banner with sound, since
the cook may be on another screen, alongside the in-app timer strip and haptic.

The activity's stale date is the next timer's end, so the system re-renders it
then and the next timer reads "Done" without the app. A ringing alarm's Stop
(`StopCookTimerAlarmIntent`) and Open buttons re-sort the activity from its own
state (`CookTimerAlerts.refreshActivity()`), and `CookSessionStore` re-syncs
when a timer finishes with the app open and when the app returns to the
foreground. The Lock Screen fits two timers under the next one;
from four timers it shows one and "+N more". Smaller rows show timers with an
hour or more to go as "2h 59m" (`Text(.durationOffset(to:), format:)`, which
also ticks on its own). A timer without an alarm gets a Time Sensitive
notification so it breaks through Focus; this needs the
`com.apple.developer.usernotifications.time-sensitive` entitlement and the Time
Sensitive Notifications capability on the App ID.

On a Mac ("Designed for iPad") and wherever Live Activities are turned off, only
the notifications are used. The in-app timers never depend on either.

## Share sheet

`ShareExtension/` puts Sous Chef in the share sheet, so a recipe page in
Safari (or any app that shares a link) is two taps away: Share, then Sous Chef.
Shared recipe text works too, and text that's only a link imports the page.

The extension doesn't import anything itself. It drops the link or text into
`Shared/SharedRecipeInbox.swift`, an App Group (`group.com.georgevina.souschef`)
that both targets are signed with, and closes. The next time Sous Chef becomes
active it switches to Recipes and runs each shared item through the usual
import sheet and recipe editor, so nothing is saved without review and the
extension needs neither the kitchen store nor Apple Intelligence. A page that's
already saved opens instead of importing again.

The confirmation stays up with an "Open Sous Chef" button, since the recipe
isn't saved until it's reviewed. Share extensions have no API for opening their
app, so the button asks the application found up the responder chain to open
`souschef://shared` (the app's URL scheme); if that ever stops working, the
sheet tells the cook to open Sous Chef from the Home Screen instead.

## Companion server sync

`Server/CompanionServer.swift` talks to an existing Sous Chef server through the
same `/api/auth` and `/api/kitchen` endpoints as the web app. No server changes
are required.

- The device store is the working copy, so the app works offline.
- Each sync pushes local changes (creates, updates and deletion tombstones), then
  mirrors the server's pantry, recipes, shopping list and meal plan (servers without meal planning are skipped for plans).
- Edits merge field by field, so two people in one household editing offline
  don't lose each other's changes (`Server/SyncMerge.swift`, unit tested). Each
  pantry item, recipe, shopping item and planned meal keeps `syncBase`, the
  server's fields as of the last sync. A push sends only fields changed since
  then; a pull keeps unpushed local edits and takes every other field. The same
  field edited on both sides: the latest pusher wins. Records synced before
  this have no base yet, so their first push sends every field.
- Pantry amounts push as `quantityDelta` (or the amount itself after a unit
  change), so concurrent deductions add up. Favorites push with
  `recipes:setFavorite`, and new shopping items with `mergeDuplicate`, so two
  people adding "milk" offline end up with one item. Older servers without these
  get the absolute amount, `recipes:toggleFavorite`, and a plain add.
- On first connection, records that already exist on both sides (same name, and
  for pantry items the same location and unit) are paired instead of duplicated,
  and take the server's copy.
- Cooking while connected runs `cooking:cookRecipe` on the server, preserving
  its atomic inventory deduction. Offline, the same plan is applied locally.
- Recipe photos upload through `/api/files`, and server photos download.
- Used-versus-thrown-away outcomes (`PantryOutcome`) push through `expiry:record`,
  which is idempotent by the outcome's UUID (`clientId`), and this month's and
  last month's pull through `expiry:list`. Servers without those operations
  are skipped, and outcomes stay on the device and in iCloud. Outcomes from
  server-side cooking arrive by pull, not recorded twice on the device.
- The session token is kept in the Keychain; switching kitchens replaces the
  device's server-linked data with the chosen kitchen.

With iCloud on and several devices connected to the same server, each device
syncs with both. Brief duplicates are possible if two devices create the same
item before either syncs.

## Community

The Community tab talks to the recipe community through `Server/CommunityClient.swift`
([API v2](../docs/COMMUNITY_API.md)): directly, or through a connected Sous
Chef server. Screens live in `Features/Community`.

- **Feed** (`CommunityFeedView`, `CommunityFeedModel`): New, Trending, Top,
  From your pantry (best pantry match first, "You have 5 of 7" and what's
  missing) and Following, tag chips, search as you type, pull to refresh, and
  paging through `CommunityFeedPager`. Photos load through `CommunityPhoto`.
- **Recipe** (`CommunityRecipeView`, `CommunityRecipeModel`): cook and Follow,
  like, rating summary, pantry match, ingredients and steps, Share (when the
  community gives the recipe a share link), Save to my recipes, "I made this"
  (stars and a tip of up to 280 characters) and tips from other cooks.
- **Cook profile** (`CookProfileView`): bio, counts, Follow, Block and recipes.
- **Likes, follows and saves** are kept by `CommunitySocial`, so every screen
  agrees. Changes show at once and roll back if the community refuses them.
  Without an account they open `CommunityAccountPromptSheet`: Sign in with
  Apple, or with a server connected, a note that the account is connected on
  the server's web app.
- **Updates to saved recipes**: `CommunityUpdateChecker` asks when Community
  appears and when the app comes to the foreground, at most every 15 minutes.
  Community shows a banner, `CommunityUpdatesView` lists the recipes with
  Update and Not now, and `CommunityUpdateNotice` sits on the saved recipe's
  page. Updating replaces the copy's title, description, photo, ingredients
  and steps; notes, favorites and cooking history stay.
- **Share links**: `https://souschefkitchen.app/r/<id>` opens the recipe
  (`CommunityLink`, `AppNavigator.open(communityLink:)`), after the guidelines
  if they haven't been agreed to, with "Recipe not found" when it's gone. The
  link reaches the app through `applinks:souschefkitchen.app`; the website's
  `/.well-known/apple-app-site-association` must list `/r/*` beside `/join`.
- **Older communities and servers** (no API v2, `client.capabilities`): the tab
  lists and searches, recipes can be saved, reports go by email, and nothing
  social is shown.

`CommunityTests` (UI tests) run against a development community, never
production. They skip unless the test runner gets its address, and the
signed-in ones a throwaway publisher token:

```sh
TEST_RUNNER_COMMUNITY_TEST_URL=https://<deployment>.convex.site \
TEST_RUNNER_COMMUNITY_TEST_TOKEN=<token> \
xcodebuild -scheme SousChef -destination 'platform=iOS Simulator,name=iPhone 17' \
  -parallel-testing-enabled NO -only-testing:SousChefUITests/CommunityTests test
```

Debug builds take a few launch arguments for this (`App/CommunityTestSession.swift`,
compiled out of Release): `-community.url <address>` picks the community,
`-communityTestToken <token>` signs in without Sign in with Apple (which the
simulator can't run), `-resetCommunityState` forgets the guidelines agreement,
hidden recipes, blocked cooks and saved copies, `-communityStaleSaves` makes a
recipe saved in that launch offer an update, and `-whatsNewVersion 1.3.0`
previews a release's What's New.

`CompanionCommunityTests` cover the same screens through a connected server.
They need a running Sous Chef 1.3.0 server linked to a development community,
and an account on it whose community account is connected and whose kitchen
has something in stock; without all three variables they skip:

```sh
TEST_RUNNER_COMPANION_TEST_URL=http://localhost:3000 \
TEST_RUNNER_COMPANION_TEST_EMAIL=<email> \
TEST_RUNNER_COMPANION_TEST_PASSWORD=<password> \
xcodebuild -scheme SousChef -destination 'platform=iOS Simulator,name=iPhone 17' \
  -parallel-testing-enabled NO -only-testing:SousChefUITests/CompanionCommunityTests test
```

They connect in Settings as a person would and leave the simulator's app
connected to that server; delete the app from the simulator before running
`CommunityTests` there.

## Community account

Browsing, saving and reporting community recipes need no account. Liking,
following, rating and publishing without a connected server use a community
account from Sign in with Apple
(`Server/CommunityAccount.swift`, `Features/Community/CommunityAccountViews.swift`).

- The community address defaults to `SousChefCommunityURL` in
  `SousChef-Info.plist`, the production community
  (`https://silent-gerbil-530.convex.site`). A custom address in Settings
  overrides it, and a connected server uses its own community connection.
- The system button asks only for the name scope, with a SHA-256 nonce the
  server checks. The server returns a 90-day publisher token, kept in the Keychain
  with the account's name and Apple user ID.
- The app checks the Apple ID credential state at launch and when it becomes
  active, and listens for credential revocation; a revoked or missing credential
  signs out locally.
- Settings → Community account shows the name, Profile (display name and bio,
  `CommunityProfileEditor`), My shared recipes (public, unlisted, not shared,
  under review or removed by a moderator), Sign out, and Delete community
  account, which removes the account and what it shared on the server and
  revokes the Apple sign-in. With a server connected, the profile and shared
  recipes are those of the account connected on the server.
- Unsigned simulator builds lack the entitlement: sign-in shows an error
  instead of crashing.

## App Review notes

- **AI:** only Apple's Foundation Models framework runs in the app. The optional
  server fallback uses the person's own server and their own provider key.
- **Companion server:** a client for self-hosted software the person runs, like
  Home Assistant or Jellyfin apps. The app is fully functional without one.
  Reviewers can use the web demo or a test server.
- **App Transport Security:** `NSAllowsArbitraryLoads` is set because home servers
  are often plain HTTP on LAN IPs, `.local` names or Tailscale addresses. The app
  warns before sending a password over HTTP to a public host.
- **User-generated content (1.2):** community recipes are hidden until the person
  agrees to the community guidelines (zero tolerance for objectionable content and
  abusive users; versioned, stored on the device), including a recipe opened
  from a share link. Every community recipe has **Report recipe**, **Hide
  recipe** and **Block <cook>** in its detail menu and long-press menu, and
  every tip has **Report tip** and **Block <cook>** in its own menu. Reports
  (reason plus optional note) go to the community's moderators from inside the
  app; a community that can't take them gets the report by email to
  community@souschefkitchen.app through Mail, a `mailto:` link, or copyable text.
  Reported and hidden recipes, reported tips and blocked cooks (their recipes
  and tips) disappear at once and can be restored in Settings → Blocked cooks
  and hidden recipes. A built-in whole-word profanity and slur filter hides
  matching recipes and tips, and the community refuses such text when it's posted. Publishing
  also requires accepting the guidelines. Reports are reviewed within 24 hours;
  Settings links the guidelines and the contact address. Code:
  `Domain/CommunityModeration.swift`, `Features/Community/CommunitySafety.swift`.
- **Sign in with Apple (4.8, 5.1.1(v)):** sign-in is only needed to like, follow,
  rate and publish; browsing, saving and reporting work without an account. The app uses
  the system Sign in with Apple button, requests only the name, and never asks for
  a name or email afterwards (the name comes from Apple, or "Community cook"). A
  display name and bio can optionally be changed in Settings. Settings → Community account
  → **Delete community account** deletes the account and everything it published
  on the server and revokes the Apple tokens through Apple's REST API.
- **Privacy:** barcode lookups send only the barcode to Open Food Facts. Kitchen
  data stays on the device, in the person's iCloud, or on their own server.
