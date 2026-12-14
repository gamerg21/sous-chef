# Android feature coverage

The reference is the native iOS 1.3.2 app, build 40. Android is a separate
Kotlin and Jetpack Compose app. Its private SQLite kitchen works offline.
Production household sync is disabled. The [direct Chrome connection](ANDROID_CLOUDKIT_PROBE.md#direct-chrome-connection)
requires a provisioned site and live verification.

## Screen and integration audit

| iOS reference | Android implementation | Remaining work |
| --- | --- | --- |
| App, Onboarding, Settings | Five tabs and tablet rail, shopping badge, three-page welcome, What’s new on upgrades with Settings replay, Sync and Storage with pending changes, kitchen switching and recipe backups, settings for Household, companion server, Notifications, Community, Intelligence and Lookups with model controls, Shortcuts, Undo and About, light and dark colors | Physical TalkBack, full visual comparison and large text in remaining dialogs |
| Pantry | Add, edit, partial and full swipes, long press, delete and undo, name and category placement rules, on-device storage suggestions, photos, notes, brand, live and still-photo barcode scanning, offline label scanning and reviewed extraction, package counts, nutrition, natural name sorting, location counts, accent-insensitive search with location filters, Use soon preview, relative expiry labels and adaptive two-column sections, quick quantity changes, name suggestions, per-batch refill switches, quantity buttons, storage explanations, concurrent edit review, monthly outcomes and interactive location, freshness, category and expiry panels | Physical barcode and package camera capture, physical folding display review |
| Recipes | Adaptive grid, grouped add menu, accent-insensitive search with position recovery, favorites, long press, delete and undo with linked meals, ready and tag filters, inline step editing, searchable ingredient links, draft recovery after conflicting edits, drag and button reordering, individual tags, draft discard review, scaling, stated and pantry-estimated nutrition, notes, photos, text sharing, review for pasted text, JSON and URLs, incoming text and link shares with offline lookup of saved pages, multi-page English scans, on-device text extraction, reviewed on-device and companion recipe ideas, popular, recent, quick, almost-ready, expiry and tag filters, wide library, expandable recipe details, pantry coverage and per-ingredient shortages, pinned cooking action, source links and on-device recipe chat | Physical cookbook camera capture, live companion provider output and physical folding display review |
| Cook | Today’s planned meal with scaled cooking and a refreshed review after household edits, ranked suggestions with Cook and Add to list swipes, on-device and server recipe drafts, use it up with adjustable expiry window, ingredient checklist, swipe and button navigation, wide and folding layouts, screen stays awake, on-device recipe chat, resume bar, paused cooking across household edits, inline timers that follow step edits, expanded countdowns, foreground alerts across screens, Stop and Open actions, grouped pantry review, offline and shared server cooking with receipt recovery | Physical fold, audible alerts and physical-device exact alarm timing, real shared household changes during cooking |
| Plan | Agenda and weekly grid, side-by-side and stacked Cook layouts, accent-insensitive recipe search, drag to add and move, serving steppers, notes, snacks, review of concurrent changes, multiple meals per slot, status, swipe and long press, delete and undo, weekly groceries with separate addition and top-up counts, `souschef://plan` | Physical folding display review and live household sync |
| Shopping | Partial and full swipes to delete, repeated quick entry with retry, reviewed multi-item lists, aisle guesses, grouping and reviewed on-device recategorization, check off, edit with conflict review, share open rows, notes, optional amounts, category editor, multi-select, removal review across household edits, clear and undo, weekly shortages, trip progress ring, recipe unlocks, shopping insights, grouped units, expiry shortcuts, review of competing offline purchases and updated iCloud and server requests | Simultaneous checkout on a physical iPhone and Android device, physical folding layout checks |
| Community | Branded recipe links, guest browsing, adaptive cards, search, tags, sorting, From your pantry ranking and missing ingredients, pagination, email and Apple sign-in, public cook statistics and actions, guest prompts, immediate likes and follows, Following, ratings, paginated tips, public and unlisted publishing, updates, unpublishing, shared recipe list, local matching and saving, save counts, saved-copy revision checks and confirmation, recipe and tip reports, block confirmation, hiding, local content filtering, moderator client methods, custom HTTPS service, companion browsing, linked profiles, social actions, server filters, offline saves, shared revision review and publishing through the linked account, v1 browsing and saving | Site association for direct taps, TalkBack review, Apple Services ID setup and real Chrome return, live login and recovery, production report delivery, publishing through older servers and live cross-device publishing |
| Cloud and household | [Development browser experiment](ANDROID_CLOUDKIT_PROBE.md) with Mac owner and Pixel guest, manual native test sync with a header shortcut, pull-down review, per-kitchen confirmation times, isolated offline caches and batched uploads, field and recipe line merges, recipe, amount and unit review, and one automatic conflict retry, photo transfer, invitation links, join choices, recovery after an interrupted acceptance, member list, owner setup, controls, removal and reviewed restoration of offline copies, reviewed local and personal iCloud copies, member leave confirmation, optional return to personal iCloud and a gated Chrome Custom Tab connection | Hosted verification, live guest sign-in, participant visibility and leave, production authentication, background delivery, live owner setup, share changes, migration, live owner removal and recovery, and legacy mirroring data |
| Companion server | [HTTPS and confirmed local HTTP](../android/README.md#companion-server), server account creation, protected session, same-kitchen sign-in after expiry, scoped household selection, manual and automatic foreground sync, separate opt-in HTTPS background sync, pull-to-refresh, offline edits, field merge, recipe, amount and unit review, purchase review, photo transfer, multi-batch uploads, linked meals, recent outcomes, deletion checks, shared cooking, reviewed local imports and interrupted sync recovery | Overnight delivery, reboot recovery, home Wi-Fi connections and public certificate chains. Public HTTP stays blocked. |
| Kitchen intents | [Kitchen assistant](../android/README.md#kitchen-assistant) with typed and device speech input, reviewed grocery actions, filtered inventory, expiry window, shopping list, offline English readout, recipe lookup, pantry suggestions and drafts from the device or server. Recipe detail handles cooking and shortages. | Live App Actions invocation, speech recognition, audio verification and iOS background writes |
| Platform integrations | Android share sheet for recipe text, native date picker, CameraX preview, camera intent, single and multiple image pickers, Android timer alarms, countdown notifications, daily expiry reminders with recipe and pantry actions, three home widgets, four long-press shortcuts, 17 pinnable actions, local search and kitchen links | Physical camera and exact alarm checks, physical launcher placement, lock screen delivery, silent mode behavior and background household refresh |

## Evidence and boundaries

- [iOS stars](../ios/SousChef/Features/Community/StarRating.swift)
  and the [rating sheet](../ios/SousChef/Features/Community/MadeItSheet.swift)
  use one adjustable control. The [Android picker](../android/app/src/main/java/com/georgevina/souschef/CommunityRating.kt)
  exposes one range to accessibility services and five 48 dp touch targets.
  Averages round to half stars at the same quarter-star thresholds.
  A long paste stops before a partial grapheme. Android counts the
  Community API’s 280 Unicode code points. Swift counts extended grapheme
  clusters, so some emoji sequences can reach the Android limit sooner.
- [Compose tests](../android/app/src/testDebug/java/com/georgevina/souschef/CommunityRatingTest.kt)
  cover rounding, keyboard controls in both layout directions, range
  limits and pasted tips. The [isolated Pixel test](../android/README.md#isolated-rating-check)
  verified Android’s increment, decrement and set-progress actions,
  disabled controls during submission, editing by touch and both removal
  choices. The dark-theme captures show a 4.5 average and a four-star
  selection at 1.5× text size. The test used simulated replies. Spoken
  TalkBack feedback, physical haptics and live publication remain unverified.
- As in [iOS tips](../ios/SousChef/Features/Community/CommunityTipsSection.swift),
  Android shows the age of each tip when the service supplies a valid
  timestamp. Android uses its system date format for older tips. The
  Pixel check paired a two-hour-old tip with one missing its date.
  [Service tests](../android/app/src/test/java/com/georgevina/souschef/CommunityTest.kt)
  cover recipe details, paginated tips and malformed dates.

- [iOS Settings](../ios/SousChef/Features/Settings/SettingsView.swift)
  opens separate forms for kitchen and feature preferences.
  [Android Settings](../android/app/src/main/java/com/georgevina/souschef/KitchenSettings.kt)
  uses the toolbar and Android Back to retrace nested screens. Returning
  from Household or Companion server restores the parent’s scroll position
  in Sync and Storage or Intelligence and Lookups. The paired server and
  direct Community controls scroll together. Each filter list still uses
  its own service. The [iOS expiry picker](../ios/SousChef/Features/Settings/ExpiryReminderSection.swift)
  corresponds to five wrapping choices on Android.
- [Compose checks](../android/app/src/testDebug/java/com/georgevina/souschef/SyncStorageFlowTest.kt)
  exercised the linked server and direct Community filters and the return
  from Companion server at 320 × 360 dp with double text. The
  [isolated Pixel check](../android/README.md#isolated-settings-check)
  covered kitchen details, a pending edit, display names and roles,
  reminder preferences, direct Community safety, model settings and
  shortcuts. Six dark-theme captures were inspected. A navigation
  regression initially left Settings open on the first tap. The check
  now distinguishes page headings from list labels. The Pixel used
  generated household data and did not test an active server connection,
  live iCloud membership or TalkBack during this flow.

- The [iOS join sheet](../ios/SousChef/Features/Settings/JoinHouseholdSheet.swift)
  keeps the invitation open after a join error. The
  [Android review](../android/app/src/main/java/com/georgevina/souschef/KitchenInvitation.kt)
  offers a manual retry for connection failures before the first Chrome
  reply. If Apple’s acceptance reply is missing, the
  [Chrome page](../scripts/cloudkit-bridge/app.mjs) retains the choice
  about local items and offers **Check access and sync**. It checks
  membership without repeating acceptance. If the tab closes, reopen
  the original link and choose **I already joined**. Cancellation and
  process death discard the code on Android. [Transport tests](../android/app/src/test/java/com/georgevina/souschef/CloudTabTest.kt)
  cover remote errors and interrupted sends. Compose tests cover rotation,
  cancellation and deferral during publication. The
  [isolated Pixel flow](../android/app/src/androidTest/java/com/georgevina/souschef/InvitationDeviceTest.kt)
  waited for a recipe draft to close, simulated a site verification
  failure, then opened a simulated shared kitchen on explicit retry.
  Local food stayed in its own SQLite database. In a second run, the
  Pixel used Chrome’s verification service against the unresolved
  development host. The same retry dialog appeared before any code
  transfer. The successful retry used the simulated gateway in both runs.
  Neither run changed Apple membership. A further Pixel test interrupted
  the handoff after the code left the phone. The app sent the code once,
  stayed local and showed instructions for checking membership.
- [Browser tests](../scripts/cloudkit-probe/native.browser.test.mjs)
  using Apple’s SDK and simulated responses checked native and pasted
  invitations, a lost reply, a second interruption, a renamed kitchen,
  an account switch, an incorrect zone owner and cancellation. At 320 px
  both the access check and Cancel were visible. The paired Pixel run
  simulated an empty acceptance reply and verified exactly one acceptance
  request and one shared zone lookup before syncing.
- The [paired Pixel and browser test](ANDROID_CLOUDKIT_PROBE.md#paired-pixel-and-browser-check)
  verified a development invitation, two-page reads, offline edits, a
  missing write receipt, concurrent owner changes and a clean restore
  with a changed recipe photo. Two stock updates skipped the unchanged
  photo. An account switch during download preserved the old image.
  A retry and a fresh restore each fetched the new version once.
  The Pixel ran the native sync engine while
  Chromium ran the built page and Apple SDK. The test used a loopback
  relay and simulated Apple responses. Hosted Chrome and live iCloud
  participation still require separate verification.
- In the [Pixel sync dialog](../android/app/src/androidTest/java/com/georgevina/souschef/HouseholdRefreshDeviceTest.kt),
  leaving and resuming the activity kept one sync in progress. A browser
  close and a separate phone cancellation both left the original edit
  pending after SQLite reopened. The [paired test](ANDROID_CLOUDKIT_PROBE.md#paired-pixel-and-browser-check)
  also interrupted the browser after a simulated write. The next session
  confirmed the amount without uploading twice. Back in a physical Chrome
  Custom Tab fired the expected page event on a local test page. Delivery
  from the hosted site to the app still needs verification.
- The browser checks the signed-in account across page and photo reads
  and before returning write receipts. Simulated account changes during
  the first page and after a save stopped the paired Pixel transfer.
  Reconnecting preserved the offline edits and applied each deduction
  once. A separate [Pixel receipt test](../android/app/src/androidTest/java/com/georgevina/souschef/HouseholdTransferTest.kt)
  returned a conflict and a saved row together. Android kept the journal
  through a restart. The two edits used 75 g and 25 g from 500 g, leaving
  400 g with the owner’s note and checked grocery intact.

- [Shared recipe links](../android/app/src/main/java/com/georgevina/souschef/CommunityLink.kt)
  follow the [iOS Community navigation](../ios/SousChef/Features/Community/CommunityView.swift)
  through guidelines acceptance and into the recipe detail stack.
  Android also accepts a single URL at the end of a plain-text share.
  Android restricts decoded IDs to the recipe API’s 1–256 letters, digits,
  underscores and hyphens. The iOS URL parser also accepts spaces.
  A branded ID goes only to the direct Sous Chef service. A custom
  Community address stays selected until the user changes it.
- [Compose navigation tests](../android/app/src/testDebug/java/com/georgevina/souschef/KitchenFlowTest.kt)
  covered a pending draft, rotation, second link, custom service and
  empty recipe inbox. [Detail tests](../android/app/src/testDebug/java/com/georgevina/souschef/CommunityFlowTest.kt)
  used a recipe outside the feed, a hidden recipe, a failed download,
  retry and reopening the saved copy offline. The
  [installed Pixel test](../android/app/src/androidTest/java/com/georgevina/souschef/KitchenFeatureDeviceTest.kt)
  checked the package’s HTTPS filter, parsed a link, used a simulated
  detail response and reopened one copy in an isolated SQLite kitchen.
  In a separate [device run](../android/app/src/androidTest/java/com/georgevina/souschef/CommunityDeviceTest.kt),
  an in-memory service verified publishing, updating, taking down a recipe,
  saved revisions and account deletion with fictional cooks. The device
  also reopened an offline copy from an older Community service.
  Android has not verified the [site association](ANDROID_CLOUDKIT_PROBE.md#opening-an-invitation).
  Browser handoff, physical screen interaction and live publishing
  remain unverified.
- [Cook suggestions](../android/app/src/main/java/com/georgevina/souschef/CookViews.kt)
  follow [CookView](../ios/SousChef/Features/Cook/CookView.swift). The summary
  shows readiness and the number of recipes that use expiring food. The
  filters stack at larger text sizes. The upcoming meal and weekly plan
  appear below the summary. At larger text sizes an upcoming meal moves
  above it. A shared foreground clock updates the greeting, meal and expiry
  dates. Cook and the kitchen assistant use the same localized number
  ordering for otherwise tied titles. The
  [ranking tests](../android/app/src/test/java/com/georgevina/souschef/InsightsTest.kt)
  match the one-day and three-day [iOS examples](../ios/SousChefTests/ExpiryRemindersTests.swift)
  and distinguish batches from repeated references to one ingredient.
  A [320 dp layout test](../android/app/src/testDebug/java/com/georgevina/souschef/KitchenDisplayTest.kt)
  exercised both filters and the Cook accessibility action at double text
  size. The wide planner test still dragged a recipe into a lunch slot.
- On the [Pixel](../android/app/src/androidTest/java/com/georgevina/souschef/ExpiryDeviceTest.kt)
  a reminder opened matching recipes and a swipe started cooking. In a
  separate offline kitchen, tapping **Add to list** after a partial swipe
  topped up a recipe’s open blueberry entry from 20 g to 70 g. Repeating
  with a full swipe and the accessibility action left it at
  70 g and preserved the note, personal groceries and checked items.
  Swiping another recipe prompted before replacing the paused session.
  Canceling and tapping the original recipe’s **Resume** action reopened
  step two at double portions with the same checkmark and timer. Physical TalkBack remains
  unverified.
- [Starting or switching a cook](../android/app/src/main/java/com/georgevina/souschef/CookStart.kt)
  follows [the iOS resume prompt](../ios/SousChef/Features/Cook/CookResume.swift).
  Switching recipes identifies both dishes and counts only running timers.
  Android also asks before replacing one planned meal with a different
  meal of the same recipe, since each has its own portions and cooked flag.
  The recipe, current cook and pending meal are checked again before a
  switch. An unresolved companion cook can resume with its receipt token.
  SQLite rejects a replacement, changed portions, a new meal or a stop
  while that write is pending.
- On the Pixel a [planned switch](../android/app/src/androidTest/java/com/georgevina/souschef/CookDeviceTest.kt)
  showed breakfast before 11 and lunch at 11, then hid the planned meal
  the following day using an injected clock. Two active timers and one
  finished timer produced a warning about two timers. Changing lunch from
  four to six servings invalidated the first confirmation. After review,
  restarting the database showed the new meal at triple scale, no timers,
  unchanged stock and no meal marked cooked.
- [Cook mode](../android/app/src/main/java/com/georgevina/souschef/CookMode.kt)
  follows the [iOS step and finish screens](../ios/SousChef/Features/Cook/CookModeView.swift).
  The timer strip and step countdowns share one foreground clock. Both split
  layouts preview the next step. The finish screen groups deductions, missing
  items and manual checks. Each deduction shows the amount used and the
  remaining stock. The Android review keeps the update button in reach at
  large text sizes.
- Two [Pixel screen tests](../android/app/src/androidTest/java/com/georgevina/souschef/CookDeviceTest.kt)
  opened a four-serving meal for a two-serving recipe, checked off rice,
  started a five-minute timer and a custom timer, paused and reopened the
  SQLite kitchen with a new view model. One run used 200 g out of 500 g and
  added 120 g of beans to shopping. Reopening showed one cooked meal, 300 g
  of rice and four pending changes. In the second run a simulated owner
  reordered the steps and finished the meal during the pause. The timers
  followed the step. The Pixel offered Finish, retained the owner’s 300 g
  and queued no writes. These tests used isolated preferences and a fake
  household gateway. They did not contact Apple, publish widgets or schedule
  device alarms.
- The [finish transaction](../android/app/src/main/java/com/georgevina/souschef/CookingStore.kt)
  checks the selected kitchen, active session, full planned meal, recipe
  and computed deductions. The same dish and portions can belong to
  different meals. When a local write invalidates the preview, Android
  reloads the kitchen and asks for review. A stale close or timer callback
  cannot replace a newer session. Deleting a meal leaves the cook linked
  to the missing ID to prevent an unplanned deduction. Undo can reattach
  that meal. Favoriting uses the latest stored recipe, preserving another
  cook’s edits and last cooked time.
- A [Pixel finish test](../android/app/src/androidTest/java/com/georgevina/souschef/CookReviewDeviceTest.kt)
  kept the original screen open while a second connection applied simulated
  CloudKit snapshots. Moving dinner to lunch and increasing rice from 500 g
  to 600 g each stopped the old confirmation. No edits were pending and
  the timer survived. After review, the Pixel deducted 100 g and added
  one 40 g shopping line. The test dropped the reply to the atomic upload,
  reopened SQLite and confirmed one write batch, 500 g left and no pending
  edits. This exercises changes that have reached the local database.
  It cannot detect an edit still on another offline phone or establish
  live CloudKit delivery during cooking.
- In the second Pixel run the same recipe used the last 100 g of rice
  offline. A simulated household refill raised the shared total to 350 g.
  After a dropped reply and a restart of the store, the Pixel showed 250 g
  with the new note and expiry, one shopping line, and no repeat write.
  [Sync tests](../android/app/src/test/java/com/georgevina/souschef/CloudSyncTest.kt)
  cover a rejected deletion, a second refill after rejection, incompatible
  units on retry, explicit deletion and preservation of the original dated
  outcome. Android extends the [iOS quantity merge](../ios/SousChef/Cloud/CloudRecordMapping.swift)
  to lots removed by cooking. It keeps the household amount if the lot was
  replaced or remeasured. Live cross-device confirmation remains open.
- [iOS CloudMerge](../ios/SousChef/Cloud/CloudRecordMapping.swift)
  resolves simultaneous writes to each encoded recipe list in favor
  of the device making the write. [Android](../android/app/src/main/java/com/georgevina/souschef/RecipeConflict.kt)
  can combine independent edits to different lines. If they conflict,
  [Sync and Storage](../android/app/src/main/java/com/georgevina/souschef/SyncOverview.kt)
  offers either version of the affected lists or a separate recipe copy.
  The Pixel edited a pita recipe offline and received different
  instructions from a simulated household. Reopening preserved the
  decision. Cancel kept both versions available. Saving both preserved
  the original meal link and the household note, then a second sync
  found no pending changes. The [paired browser test](ANDROID_CLOUDKIT_PROBE.md#paired-pixel-and-browser-check)
  verified the merged steps and interrupted a four-minute step update
  after the simulated service saved it. After reopening, the Pixel
  compared that upload with five minutes locally and ten in the
  household. A further change to 15 minutes required another review.
  Only the chosen steps were sent under the latest tag. A separate
  Pixel UI check compared three times, kept both current recipes and
  retained the original meal link. A real concurrent iPhone edit and
  live Apple delivery remain unverified.
- The [Android CloudKit amount review](../android/app/src/main/java/com/georgevina/souschef/AmountConflict.kt)
  extends the iOS field merge when combining a quantity and a changed
  unit could invent a third measurement. During a
  [Pixel test](../android/app/src/androidTest/java/com/georgevina/souschef/HouseholdRefreshDeviceTest.kt)
  an offline swipe left 9 L of milk while the simulated owner changed
  10 L to 10,000 ml and added a note. The first sync paused with no
  upload. Cancel preserved both choices. Keeping 9 L and syncing sent
  one tagged update with both fields, retained the note and left the
  reopened kitchen with zero pending changes. Automated tests also cover
  accepting a newer household amount, stale decisions, blank shopping
  amounts, rejected writes and lost replies.
- A second Pixel check interrupted a 9 L upload, then reduced the phone’s
  stock to 8 L and the simulated household’s to 7 L. Cancel kept the
  review open. Choosing 7 L preserved the household note and required no
  further write. The [paired browser test](ANDROID_CLOUDKIT_PROBE.md#paired-pixel-and-browser-check)
  covered a change of account after a write and another household change
  after the first decision. The Pixel requested a second review and sent
  the chosen 250 g exactly once. Live Apple delivery and iOS handling of
  the reverse conflict still need verification.
- When a single iCloud upload loses confirmation for both an amount and
  a recipe list, [Android recovery](../android/app/src/main/java/com/georgevina/souschef/CloudSync.kt)
  now saves both reviews together. The Pixel kept the household’s 7 L of
  milk, reopened the pita recipe decision and saved both versions with the
  original meal link intact. The [paired browser check](ANDROID_CLOUDKIT_PROBE.md#paired-pixel-and-browser-check)
  simulated a change of Apple Account after the write. On reconnect,
  both device choices went in one guarded request. A second read sent no
  further edits. An unsupported change still holds the entire request.
- [Cooking after an interrupted upload](../android/app/src/main/java/com/georgevina/souschef/CloudSync.kt)
  uses the [iOS completion fields](../ios/SousChef/Cloud/CloudRecordMapping.swift).
  The Pixel kept a planned meal marked cooked while reviewing 9 L of milk
  submitted, 8 L on the phone and 7 L in the simulated household. Choosing
  7 L and syncing again sent no additional changes. [Storage tests](../android/app/src/test/java/com/georgevina/souschef/CloudSyncTest.kt)
  cover a depleted lot, an outcome, new offline groceries and recipes,
  a later refill and rollback on a changed meal, missing row or unrelated
  creation. The [paired browser check](ANDROID_CLOUDKIT_PROBE.md#paired-pixel-and-browser-check)
  preserved 130 g of rice after consecutive deductions and a lost reply.
  In a separate run the Mac used the iOS models to read the Pixel’s
  160 g balance, supply the second deduction and verify 130 g with the
  same cooking time. A [signed Mac adapter](ANDROID_CLOUDKIT_PROBE.md#live-development-check-for-an-interrupted-cook)
  also verified this sequence in the private development zone, including
  a JPEG byte comparison and removal of both temporary records. Hosted
  Android sign-in and live guest delivery of this sequence remain unverified.
- [Cooking progress](../android/app/src/main/java/com/georgevina/souschef/CookSession.kt)
  follows the page, checkmarks, timer and resume rules in the
  [iOS session](../ios/SousChef/Features/Cook/CookSession.swift).
  Android also reconciles the saved page, timer step, gathered ingredients
  and planned portions after the whole household snapshot lands. CloudKit
  uses stable IDs. The companion server replaces edited ingredient and step
  rows, so Android also matches exact, unique values. Unmatched ingredients
  lose their checkmarks. If a step disappears, the saved page stays within
  the new steps. Timers for removed steps stay in the strip. New custom
  timers remember whether the app generated their label. A reorder keeps
  user-entered names and existing names from older versions. Finishing a
  removed or already cooked meal skips stock changes. Manual server sync is available for the same paused kitchen.
  Background sync and switching server kitchens still wait.
- The [Pixel companion test](../android/app/src/androidTest/java/com/georgevina/souschef/ServerCookDeviceTest.kt)
  used a disposable SQLite server. As in the [iOS companion refresh](../ios/SousChef/Server/CompanionServer.swift),
  an unchanged round trip kept ingredient and step IDs. The server then replaced recipe lines,
  moved the timed step from second to first and changed four portions to
  six. After reopening, the checked ingredient and timer followed the
  replacement rows. Syncing a removed meal prevented another deduction.
  A [separate Pixel test](../android/app/src/androidTest/java/com/georgevina/souschef/HouseholdTransferTest.kt)
  used simulated CloudKit responses. It moved a timed step, dropped a
  removed ingredient and changed the planned servings. Marking the meal
  cooked left 500 g in stock and queued no writes. A lost-reply test
  covered an offline note and a simultaneous household reorder.
- Compared the running, paused and resumed screens from the
  [iOS resume tests](../ios/SousChefUITests/ResumeCookingTests.swift)
  on an iPhone 17 Pro simulator in dark mode with
  [Android Cook](../android/app/src/main/java/com/georgevina/souschef/CookMode.kt).
  All four iOS tests passed with in-memory sample recipes. Android uses
  a centered title, a small step heading and a fixed counter between
  two directional buttons. At larger text sizes the forward control reads
  **Next**. Android keeps its cooking options menu and a labeled final
  action for the pantry review.
- In [iOS Cook](../ios/SousChef/Features/Cook/CookModeView.swift) a suggested
  timer matches the step number and duration. [Android](../android/app/src/main/java/com/georgevina/souschef/TimerViews.kt)
  also shows the earlier countdown inline if the same step’s suggested
  time changes. Both the timer strip and notifications include the duration
  for repeated names. The [Pixel check](../android/app/src/androidTest/java/com/georgevina/souschef/CookDeviceTest.kt)
  started a planned meal in Cook, checked off rice and paused a five-minute
  simmer. **Sync with iCloud** received simulated changes to the step order,
  duration and serving count. Resume opened step two with the original
  deadline, the checkmark and six servings. Starting the new eight-minute
  timer and canceling the earlier one left only the new timer in the
  reopened database. No cooking progress was uploaded. Live Apple delivery
  remains unverified for this flow.
- [Household sync](ANDROID_CLOUDKIT_PROBE.md#checking-a-connected-kitchen)
  provides foreground refresh on Android. iOS can use the native CloudKit
  sync engine on activation. The Android Apple session stays in Chrome,
  so resuming the app and pulling down only expose local state until the
  user chooses **Sync with iCloud**. Background Apple delivery remains open.
  The [Pixel test](../android/app/src/androidTest/java/com/georgevina/souschef/HouseholdRefreshDeviceTest.kt)
  pulled down in Pantry, Recipes and Shopping with an isolated native
  kitchen and simulated CloudKit gateway. It paused and resumed without
  opening a connection, lost the reply for 500 g of rice, retried from
  the header and downloaded a second household item with one total upload.
  On the Pixel, **Review now** opened Sync and Storage from the header
  and from Household settings. **Later** kept the amount review available.
  The paired browser test distinguished purchase, amount and recipe
  reviews from failed transfers using simulated Apple responses.
  A [separate Chrome check](ANDROID_CLOUDKIT_PROBE.md#verification-boundaries)
  returned to the running app after cancellation on a local test page.
  The [membership checks](../android/app/src/androidTest/java/com/georgevina/souschef/MembershipDeviceTest.kt)
  used the same shortcut and a simulated Chrome channel. Unconfirmed
  membership kept the kitchen available. Switching accounts hid the
  kitchen and retained its edits. Confirmed removal cleared the shared
  cache. The shortcut disappeared on return to the local kitchen.
  The confirmation time survived reopening the database. A 320 dp
  Compose check verified access to the controls at double text size.
  The version 16 upgrade test retained an unconfirmed upload and recovered
  it without sending a second request.
- [Sync and Storage](../android/app/src/main/java/com/georgevina/souschef/SyncStorage.kt)
  follows the [iOS settings screen](../ios/SousChef/Features/Settings/SyncSettingsView.swift)
  with the current kitchen, server account, last download, automatic sync,
  manual sync, kitchen switching and disconnect. CloudKit uses an explicit
  Chrome connection on enabled builds. Household still handles invitations,
  leaving and owner removal. The [change summary](../android/app/src/main/java/com/georgevina/souschef/SyncOverview.kt)
  reads the upload diff and receipt state together. The read-only server
  kitchen list checks the account before and after the request.
- [Compose tests](../android/app/src/testDebug/java/com/georgevina/souschef/SyncStorageFlowTest.kt)
  exercised a 320 dp phone at double text size, offline list retry, sync
  confirmation cancellation and separation of iCloud and server controls.
  The Pixel checked two kitchens against a disposable SQLite server.
  Listing them left an offline item unsent. After a lost reply the Pixel
  reported an unconfirmed edit until recovery. Separate simulated CloudKit
  tests covered three pending additions and a lost receipt in both shared
  and personal kitchens. Physical screen interaction and hosted sign-in
  remain open.
- [Recipe backup](../android/README.md#recipe-backup) uses
  Android Files for import and export. Like the [iOS share sheet](../ios/SousChef/Features/Settings/SyncSettingsView.swift),
  the [Android share sheet](../android/app/src/main/java/com/georgevina/souschef/RecipeExport.kt)
  receives a snapshot prepared before choosing a destination. The native
  picker test changes a recipe note and adds another recipe during export
  in Robolectric. Neither change appears in the file. Android previews
  imported recipes and checks the destination again at
  confirmation. The offline copy and active iCloud kitchen have distinct
  review scopes even when they use the same database file.
- [Backup tests](../android/app/src/test/java/com/georgevina/souschef/RecipeBackupTest.kt)
  cover fresh identities, isolated databases, invalid documents, limits,
  reduced photos and rollback after an interrupted batch. Compose tests
  simulate picker results, cancellation and recreation during review.
  A fast return from Files exposed a stale busy flag after export
  preparation. The [timing test](../android/app/src/testDebug/java/com/georgevina/souschef/SyncStorageFlowTest.kt)
  reproduced it with a delayed screen update. The callback now checks
  the selected kitchen and live sync state. A second check starts sync
  just before the callback and verifies that no bytes are written.
  Settings and the backup confirmation were exercised at 390 dp and at
  320 dp with double text size. Android hides decorative navigation
  icons at larger font sizes to leave room for the labels.
  A separate fixture made two round trips from Android. One used the
  [Swift backup functions](../ios/SousChef/Domain/Kitchen.swift) and
  image encoder in an iOS simulator with in-memory fetch and save methods.
  The other used the [web importer and exporter](../src/server/kitchen/recipes.ts)
  with in-memory SQLite. Both preserved the photo, ingredient quantity,
  instructions, tags, servings, nutrition and notes.
- The [Pixel backup check](../android/app/src/androidTest/java/com/georgevina/souschef/RecipeBackupDeviceTest.kt)
  used a private file and a disposable development database. It covered
  canceling review, replacing the source file after review, a truncated
  document, photo decoding, reopening SQLite and counting pending offline
  changes. A separate [Android Files import test](../android/app/src/androidTest/java/com/georgevina/souschef/RecipePickerDeviceTest.kt)
  opened the system picker twice on the Pixel with a generated file in
  Downloads. Canceling the first review left no pending edits. After
  confirmation, reopening the isolated database showed a new recipe ID,
  the original notes, 1.25 cups of lentils, the instruction and one queued
  edit. The file and database were removed.
- The Pixel also saved a recipe through the system **Create document**
  picker in Downloads and reopened it through **Import recipes**. The
  restored copy had a new identity, a photo, notes, a step, protein and
  2.5 cups of peas. Only the original kept its favorite flag and pantry
  mapping. The Pixel opened and dismissed the Android share sheet without
  sending. A separate provider test verified the JSON filename, a single
  read grant, refusal of writes and rejection after simulated expiry.
  These checks used disposable kitchens. Third-party file providers and
  actual delivery to a recipient remain unverified.

- [Adaptive layout](../android/app/src/main/java/com/georgevina/souschef/AdaptiveLayout.kt)
  follows the iOS [trailing detail layout](../ios/SousChef/UI/AdaptiveLayout.swift).
  Android measures the amount or button first and moves it below the
  name when the remaining width is too narrow. Storage tiles show
  in-stock counts and stack at narrow widths. Android uses category
  icons for pantry rows without photos and omits those decorative icons
  at large text sizes. The rail and bottom bar switch to labeled
  accessibility nodes when the visible tab labels would be truncated.
  [Compose regression tests](../android/app/src/testDebug/java/com/georgevina/souschef/KitchenDisplayTest.kt)
  exercise all five tabs with fixture data on 360 and 390 dp phones at
  default size, 320 and 360 dp phones at double size and an 820 dp dark
  tablet at double size. They check placement, titles, selected location,
  stock adjustments, copying food and deleting a grocery through semantic
  actions. These tests use Robolectric. Physical TalkBack traversal,
  landscape with the keyboard open and secondary screens still need review.
- [iOS server addresses](../ios/SousChef/Server/ServerClient.swift)
  default to HTTP and allow public HTTP after confirmation. Android
  defaults to HTTPS, requires explicit review even for local HTTP and
  declines public HTTP. The [home server transport](../android/app/src/main/java/com/georgevina/souschef/HomeServer.kt)
  uses one reserved internal name, `companion.invalid`, in the app’s
  [network policy](../android/app/src/main/res/xml/kitchen_network.xml).
  Each client has a separate pool. Its resolver looks up the confirmed
  host, checks every answer and passes the same addresses to the socket.
  The actual server authority stays in the Host and Origin headers,
  cookie checks, encrypted session and per-kitchen database identity.
  Tests cover IPv4 and IPv6, ambiguous numeric inputs, a mixed DNS answer,
  approval for another port or path, legacy HTTPS session restoration,
  and changing ports after cancellation at double text size.
  The packaged debug and release XML both restrict cleartext to the
  internal transport name. Neither APK includes the test certificate.
  See Android’s [domain rules](https://developer.android.com/privacy-and-security/security-config)
  and [local network permissions](https://developer.android.com/privacy-and-security/local-network-permission).
  The current target SDK is 35. When targeting 37, revisit the required
  permission before making local connections.
- The [HTTPS device test](../android/README.md#disposable-https-test)
  ran on the Pixel against a disposable standalone server. A temporary
  package trusted one loopback certificate. The server recorded two secure
  cookies and a failed handshake at the second endpoint. The second
  endpoint received zero HTTP requests. Account creation, household
  switching, automatic and manual sync, photo upload and download,
  reopen, sign-out and another sign-in passed. The HTTP run also checked
  that cancellation queued no command before confirmation. Physical
  home networking, public CA verification and router behavior remain open.
- The [iOS server client](../ios/SousChef/Server/CompanionServer.swift)
  links the working kitchen to one server and pushes edits before pulling.
  Android uses a separate offline copy for each server, account and kitchen.
  Sync now confirms uploads. Refresh checks any interrupted request and
  downloads without sending new edits. The opt-in
  automatic switch is saved per kitchen in the encrypted session. The
  [foreground scheduler](../android/app/src/main/java/com/georgevina/souschef/ServerAutoSync.kt)
  follows iOS’s 1.5-second edit delay and active-app trigger. Pulling down in
  Pantry, Recipes or Shopping downloads changes and includes uploads only
  when automatic sync is enabled. Unlike the iOS default, automatic uploads
  start off so existing local edits are only shared with consent. SQLite schema 13
  adds the pending request and submitted snapshots to the existing per-field
  baselines. The [server](../src/server/kitchen/companion.ts) commits a
  receipt with the changes. A retry checks that receipt or closes the
  interrupted request before generating another change. Server unit changes
  reject relative pantry deductions. A separate lookup confirms absent
  records before removing clean offline copies. Automatic sync never uploads
  the local or iCloud kitchen. The account cookie has its own Android Keystore alias
  and no-backup file. Refresh checks membership before committing. A failed
  request or revoked membership leaves the last offline copy in place.
  After expiry, [reconnection](../android/app/src/main/java/com/georgevina/souschef/CompanionServer.kt)
  checks the original server, email and cached kitchen ID before sending
  credentials. It verifies membership before checking a pending write.
  In the [Pixel test](../android/app/src/androidTest/java/com/georgevina/souschef/ServerAutoSyncDeviceTest.kt),
  a disposable owner removed and restored a member after a lost upload reply.
  The paused cook survived. Reconnection confirmed one 500 g pantry item
  in the shared kitchen. Only manual sync sent the later change to 425 g
  and a new recipe. The member’s default kitchen stayed empty. This used
  a loopback test server and the real Android Keystore.
- The [iOS companion client](../ios/SousChef/Server/CompanionServer.swift)
  treats recipe ingredients and instructions as two whole fields.
  [Android](../android/app/src/main/java/com/georgevina/souschef/ServerSync.kt)
  sends `expectedRecipe` for just the changed lists when the
  [SQLite server](../src/server/kitchen/companion.ts) advertises
  `recipeReview`. It checks the ordered values before applying the
  batch. A changed list can pause uploads for review. This also protects
  a cook or stock adjustment in that batch. List IDs may change after
  an edit. Equal values preserve the phone’s row IDs. An older v1 server
  has a race between the list check and commit. Older clients can still
  send edits without this check. No schema migration is needed.
  In a [Pixel test](../android/app/src/androidTest/java/com/georgevina/souschef/ServerCheckoutDeviceTest.kt)
  with two accounts on a disposable server, the owner changed the
  recipe after a member prepared an upload. The member lost the
  rejection, reopened and recovered the owner’s flour amount and note.
  A second owner edit triggered another review. Saving both kept the
  member’s ten-minute rest on a copy, the twenty-minute rest on the
  original and the planned meal linked to it. The paused timer followed
  the baking step from second to third without restarting. A later edit
  cleared the original ingredients only. The copy kept its pantry match.
  [Double text size](../android/app/src/testDebug/java/com/georgevina/souschef/SyncStorageFlowTest.kt)
  coverage includes cancellation, offline review, disabled upload and
  continued access to refresh.
- The [iOS companion merge](../ios/SousChef/Server/SyncMerge.swift)
  sends a relative pantry adjustment when the unit stays the same.
  [Android](../android/app/src/main/java/com/georgevina/souschef/ServerSync.kt)
  also checks the previous unit for these adjustments. For absolute
  pantry and grocery edits it compares the entire previous measurement,
  including missing values. Servers advertising `amountReview` verify
  `expectedAmount` before applying any edit in that batch. A declined
  receipt survives a lost response. Older v1 servers can race between
  the separate list check and upload. Existing clients can omit the check.
  This uses the existing SQLite journal and receipts without a migration.
  In the [Pixel test](../android/app/src/androidTest/java/com/georgevina/souschef/ServerCheckoutDeviceTest.kt),
  a disposable owner changed 500 g of rice to 0.5 kg and two boxes of
  tea to 20 bags while a member uploaded edits. The phone lost the reply.
  After reopening the kitchen, the member kept the household rice amount
  and three boxes of tea from the phone. Both notes and the owner's
  checkmark synced. A second sync found no pending edits. Another
  Pixel run started with an unmeasured grocery, lost a rejection and
  expired the session. Reconnecting once restored both amounts for
  review and left the unsent note on the phone. A separate
  [Compose test](../android/app/src/testDebug/java/com/georgevina/souschef/SyncStorageFlowTest.kt)
  covers cancellation and confirmation offline at double text size.
- [iOS companion dates](../ios/SousChef/Server/ServerDTOs.swift) preserve
  the local calendar day. [CloudKit](../ios/SousChef/Cloud/CloudRecordMapping.swift)
  stores a pantry expiry as an instant. Android [records](../android/app/src/main/java/com/georgevina/souschef/CloudRecords.kt)
  compare the day across both paths. Saved SQLite baselines and pending
  writes include the day and, where available, the original Apple timestamp.
  Changing time zones cannot turn an unrelated edit into an expiry upload
  with these snapshots. Older snapshots only stored local midnight. Android
  recovers an unambiguous day when possible and otherwise retains the prior
  local interpretation. The original time zone cannot always be recovered.
- Pixel tests changed the time zone in the test process only. On a
  disposable companion server, an offline note survived a lost reply and
  an independent date change. The phone recovered the receipt in Los
  Angeles time, then cleared the date explicitly in Kathmandu time. The
  [simulated Apple test](ANDROID_CLOUDKIT_PROBE.md#native-debug-sync-over-usb)
  checked a daylight saving transition and an interrupted expiry change.
- [Batch planning](../android/app/src/main/java/com/georgevina/souschef/SyncBatches.kt)
  supports large offline queues in both household sync paths. SQLite
  schema 16 adds a list of related IDs for cooks, stock changes with
  outcomes, purchases and reviewed household copies. Older kitchens with
  pending stock changes lack these links, so Android conservatively groups
  potentially related older edits until confirmed. A recipe and its meals
  and groceries stay together when they fit. Larger plans send a new
  recipe before its dependents and remove affected meals before deleting
  their recipe. Android stops before any upload if an indivisible action
  exceeds the limit or the required order has a cycle. Each batch has its
  own receipt. Edits made during upload keep their own links. Later
  companion batches resolve recipe IDs from confirmed SQLite records.
  A server cook runs in the last batch.
- The [Pixel server test](../android/app/src/androidTest/java/com/georgevina/souschef/ServerCookDeviceTest.kt)
  used a disposable standalone instance. It saved 405 pantry items, one
  recipe, a planned meal and a grocery. The second 200-row commit lost
  its reply. Refresh confirmed the receipt without uploading new edits.
  The final nine operations included one later edit. A concurrent 50 g
  server deduction and a 25 g offline deduction left 425 g of the original
  500 g. All three linked rows kept their identities. Another sync sent
  no writes. A separate run lost the first reply for a recipe with 405
  planned meals. After an offline note edit and database reopen, all 405
  meals referenced the same recipe, the note survived and a repeat sync
  sent no writes. Deletion completed in batches of 200, 200 and 6 records.
  [CloudKit queue verification](ANDROID_CLOUDKIT_PROBE.md#native-debug-sync-over-usb)
  used simulated Apple responses.
- On a Pixel 9 Pro XL the opt-in instrumentation test used the real standalone
  web backend over a USB loopback connection with disposable data.
  Account creation, session recovery, a second sign-in, two-household
  switching, recipe links, meals, shopping, pantry, usage history, offline
  database reopen and session revocation on sign-out passed. A local note
  survived an independent server quantity edit. The Pixel sent a new
  recipe with a photo, mapped ingredient, planned meal, shopping row and
  pantry outcome. Concurrent deductions of 50 g each took 450 g to 350 g.
  After a committed 25 g deduction lost its reply, a second offline 25 g
  deduction followed by a reopen and retry left 300 g on both sides.
  Local and remote grocery deletions passed. Automated tests also cover
  corrupt photos, interrupted downloads, stale access, transaction rollback,
  migration, scoped widgets, and clearing the password on recreation.
  A separate [Pixel test](../android/app/src/androidTest/java/com/georgevina/souschef/ServerAutoSyncDeviceTest.kt)
  verified automatic writes, a later download on scheduler resume, and
  isolation of a second kitchen. The [Compose tests](../android/app/src/testDebug/java/com/georgevina/souschef/ServerSyncFlowTest.kt)
  exercised confirmation, pull gestures, lifecycle pause and resume, and
  a second edit during an in-flight upload. The extended [foreground Pixel
  test](../android/app/src/androidTest/java/com/georgevina/souschef/CompanionServerDeviceTest.kt)
  passed on an unlocked rerun against a disposable loopback server. Pulling
  to refresh downloaded 285 g. Pausing the activity and resuming after a
  server edit downloaded 275 g. The second kitchen kept automatic sync off.
  Returning to the first kitchen restored its setting and stock.
  Production TLS and owner or guest iCloud interoperability
  are separate checks.

- [Background companion sync](../android/app/src/main/java/com/georgevina/souschef/ServerSyncJob.kt)
  is an Android option for HTTPS kitchens. iOS checks the companion on
  activation and schedules edits after 1.5 seconds. Android cancels
  foreground starts on pause and requests a connected job on stop only
  with additional consent. A persisted 30-minute job can catch later
  updates. The system can defer both jobs. Neither job contains credentials,
  household identifiers or records. The stopped app reuses its active model.
  Without a model, the worker opens only the existing selected server
  database with encrypted consent and checks membership again. Opening
  the app cancels that worker and waits for its writer to finish before
  loading the kitchen. iCloud continues to use the foreground browser flow.
  The [Pixel HTTPS test](../android/app/src/androidTest/java/com/georgevina/souschef/ServerBackgroundDeviceTest.kt)
  ran in a separate installation against a temporary server. It checked
  foreground-only consent and a second private kitchen, uploaded rice and
  downloaded apples without an activity, then saved a note in MainActivity
  and stopped it before the foreground delay. The owner saw the note while
  the activity was stopped. Disabling background sync removed both jobs.
  After the owner removed the guest, beans stayed offline. This test
  covers Android job dispatch with an active network. It does not measure
  delivery after process death, a reboot or an overnight idle period.

- The [local import](../android/README.md#import-a-local-kitchen) uses
  iOS’s one-to-one matching rules for stock, recipes, shopping and meals.
  Android keeps the original kitchen and asks before copying to a server.
  Schema 15 stores each destination’s import links in the same transaction
  as its receipt. [Import tests](../android/app/src/test/java/com/georgevina/souschef/ServerImportTest.kt)
  cover interrupted receipts, deletion, stale reviews and links across
  batches. The [Pixel import test](../android/app/src/androidTest/java/com/georgevina/souschef/ServerImportDeviceTest.kt)
  recovered a lost reply against disposable SQLite data. The original stock
  count and notes stayed local. The matched server recipe kept its notes
  and gained a photo, a linked grocery and a planned meal. A repeat review
  found no duplicates. The dialog was tested in Compose under Robolectric.
- [Server cooking](../android/README.md#cooking-in-a-server-kitchen) follows
  the iOS recipe and planned meal paths. Android asks whether to send pending
  edits or use the offline preview. An uncertain result requires a receipt
  check before another deduction. SQLite schema 14 links the cook session to
  the outstanding request. A saved result can wait for a successful download.
  The [Pixel cooking test](../android/app/src/androidTest/java/com/georgevina/souschef/ServerCookDeviceTest.kt)
  created an offline recipe and planned meal, changed stock after the preview,
  lost the committed reply, reopened the database and verified the scaled
  deduction and grocery amount. It also finished a dated lot and preserved
  a subsequent 250 g refill with its new expiry after offline cooking.
  The [Compose tests](../android/app/src/testDebug/java/com/georgevina/souschef/ServerCookFlowTest.kt)
  covered cancellation, checking a lost reply and the offline choice.
  Separate offline cooks can still log the same planned meal independently.
  Shared server cooking rejects attempts to cook an already cooked meal.

- [Recipe ideas](../android/README.md#recipe-ideas) use the
  [iOS companion engine](../ios/SousChef/Server/CompanionServer.swift)
  workflow. Android previews the selected kitchen and provider before a
  request. The [server](../src/server/kitchen/recipeIdeas.ts) rechecks
  membership, model and pantry contents before calling the provider.
  [Compose tests](../android/app/src/testDebug/java/com/georgevina/souschef/RecipeIdeaFlowTest.kt)
  cover offline handling, delayed replies, prompt retention and editing.
  The [Pixel test](../android/app/src/androidTest/java/com/georgevina/souschef/RecipeIdeaDeviceTest.kt)
  used a real standalone server with a local provider fixture. The selected
  kitchen differed from the web account default. A stale request stopped
  before the provider call. The reviewed recipe synced to the selected
  kitchen and reopened offline. Live server provider output and physical speech input
  remain unverified.
- [Ask Sous Chef](../android/README.md#ask-sous-chef) mirrors the
  [iOS recipe chat](../ios/SousChef/Features/Recipes/RecipeImportView.swift)
  in recipe details and cooking mode. Android sends a bounded recipe
  and up to four recent exchanges to Gemini Nano for each question.
  [Prompt tests](../android/app/src/test/java/com/georgevina/souschef/RecipeQuestionTest.kt)
  check field selection, size limits and cancellation. A
  [360 dp layout test](../android/app/src/testDebug/java/com/georgevina/souschef/CookLayoutTest.kt)
  opened chat from both screens and verified the cooking session survived.
  The [device scenario](../android/app/src/androidTest/java/com/georgevina/souschef/RecipeChatDeviceTest.kt)
  reproduced a race on the Pixel that replaced a completed reply with
  an ellipsis. Partial and completed replies now use the same row. Ten
  consecutive runs with controlled replies passed, including retry,
  follow-up and cancellation on a kitchen switch. A further run checked
  that the final answer replaced a distinct last chunk. The live Pixel
  test used six slices of bread for two people. Gemini Nano returned 12
  for four, then 18 for six with the first exchange in context.
- [On-device drafts](../android/app/src/main/java/com/georgevina/souschef/DeviceIdeas.kt)
  follow the [iOS form](../ios/SousChef/Features/Recipes/RecipeImportView.swift)
  and [generation limits](../ios/SousChef/AI/KitchenAI.swift). Gemini Nano
  uses up to 60 positive pantry rows or an unrestricted request. The last
  eight titles are kept separately by mode and reset for another kitchen.
  The editor receives only a complete validated response. Provider switches
  keep separate prompts and generation failures never initiate a server
  request. [Compose tests](../android/app/src/testDebug/java/com/georgevina/souschef/RecipeIdeaFlowTest.kt)
  check switching and late replies. The [Pixel test](../android/app/src/androidTest/java/com/georgevina/souschef/DeviceIdeaUiTest.kt)
  used controlled output to verify preview, cancelling a draft, omitting
  the pantry, editing the title, saving, pending sync and offline reopen.
  A [live Pixel test](../android/app/src/androidTest/java/com/georgevina/souschef/LiveIdeaDeviceTest.kt)
  generated a recipe with Gemini Nano from rice and carrots. The kitchen
  stayed unchanged until Save. The test edited the title, saved the recipe
  and reopened SQLite with both pantry rows intact and three pending records.
  A separate streaming test checked the preview and recipe codec. Malformed
  output in earlier runs led to a structured prompt and a
  single retry after discarding an invalid draft. Neither API failure nor
  cancellation triggers another request. Model output can still vary.
  Private Cloud Compute is Apple-specific.
- [On-device grocery suggestions](../android/README.md#on-device-grocery-suggestions)
  use ML Kit’s prompt API. Like [iOS](../ios/SousChef/AI/KitchenAI.swift),
  Android uses 14 aisles and the first 80 open items. It shows a review
  with individual exclusions before applying changes in one transaction.
  Storage follows the iOS three-character minimum and 700 ms delay for
  unknown names. [Compose tests](../android/app/src/testDebug/java/com/georgevina/souschef/SmartAislesFlowTest.kt)
  with controlled responses cover delayed suggestions, manual overrides,
  cancellation, model preparation and selective updates.
  [Store tests](../android/app/src/test/java/com/georgevina/souschef/SmartAislesTest.kt)
  check stale edits, household isolation, large CloudKit queues and malformed
  answers. On the Pixel 9 Pro XL, the
  [isolated device test](../android/app/src/androidTest/java/com/georgevina/souschef/DeviceModelTest.kt)
  verified offline sorting, rollback after another edit, checked items,
  pending sync and database reopen. The [Pixel review dialog test](../android/app/src/androidTest/java/com/georgevina/souschef/AisleReviewDeviceTest.kt)
  used the offline rules, cancelled once, excluded rice and saved only
  the milk aisle. Reopening the database confirmed the selection and
  preserved the note and checked bread. After a headless preparation
  request timed out, the [foreground device check](../android/README.md#on-device-model-checks)
  on unmetered Wi-Fi reached Available. The live model categorized carrots,
  cheddar, ice cream and spaghetti as Produce, Dairy, Frozen and Pasta &
  Noodles. It suggested Fridge for milk. This evidence covers one Pixel
  model and one AICore version. The [ML Kit guidance](https://developers.google.com/ml-kit/genai#background_usage)
  calls for foreground use with interactive requests.
  The [widget host test](../android/app/src/androidTest/java/com/georgevina/souschef/WidgetHostTest.kt)
  verified the framework icon tints with the new dependencies installed.
- The iOS [assistant](../ios/SousChef/Domain/KitchenAssistant.swift) and
  [intents](../ios/SousChef/Intents/KitchenIntents.swift) split a spoken
  shopping list. A pantry label scan describes one product, even when it
  uses several photos. Android keeps the single-item shopping editor and
  adds a separate review for lists. A user confirms every write in the app.
  The assistant checks the kitchen, day and food snapshot again inside the
  SQLite transaction. A failed write rolls back stock, outcomes and shopping
  changes together.
- Android tests cover the iOS food examples, duplicate and ambiguous names,
  date boundaries, recipe ranking, stale edits, kitchen switches, injected
  write failures and reviewed additions across a household batch boundary. A simulated speech result
  remained a draft after activity recreation. The Pixel test used a random
  development database, saved offline, reopened it and sent five changes to
  an in-memory CloudKit fixture. A second Pixel test opened both a matching
  tagged recipe and a suggestion. In the installed debug app, the assistant
  link opened in dark mode. A list with milk twice showed three additions
  and one skipped duplicate. Exiting the review left Shopping empty.
  These checks exercised no live account, microphone or speech playback.

- [What’s new](../ios/SousChef/Features/Onboarding/WhatsNew.swift)
  follows the iOS major/minor update rule on Android’s own version track.
  New installs see the welcome tour instead. The release marker stays
  in app preferences, separate from every kitchen. Connecting a household
  from this screen requires a production build with the connection enabled
  and no active household. The current builds omit that shortcut.
- Tests cover fresh setup, older kitchens, patches, unknown versions,
  timer and recipe intent priority, activity recreation on a narrow screen
  and the Settings replay. On the Pixel an Add groceries link opened
  the editor first. A normal cold launch showed the highlights once.
  Another cold launch opened Pantry directly. Settings replay and Back
  worked without creating a grocery.
- SQLite schema 2 adds recipes, recipe references on groceries, unspecified
  shopping amounts and one local cook session. The version 1 upgrade test
  opens a populated database and checks IDs, quantities, dates, locations
  and checked state across reopen. Uninstalling the app removes the kitchen.
- SQLite schema 3 adds meals, a nullable cook-session link, food notes and
  creation times. Planned days use local ISO calendar dates. Weekly allocation
  draws from the same stock across meals and skips cooked entries. Checked
  purchases count toward shortages. Only open rows are updated.
- The Android matcher reads the same ingredient vocabulary as iOS and web.
  Its test reads all 263 cases from the shared fixture. Separate allocation
  tests cover conversion tolerances, exact links, incompatible units, expiry
  ordering, partial quantities and egg parts across meal boundaries.
- Transaction tests cover repeat shopping additions, rejected stale previews,
  a failed shopping write after a deduction, and removing a completed session.
  Compose tests exercise groceries and recipe edits across activity recreation.
- On a Pixel 9 Pro XL running Android 16, an in-place debug update opened the
  existing local database. A disposable two-pear recipe found one pear in
  stock, added the shortage twice, resumed at the same step after relaunch,
  and finished with zero pears in stock and exactly one on the list.
  The test recipe and shopping entry were removed. This test used no
  production household data.
- After updating the same Pixel from schema 2 to 3, a two-serving test soup
  was planned for four. The week requested two cups of stock. Checking off
  the purchase, putting it away and cooking the meal used both cups. The
  planner showed dinner cooked. The temporary meal and recipe were removed.
- SQLite schema 4 adds household baselines and in-flight writes, food
  metadata and dated pantry outcomes. An Android test database is specific
  to the environment, Apple Account, owner and zone. On the Pixel, simulated
  Apple responses exercised the Chrome handoff, offline edit, relaunch,
  check-off upload and revocation with a pending change.
- A separate [signed Mac owner test](ANDROID_CLOUDKIT_PROBE.md#native-pixel-and-signed-mac-owner-test)
  transferred real development CloudKit records and a recipe photo into
  native Android. A disconnected shopping addition survived relaunch and
  arrived once. A Mac check-off, note and subsequent deletion appeared on
  the Pixel after manual sync. The Mac supplied the Apple session through
  a temporary test adapter. The live guest test was browser-only.
- [First sync on iOS](../ios/SousChef/Cloud/CloudSync.swift) creates
  the private zone and queues local items. Android separates
  [owner setup](ANDROID_CLOUDKIT_PROBE.md#creating-a-personal-kitchen)
  from copying local data. Owners review copies before a manual sync,
  including when opening a kitchen that is already shared. Compose tests
  cover cancel, retry, decline, reopening the review and blocking creation
  over unsent edits. Chromium and Pixel fixtures used simulated service
  responses. The verified site and live owner setup are still pending.
- [Sync and Storage on iOS](../ios/SousChef/Features/Settings/SyncSettingsView.swift)
  lets an owner remove a kitchen from iCloud. Android now offers
  [owner removal](ANDROID_CLOUDKIT_PROBE.md#removing-a-personal-kitchen)
  with a second confirmation in Chrome. Verified removal elsewhere during
  owner sync also turns off sync and keeps local edits. A Pixel fixture
  checked a lost reply, a new database for a recreated kitchen and an
  editable offline copy with its recipe photo and meal link intact.
  Android leaves the older Apple mirroring zone alone. Live removal
  remains unverified.
- [Re-enabling iCloud on iOS](../ios/SousChef/Domain/Kitchen.swift) starts
  the sync engine. Its [missing-record check](../ios/SousChef/Cloud/CloudSync.swift)
  compares record IDs. On Android the owner can [restore a saved kitchen](ANDROID_CLOUDKIT_PROBE.md#restoring-a-saved-kitchen)
  after reviewing the missing rows. Existing IDs keep the destination
  values. The editable source stays separate. Automated tests cover a
  190-record restore, duplicate imports, changed records and a lost
  receipt. Live cross-device restoration is still unverified.
- [Household details on iOS](../ios/SousChef/Features/Settings/HouseholdView.swift)
  show the owner, accepted members and outstanding invitations. Android
  displays the [people returned during sync](ANDROID_CLOUDKIT_PROBE.md#people-in-a-household)
  with Owner, You and Invited badges. It uses role labels when names are
  absent. The owner can see pending addresses if supplied. Only the current
  session retains this list. Compose tests cover rotation, failed refresh,
  switching kitchens and offline edits. A Pixel test opened a six-person
  list with a pending invitation. Live participant visibility remains open.
- [Owner management](ANDROID_CLOUDKIT_PROBE.md#managing-a-household)
  uses a dedicated Chrome session for one change. Android shows the owner
  action and the result. Chrome handles selecting an email or phone number,
  reviewing changes, inviting, resending, cancelling, removing and stopping
  sharing. A contact picker and the system share sheet are optional.
  Remembering contact names and preselecting a recipient in Messages
  remain iOS features. The first invitation and subsequent zone-wide share changes
  need live CloudKit verification.
- [iOS invitation links](../ios/SousChef/Cloud/HouseholdInvites.swift)
  use a fragment on the branded site. Android [routes incoming invitations](../android/app/src/main/java/com/georgevina/souschef/KitchenInvitation.kt)
  separately from recipes. Compose tested editor deferral, rotation, duplicate
  delivery, cancellation and switching back to local storage with unsent edits.
  The Pixel verified the installed link filters and a simulated Chrome handoff.
  [Direct taps and hosted sign-in](ANDROID_CLOUDKIT_PROBE.md#opening-an-invitation)
  still require live domain verification. Switching to the local kitchen
  preserves the existing membership and offline edits.
- [Join choices on iOS](../ios/SousChef/Features/Settings/JoinHouseholdSheet.swift)
  appear before accepting. Android presents them in Chrome after checking
  the invitation. The member can start fresh or request a
  [review of local items](ANDROID_CLOUDKIT_PROBE.md#bringing-a-local-kitchen-along).
  Android opens the shared cache before asking for confirmation to copy
  those items. From Household, a member can also
  [preview a personal iCloud kitchen](ANDROID_CLOUDKIT_PROBE.md#previewing-a-personal-icloud-kitchen).
  A separate read-only Chrome session uses the member’s Apple Account.
  The preview includes only data already in iCloud. Android keeps
  on-device edits separate and asks for confirmation per batch.
- Compose tests cover a cancelled download, rotation, declining the
  personal preview, confirming and blocking another copy until sync.
  Transfer tests cover account and zone mismatches, independent source
  IDs, stale reviews, changed page order, linked meals and lost receipts.
  Chromium exercised the two site configurations with intercepted
  responses. A Pixel test verified a two-page private snapshot, rejecting
  a corrupt photo, confirming three linked entries offline, reopening,
  uploading their one shared image and skipping a repeat copy. Live
  CloudKit verification and an unlocked Pixel walkthrough remain open.
- SQLite schema 11 adds per-cache copy receipts. Tests cover upgrading
  a populated version 10 during a lost upload reply, stale reviews,
  household isolation, rollback, grocery matches, cross-batch links and
  a 223-entry kitchen. Compose checks declining, rotation, confirming
  offline from Settings and reopening the original. An isolated Pixel
  test copied a recipe, pantry lot and linked meal, reused one photo,
  reopened SQLite and recovered a lost acknowledgment with one simulated
  upload. Live guest copying to CloudKit remains unverified.
- Android distinguishes switching to a separate local kitchen from leaving
  a shared one. The [iOS member flow](../ios/SousChef/Cloud/HouseholdSharing.swift)
  uses the shared database. Android requires a verified Chrome session and
  explicit confirmation. Sync outstanding changes before leaving.
  After a matching receipt or verified removal, the app clears the shared
  copy and selects local storage first. Chrome offers to reopen personal
  iCloud by default through a second read-only session. Compose tests cover
  both exits, retaining private offline edits, changing accounts and a
  missing private zone. Sync tests cover a lost upload receipt, duplicate
  groceries and failed photo validation.
- Like [the iOS membership check](../ios/SousChef/Cloud/CloudSync.swift),
  Android checks the exact shared zone before clearing a removed member’s
  cache. Chrome verifies a separate zone lookup and Android validates the
  account and zone again before acting. Two [Pixel tests](../android/app/src/androidTest/java/com/georgevina/souschef/MembershipDeviceTest.kt)
  used simulated browser messages and three disposable kitchens. Unsent
  stock survived a bare zone error, wrong owner and reopening. An account
  change hid the cache with the edit intact. Confirmed access loss deleted
  only the affected shared database. Local and personal rows survived
  both cases. Live guest removal remains unverified.
- A Pixel test with a random household and simulated responses blocked a
  departure with unsent groceries. After a single upload the phone kept its
  cache through a lost response and reopen, then verified a successful
  retry and subsequent loss of access. Compose tests cover cancellation,
  activity recreation, removing only the matching guest database and
  reopening the original local pantry. Browser tests exercise the Apple
  SDK request shape. A second Pixel test with a simulated tab verified
  the new private handshake, scoped zone read, separate databases and
  persistence of a personal grocery after reopening SQLite. Live guest
  removal through the app remains unverified.
- The browser fixtures exercise both site configurations with Apple's SDK
  and intercepted responses. The Pixel rejected a site without a verified
  association. A separate device test connected the native exchange to a
  simulated tab and verified a generated recipe photo, offline shopping
  addition, database reopen and lost receipt recovery. The initial download
  preserves existing duplicate groceries without writing to the household.
- [iOS photo mapping](../ios/SousChef/Cloud/CloudRecordMapping.swift)
  reads pantry and recipe assets and omits unchanged images from updates.
  Android still checks the full zone at each manual sync. Its
  [offline photo check](ANDROID_CLOUDKIT_PROBE.md#offline-household-photos)
  avoids downloading unchanged record versions again.
  [Android tests](../android/app/src/test/java/com/georgevina/souschef/PhotosTest.kt)
  cover older caches, missing bytes, another household, deleted records
  and a lost write followed by a photo replacement during checkout review.
- [iOS](../ios/SousChef/Cloud/CloudSync+Engine.swift) merges a changed
  server record and requeues the save. [Android](../android/app/src/main/java/com/georgevina/souschef/CloudSync.kt)
  refreshes the household and retries once per foreground exchange after
  a confirmed rejection. A second conflict leaves the changes queued.
  The [browser test](../scripts/cloudkit-probe/native.browser.test.mjs)
  used Apple’s SDK and simulated responses. The [Pixel test](../android/app/src/androidTest/java/com/georgevina/souschef/HouseholdTransferTest.kt)
  verified simultaneous stock deductions, a lost retry receipt and an
  offline reopen with a simulated owner. Live conflict handling and
  background delivery remain unverified.
- [Shopping merges](../android/app/src/main/java/com/georgevina/souschef/CloudSync.kt)
  follow [ShoppingDuplicates](../ios/SousChef/Cloud/CloudRecordMapping.swift).
  Android defers cleanup that requires an upload until CloudKit confirms
  the page. [Tests](../android/app/src/test/java/com/georgevina/souschef/CloudSyncTest.kt)
  cover check-offs in either creation order, a renamed keeper, a denied
  write, later edits after a lost receipt and local cleanup without an upload.
  The [Pixel](../android/app/src/androidTest/java/com/georgevina/souschef/HouseholdTransferTest.kt)
  received a simulated owner check-off during a tagged delete. After a
  conflict, a lost retry receipt and a database reopen, Android kept the
  owner’s checked four litres and note alongside an open one-litre request.
  The following sync sent no repeat write. A second Pixel check combined
  101 pairs across two atomic uploads. After a lost reply on the last pair,
  reopening SQLite and syncing kept the 101 older IDs with the larger
  amounts and the other shopper’s notes without another upload. A [mobile Chromium test](../scripts/cloudkit-probe/native.browser.test.mjs)
  verified that Apple’s SDK sent the delete and the unchanged keeper’s
  tagged timestamp update together and surfaced the simulated conflict.
  Live iOS races remain unverified.
  Other tests cover failed photo staging before submission and recovery
  after an atomic deletion.
- SQLite schema 5 stores recipe and pantry images by digest within the
  selected kitchen. Android downsamples new images to 1,600 pixels, applies
  orientation and writes JPEG without original metadata. A staged draft
  expires after 24 hours on the next kitchen load. The Pixel displayed both
  test photos after an in-place update and retained the original image after
  discarding a removal. No personal camera or library content was used.
- On the Pixel, entering a singular name matched the plural out-of-stock
  entry. Adding three in the fridge and using one left two. After running
  out, the checked purchase survived an app update. Reviewing it as four
  in the freezer refilled a single pantry entry. The test item was removed.
  Tests cover ambiguous and incompatible refills, failed outcome writes,
  review cancellation, activity recreation and stale checked sets.
- The [iOS pantry editor](../ios/SousChef/Features/Pantry/PantryItemEditor.swift)
  offers up to four matching names after two characters, remembers refill
  decisions by batch and steps the amount by one. Android offers the same
  controls with wrapping suggestion chips and accessible quantity buttons.
  [LocationChoice](../ios/SousChef/Domain/LocationChoice.swift) sets the
  order for manual picks, filters, labels, previous stock, product storage,
  refills, local rules and device suggestions. Android explains the source
  and flags when topping up an existing batch keeps it in a different place.
  Compose tests check the controls at 320 dp with double text size, refill
  choices across recreation and storage overrides.
- The [Android Pantry](../android/app/src/main/java/com/georgevina/souschef/PantryList.kt)
  follows the [iOS list](../ios/SousChef/Features/Pantry/PantryView.swift)
  with an expiry-ordered preview above the storage sections. Separate
  swipe and menu state in each row refers to the same versioned lot.
  Android also keeps a **Use soon** filter on phones for reminder links
  and counts in-stock items on the location tiles as in the iOS glance
  strip. On the Pixel a single swipe
  changed 500 ml of milk to 450 ml in both views. The
  [device test](../android/app/src/androidTest/java/com/georgevina/souschef/PantryDeviceTest.kt)
  checked the reminder destination, narrowed a brand search for `cote`
  to the fridge, found Café with `cafe` and reopened the database to
  verify the other five items were unchanged.
- The [Android swipe controls](../android/app/src/main/java/com/georgevina/souschef/PantrySwipe.kt)
  expose the iOS **Use**, **Add**, **To list** and **Delete** choices
  on a partial swipe. Full swipes keep the one-step shortcuts, including
  a refill on an empty row. Only one set of actions opens at a time.
  The shopping shortcut runs the name through quick entry as in
  [iOS](../ios/SousChef/Domain/Kitchen.swift). Android keeps a separate
  **Copy to shopping list** command for the amount and notes. Both
  commands check the kitchen and stored item again before writing.
  Compose tests cover a household edit while actions are open, reversed
  swipes and double text. On the Pixel, a canceled drag left expired
  rice intact. Adding and using 50 g returned it to 200 g. **To list**
  added one grocery without a quantity or the pantry note. After
  **Delete** and **Thrown away**, the same lot stayed Out. Refilling it
  and reopening SQLite showed 50 g and the separate grocery.
- The [iOS Pantry strip](../ios/SousChef/Features/Pantry/PantryGlanceStrip.swift)
  and [Android strip](../android/app/src/main/java/com/georgevina/souschef/PantryGlance.kt)
  summarize the entire pantry even while the list is filtered. **Show all**
  keeps the search term. **See all** opens the full dashboard. The
  [Android panel](../android/app/src/main/java/com/georgevina/souschef/PantryInsights.kt)
  follows the [iOS panel](../ios/SousChef/Features/Pantry/PantryInsightsPane.swift)
  for location counts, freshness among dated stock, the first five expiry
  rows, grouped categories and monthly outcomes. Android also offers
  **Use soon** in the panel and on phones. Items sharing an expiry date
  use natural name ordering in the list, panel, widget and reminder.
- In the [isolated Pixel test](../android/README.md#isolated-pantry-check),
  nine lots were in stock, seven had dates and six were due within three
  days, including an overdue lot. Changing the window to one day showed
  four lots and changed freshness from 14% to 43%. Two used items and one
  discarded item gave 67% used. Editing the note on Milk batch 2 left
  Milk batch 10, all other items, the recipe and all outcomes unchanged
  after reopening SQLite. The test used in-app width and text scaling.
  [Compose tests](../android/app/src/testDebug/java/com/georgevina/souschef/KitchenDisplayTest.kt)
  also cover undated stock, a 320 dp screen with double text, search while
  filtering and preserving the expiry row’s position after canceling an edit.
- Android adapts the iOS unfolded Pantry to continuous portrait windows
  from 600 to under 700 dp. It needs room for two 250 dp cells scaled
  with text and keeps a single column at large text sizes. Paired cells
  use independent menus, long press and accessibility actions. Swipes
  are disabled so a gesture across a pair cannot delete a neighbor.
  At 669 dp Compose tests cover expiry and storage pairs, odd counts,
  a single adjustment through the menu and the large-text fallback.
  The Pixel test changes density only within the test app, checks the
  menu after a swipe and returns to single rows. This exercises list
  resizing. Physical hinge and posture transitions remain unverified.
- [Android row actions](../android/app/src/main/java/com/georgevina/souschef/SwipeActions.kt)
  follow [Shopping](../ios/SousChef/Features/Shopping/ShoppingView.swift),
  [Cook](../ios/SousChef/Features/Cook/CookView.swift) and
  [planned meals](../ios/SousChef/Features/Plan/PlannedMealRow.swift)
  on iOS. A partial swipe exposes a button. A full swipe from a closed
  row performs its first action. Android Back, scrolling and list changes
  close the buttons. Compose checks cover a changed amount while Delete
  is visible, right-to-left gestures, double text and dragging recipes
  into the wide planner.
- In a disposable kitchen on the Pixel, a canceled drag and Back left
  seven groceries intact. Tapping **Delete** removed only the lemons.
  Undo restored their quantity, aisle and order. A full swipe during
  selection left the grocery unselected. In the
  [agenda test](../android/app/src/androidTest/java/com/georgevina/souschef/WeekPlannerDeviceTest.kt)
  the revealed **Cook** action kept the lunch slot, four servings and
  note visible. Removing the meal and undoing restored the same entry.
  Marking it cooked disabled the cooking gesture. These tests used
  local data. A shared checkout with a live iOS device remains open.
- Compared [Shopping on iOS](../ios/SousChef/Features/Shopping/ShoppingView.swift)
  in an iPhone 17 Pro simulator with [Android Shopping](../android/app/src/main/java/com/georgevina/souschef/ShoppingViews.kt)
  on a Pixel 9 Pro XL. All seven sample groceries fit at standard text
  size in dark mode. Android uses grouped aisle rows, round checkboxes,
  a quick entry field, a cart action and a menu action. It also keeps
  a trip count and a shortcut above the list while there are purchases.
  Android formats fractions and counts in the list and shared text
  without changing stored quantities or units.
- [Shopping insights on iOS](../ios/SousChef/Features/Shopping/ShoppingInsightsPane.swift)
  and [Android](../android/app/src/main/java/com/georgevina/souschef/ShoppingInsights.kt)
  show trip progress, filter open groceries by aisle and clear the filter
  when two panes collapse to one. Both count uncooked meals and calculate
  shortages from available recipes. Android flags missing recipes and
  lets shoppers review units before relying on the weekly totals.
  The recipe projection includes checked purchases and shows up to four
  titles. Android marks recipes that still need a quantity check.
- [Compose tests](../android/app/src/testDebug/java/com/georgevina/souschef/WeekPlannerLayoutTest.kt)
  cover missing recipes, incompatible units and a 320 dp layout at double
  text size. The [offline Pixel check](../android/app/src/androidTest/java/com/georgevina/souschef/ShoppingTripDeviceTest.kt)
  kept checked milk visible under the Produce filter. Adding the week’s
  groceries raised flour from 150 g to 250 g, kept its note, added two
  eggs and raised the projected recipe count from one to two. Reopening
  SQLite verified the edits. The Pixel test measured stacked totals at
  double text size and simulated 820 dp width inside the app. Physical
  folding, spoken TalkBack feedback and live shared edits remain unverified.
- The [Pixel shopping trip](../android/app/src/androidTest/java/com/georgevina/souschef/ShoppingTripDeviceTest.kt)
  used a disposable offline kitchen. An eighth grocery invalidated the
  open **Clear list** prompt. A changed note and quantity invalidated
  **Clear checked** even though its count stayed at one. At double
  text size the updated quantity appeared below the note. Putting away
  that purchase moved four lemons with the new note. SQLite still held
  all seven unchecked groceries, the original pantry stock and pending
  edits. The additional writes were simulated locally. Compose tests
  cover selected items, rotation, unrelated edits and disabling aisle
  filters during selection on a tablet.
- The [Android item editor](../android/app/src/main/java/com/georgevina/souschef/ReviewedFoodEditor.kt)
  follows the [iOS grocery editor](../ios/SousChef/Features/Shopping/ShoppingView.swift)
  and [deleted item guard](../ios/SousChef/UI/DeletedElsewhereGuard.swift).
  Android also offers storage and date before checkout. The
  [SQLite write](../android/app/src/main/java/com/georgevina/souschef/FoodEdit.kt)
  compares the original, draft and latest item. Quantity and unit stay
  together. Checkmarks, recipe links and other hidden fields come from the
  latest row. Both conflict choices require the reviewed version.
  Removed items have a close action.
  The comparison and choices scroll together. A 320 dp activity test
  reaches both conflicts and all three choices at double text size.
- On the Pixel, the [editor test](../android/app/src/androidTest/java/com/georgevina/souschef/GroceryEditDeviceTest.kt)
  kept a concurrent checkmark and quantity, exercised both note choices,
  then put away five boxes of mint tea. Reopening found one fridge batch
  with the chosen note. The test measured the review title at normal and
  double text size and selected the household version at double size.
  A second SQLite connection simulated incoming data.
  This covers changes already on the phone. Live edits from an iOS
  household and changes still in transit require separate sync testing.
- [Pantry editor review](../android/app/src/main/java/com/georgevina/souschef/ReviewedFoodEditor.kt)
  also compares the original, draft and current values. Independent edits
  to amount, location, expiry, brand, category and notes merge. A change
  between in stock and out groups the draft amount, unit and date so a
  waste decision cannot apply to another expiry. Household changes to
  identity, name, stock status, barcode, package facts, shared nutrition
  or photo require an explicit reload. Quick adjustments and refills
  targeting another row still require the original version.
- The [Pixel test](../android/app/src/androidTest/java/com/georgevina/souschef/PantryDeviceTest.kt)
  refilled a single batch, merged an independent note with a new quantity,
  unit and location, then received a second quantity change during review.
  Android rejected the stale choice and saved the new household amount
  alongside the draft brand. The SQLite sync engine sent only quantity,
  notes and brand in three tagged writes. Reopening and syncing produced no
  further writes. The standard test simulates the household. A separate
  [live development check](ANDROID_CLOUDKIT_PROBE.md#live-development-check-for-concurrent-pantry-edits)
  used the Mac owner and iOS data model to apply and verify the edits
  through Apple. Android guest sign-in and live iPhone edits remain open.
- [Purchase review](../android/app/src/main/java/com/georgevina/souschef/PurchaseReview.kt)
  follows [StockPurchasesView](../ios/SousChef/Features/Shopping/ShoppingView.swift).
  Android uses labeled amount and unit fields, storage chips and the system
  calendar. Pantry and Shopping share the five
  [expiry shortcuts](../ios/SousChef/UI/ExpiryField.swift) and the unit menu.
  A draft records the kitchen and original row in a digest. SQLite rechecks
  these inside the transaction. Changed rows require review and unchanged
  rows keep edits. Activity tests cover rotation and calendar cancellation.
  A 320 dp test covers double text size and an emptied cart.
- [Quick entry tests](../android/app/src/test/java/com/georgevina/souschef/ShoppingTest.kt)
  compare Android with 23 examples run through the [Swift parser](../ios/SousChef/Domain/RecipeParsing.swift).
  Package sizes, preparation and serving instructions remain notes.
  Unmeasured shopping requests keep the input text. Android also supports
  decimal commas and treats “half and half” as a product.
  The [Pixel test](../android/app/src/androidTest/java/com/georgevina/souschef/ShoppingTripDeviceTest.kt)
  left the tab mid-save and merged the submitted item into an older
  request. The bought item and a request in grams stayed separate.
  The [Swift duplicate logic](../ios/SousChef/Cloud/CloudRecordMapping.swift)
  made the same choice in all 24 orderings of those four rows. After
  a forced SQLite error, reloading restored the line for retry. Typing the
  same words again while the retry finished preserved the new draft.
- A [development CloudKit checkout](ANDROID_CLOUDKIT_PROBE.md#live-development-check-for-shopping-and-checkout)
  used the installed Pixel app with a temporary test adapter on the Mac.
  A single open request survived the merge. After checking it off and
  stocking it, Android recovered a lost reply without repeating the write.
  SwiftData read back one two-can batch and the owner’s note.
- On the Pixel, the [checkout test](../android/app/src/androidTest/java/com/georgevina/souschef/PurchaseDeviceTest.kt)
  synced a simulated owner edit from 500 to 750 ml during review. The new
  amount refilled the newest empty milk entry. A 300 ml lot, an older empty
  entry and an open grocery stayed intact. The new 250 g freezer batch kept
  its two-week expiry. After a lost response the app reopened and verified
  the four changes with one total write to the simulated gateway.
- [iOS put away](../ios/SousChef/Domain/Kitchen.swift) moves a purchase
  into the pantry and removes its shopping row. Android’s offline
  [CloudKit sync](../android/app/src/main/java/com/georgevina/souschef/CloudSync.kt)
  asks for a decision when someone changes that request before upload.
  The Pixel reopened two reviews, cancelled a removal, then kept one
  updated request and removed the other. Both stock additions survived.
  The [paired browser test](ANDROID_CLOUDKIT_PROBE.md#paired-pixel-and-browser-check)
  used Apple’s SDK with simulated replies. A second change during upload
  forced another review. The next sync kept the revised four-box request
  and sent one pantry creation. Live Apple concurrency remains unverified.
- [Competing checkouts](../android/app/src/main/java/com/georgevina/souschef/CheckoutConflict.kt)
  use the two local IDs linked at checkout. Android pauses when a previously
  synced grocery has disappeared and its local batch still contains stock.
  The review survives restart in the existing SQLite sync group. It checks
  the current kitchen and local lot again at confirmation. Choosing household
  stock discards that batch’s offline edits. Choosing a second purchase keeps
  the remaining amount as a separate lot even if both cooks refilled one
  placeholder. Sync again to download the latest household stock.
- The Pixel reopened the decision from the header, cancelled one choice,
  confirmed the other and pulled the household lot from a simulated CloudKit
  gateway. Tests also cover changes during upload, stale decisions, older
  version 16 checkout links and a separate lost receipt during a pause.
  Live iOS and Android races remain unverified. The check runs on Android
  when it sees the deletion. It cannot control a later independent iOS write
  or match old queues that lack a grocery-to-pantry link.
- [Two separate accounts on the Pixel](../android/app/src/androidTest/java/com/georgevina/souschef/ServerCheckoutDeviceTest.kt)
  put away the same grocery through a disposable companion server. With
  the `checkout` capability, the second request was rejected atomically.
  Both choices survived a lost rejection, reopening SQLite and two more
  syncs. The server kept one 500 g lot for the shared purchase and separate
  250 g and 500 g lots for distinct purchases.
- With [`checkoutReview`](../src/server/kitchen/companion.ts) the server
  checks all six editable grocery fields in the same transaction as the
  pantry changes. On the Pixel, the owner changed tea from one box to
  three and edited the oats note during the member’s upload. The
  member recovered a lost rejection, reviewed both items and approved
  removal. A second edit to four boxes prompted another review. The
  member kept that request and lost the successful reply. The owner
  still saw four boxes requested and one box each of tea and oats in
  stock. A later refresh invalidated a pending decision on rice only
  after the server confirmed that the owner had deleted the request.
  The settings test checks review, cancellation and refresh availability
  at double text size. With older servers Android checks the list before
  upload. An edit between that read and the write can still be lost.
- Stocking reuses the newest matching empty entry and keeps individual
  purchases separate from existing stock, including same-date lots. The
  pantry uses an overflow menu for quick
  adjustments and an explicit Use soon filter.
- SQLite schema 6 adds per-session timers and an optional completed pantry
  result. Timers stay on this device, outside the CloudKit record set.
  Timer detection uses the upper bound of ranges and accepts durations up
  to 24 hours. Manually set timers support 12 hours. The resume bar and
  notifications open the same cooking session. On Android the lock-screen
  equivalent to the [iOS Live Activity](../ios/SousChefWidgets/CookTimerLiveActivity.swift)
  is a private [custom notification](https://developer.android.com/develop/ui/views/notifications/custom-notification).
  Android runs the visible clocks. The compact view counts down the next
  deadline. Expanding shows the finish time and up to two more rows, with
  an overflow count when needed. Running timers appear soonest first,
  followed by completed timers newest first. Large type uses one extra row.
- For phones that hide sensitive content, the optional **Lock screen
  countdown** supplies a separate [public version](https://developer.android.com/develop/ui/views/notifications/build-notification)
  containing only a generic title, system countdown and finish time. It
  defaults off. The private notification retains its timer list and
  return action. Finished alerts show the saved deadline, even after
  delayed delivery. Android still controls which version appears.
  The [Pixel tests](../android/app/src/androidTest/java/com/georgevina/souschef/TimerNotificationDeviceTest.kt)
  inspected the serialized notification and inflated the Android template
  at 330 dp. The redacted version contained no recipe, timer label,
  household identifier or action. The Settings switch remained available
  at double text size. Secure lock screen visibility still needs a
  separate check.
- In two runs of the [offline package](../android/README.md#isolated-reminder-check),
  the Pixel posted a countdown, removed its public version and added it
  back with both deadlines unchanged. Each check read the previous
  notification from Android after the app returned to the launcher.
  With exact access off and the process stopped, the two silent alerts
  arrived 17.74 to 17.78 seconds late. Each carried the original finish
  time and no public version. **Stop** cleared Rice and left Beans
  available. A screenshot after **Open** confirmed Lemon rice at step
  one with both timers marked **Done**. The test package was removed.
  These observations do not predict delivery time on other devices.
- [iOS alert permissions](../ios/SousChef/Features/Settings/AlertPermissionsSection.swift)
  correspond to [Android notification settings](../android/app/src/main/java/com/georgevina/souschef/AlertSettings.kt).
  Android checks app access, the finished timer sound, countdowns, expiry
  notifications and exact alarms on return to the app. App permission
  requests leave reminder enrollment alone. Settings opens the relevant
  [Android notification channel](https://developer.android.com/develop/ui/compose/notifications/channels)
  after first use or the app notification settings before then.
  [Exact alarms](https://developer.android.com/develop/background-work/services/alarms)
  have a separate system screen on Android 12 and later. Without access,
  the scheduler uses an inexact alarm. On Android 12 and later, revoking
  access stops the app and removes existing exact alarms. While precise
  timing is enabled, the app also schedules an inexact backup 15 seconds
  after the next deadline. Normal delivery cancels or replaces that backup.
  Both paths check the selected kitchen and the same delivery history.
  The live countdown can remain visible with finish alerts blocked and vice versa.
  [Tests](../android/app/src/test/java/com/georgevina/souschef/AlertAccessTest.kt)
  cover app denial, independently disabled channels, silent timers, missing
  settings screens and an unchanged reminder preference. A separate
  [Compose test](../android/app/src/testDebug/java/com/georgevina/souschef/KitchenFlowTest.kt)
  verifies refresh on return. On the Pixel the access snapshot matched
  the operating system and the app, channel and alarm intents resolved.
  No permission prompt, settings change or notification post was made.
- [Expiry reminders](../android/app/src/main/java/com/georgevina/souschef/ExpiryAlerts.kt)
  follow the [iOS schedule](../ios/SousChef/Domain/ExpiryReminderSchedule.swift)
  and [tap destinations](../ios/SousChef/Domain/AppNotifications.swift).
  iOS prepares up to 14 days at a time. Android schedules the next eligible
  local day, including dates more than two weeks away. It reads committed
  stock from the selected kitchen in read-only mode at delivery. The alarm
  carries no food names. A stored day, time and kitchen let the app honor a
  delayed reminder on resume without replaying it when the alarm arrives.
  The app drops stale notices when the text changes or the kitchen switches.
  [Scheduler tests](../android/app/src/test/java/com/georgevina/souschef/ExpiryTest.kt)
  cover clock changes, simulated alarm loss, permission-independent opt-out,
  kitchen changes and recovery after a failed read. Even before the
  first launch after an update, reminders can read the original pantry
  schema without migrating it. Invalid dates and quantities are skipped.
  When a scheduled kitchen is temporarily unavailable, Android clears stale
  names and retries after 15 minutes, then one, four and six hours. An
  earlier reminder time takes precedence. Switching kitchens prevents a
  retry from posting the previous kitchen’s food. The
  [activity test](../android/app/src/testDebug/java/com/georgevina/souschef/KitchenFlowTest.kt)
  checks both taps through MainActivity and the pantry filter after rotation.
  On a [Pixel](../android/app/src/androidTest/java/com/georgevina/souschef/ExpiryDeviceTest.kt)
  both Android PendingIntents returned to a foreground test host using
  an isolated kitchen. An unsaved draft delayed navigation. A previous
  kitchen’s request could not replace it. Cook showed Rice pudding and
  excluded Plain rice. Pantry showed the milk and excluded later-dated rice.
  App notifications were off for that test.
- A [separate offline Pixel build](../android/README.md#isolated-reminder-check)
  exercised real delivery with a silent channel. We changed milk to yogurt
  after scheduling, stopped the background process and confirmed it was gone.
  Android started a new process and posted “Yogurt expires today.” The next
  alarm was scheduled for the following morning. Invoking the posted intents
  opened Cook with only Vanilla yogurt, then Pantry with only the expiring
  yogurt. A kitchen switch cleared both the notification and alarm and left
  the original rows intact. Notification access was granted only to the
  disposable package, which was removed. That physical test did not
  exercise shade taps, lock-screen appearance, sound or a reboot.
- The [custom timer](../android/app/src/main/java/com/georgevina/souschef/TimerDial.kt)
  follows the [iOS dial](../ios/SousChef/Features/Cook/CustomTimerSheet.swift)
  with five minutes initially selected, a twelve-hour maximum, a duration
  in words and minute adjustments that preserve a half-minute offset.
  The quick controls wrap when needed. A [320 dp test](../android/app/src/testDebug/java/com/georgevina/souschef/KitchenDisplayTest.kt)
  checks their line widths at double text size, disabled controls at the
  limits and the default step name. On the [Pixel](../android/app/src/androidTest/java/com/georgevina/souschef/CookDeviceTest.kt),
  adding a minute to 30 seconds showed the duration below the dial. The
  timer’s JSON round trip preserved a 40-character name ending in a single
  multi-code-point emoji. The test invokes accessibility actions directly.
  Spoken TalkBack feedback and physical haptics remain unverified.
- The [iOS notification delegate](../ios/SousChef/Domain/AppNotifications.swift)
  presents timer alerts while the app is open. Android keeps one
  [foreground clock](../android/app/src/main/java/com/georgevina/souschef/TimerViews.kt)
  across Cook, Settings and editors. When Android cannot post a finished
  alert and Cook is paused, a banner groups completions and offers **Open
  Cook**. The [layout tests](../android/app/src/testDebug/java/com/georgevina/souschef/CookLayoutTest.kt)
  cover double text size, dismissal, notification access and missed deadlines
  while stopped. On the Pixel an eight-second timer finished over a pantry
  draft with notification access simulated as blocked. The banner sat above
  the keyboard. Opening the step and returning preserved the draft and
  the longer timer.
- Like the [iOS resume bar](../ios/SousChef/Features/Cook/CookResume.swift),
  Android names the next timer for screen readers. It uses the duration
  to distinguish repeated names and spells out the time left. The
  bar retains the recipe and step, and Android also shows how many
  earlier timers have finished. The Compose test advances two Rice
  timers through both deadlines. With two Step 1 timers on the Pixel,
  the resume action included the current step, the five-minute timer’s
  label and its remaining time. Spoken TalkBack feedback and direct
  visual comparison with the iOS simulator remain unverified.
- A separate [offline Pixel check](../android/app/src/reminderCheck/java/com/georgevina/souschef/ReminderCheck.kt)
  used silent notifications without exact alarm access. With Settings open,
  Rice posted 55 ms and 70 ms after its deadline in two runs with no
  duplicate banner. After process exit Android started a new process and
  posted Beans 45,793 ms and 45,740 ms late respectively. These are
  individual observations. **Stop** cleared Rice alone.
  **Open** on Beans restored the Lemon rice step with both timers done.
  The temporary package was removed. Audible delivery and exact alarm
  timing on hardware still need verification.
- Finished timers use a separate alert channel. **Stop** cancels one alert
  and **Open** returns to the matching session. Each action is scoped to
  the kitchen, recipe, timer and deadline. Legacy open links match the
  original timer ID. A ten-minute delivery history prevents replay on
  switching kitchens, app upgrades and notification permission changes.
  Repeat sound is opt-in, uses [Android’s repeated notification flag](https://developer.android.com/reference/android/app/Notification#FLAG_INSISTENT)
  and requests a five-minute timeout. Delivery more than one minute late
  skips repetition. Android controls sound, visibility and timing. There
  is no override of silent mode or Do Not Disturb.
- The [Pixel notification test](../android/app/src/androidTest/java/com/georgevina/souschef/TimerNotificationDeviceTest.kt)
  reopened an isolated cooking session and passed notifications through
  Android parcel serialization and the system template builder. The test
  inflated and reused views with four, three and one timers. The dark
  preview showed matching compact and expanded clocks, the overflow
  count, a completed timer and the next deadline. No alert was posted.
  [Automated tests](../android/app/src/test/java/com/georgevina/souschef/TimerTest.kt)
  also cover simultaneous deadlines, stale Stop actions and a late wake.
  The receiver reads the recipe and timers in one read-only query, including
  on the first database version with timers. If a scheduled kitchen becomes
  unreadable, the receiver clears stale names and retries due timers for up
  to ten minutes. Earlier deadlines take priority over a retry. The app only
  posts timers read from the current kitchen.
- In a [separate offline Pixel check](../android/README.md#isolated-reminder-check),
  the phone showed a countdown notification for two 25-second timers with
  the same deadline. We stopped the background process. With no exact alarm
  access, the system started a new process and both silent finish alerts
  were present about 22 seconds after the deadline. Android added a group
  summary. Invoking **Stop** on Rice cleared only its alert. **Open** on
  Beans resumed Lemon rice at the correct step with both timers marked
  **Done**. The check invoked the actions from Android’s posted notifications.
  It did not exercise shade taps, exact alarm permission, a reboot or sound.
  We removed the temporary test package. The debug app’s notifications
  remained off.
- [Timer delivery](../android/app/src/main/java/com/georgevina/souschef/TimerAlerts.kt)
  follows the [iOS restore rule](../ios/SousChef/Features/Cook/CookTimerAlerts.swift)
  for timers that finished while notifications were disabled. The phone
  remembers only the deadline and an opaque ID for each muted timer.
  Re-enabling alerts retires elapsed deadlines and arms the ones still
  running. A replacement timer can alert independently. Switching kitchens
  replaces timer notifications under the selection lock, even if a
  server or browser callback stalls.
- In the offline Pixel test, Rice finished after the process exited with
  notifications off. Granting the temporary package notification access
  showed only the Beans countdown. Switching kitchens cleared it. Returning
  restored its original deadline. After a second process exit the single
  Beans alert was observed about 33 seconds late. Its **Open** action
  restored Lemon rice at the first step with both timers marked **Done**.
  On a second fresh installation, the app reported exact alarms off.
  The Beans alert was observed about 24 seconds late. Switching kitchens
  cleared that finished alert. Returning preserved both saved timers
  without replaying either alert. Both runs used silent channels and
  removed the temporary package. The installed debug app’s permissions
  stayed unchanged.
- On a disposable Android 15 emulator, granting access changed an active
  countdown to an exact alarm. We rebooted across the scheduled pantry
  reminder. After startup the shade showed the updated yogurt reminder
  and the running countdown. The system scheduled the reminder for the
  following day. Rice and Beans fired 45 seconds apart, the second with
  the screen asleep. Tapping **Stop** in the shade cleared Rice alone.
  **Open** restored the Lemon rice step with both timers done. **Show in
  Pantry** waited for the cooking screen to close, then showed only yogurt.
  These checks used silent channels. They do not establish audible behavior
  or notification visibility on a securely locked phone.
- Turning off exact access on Android 15 originally removed the only
  scheduled timer alarm and killed the process. With the backup installed,
  Rice fired once at its precise deadline. Turning access off left one
  inexact wake-up for Beans. With the screen asleep, Android started a new
  process and posted Beans once about 68 seconds late. No timer alarm
  remained. This was one emulator run. Timing depends on the device.
- Earlier Pixel testing used a disposable recipe. A 12-second timer finished while
  another counted down across tabs and an in-place APK update. The resume
  bar reopened the right step. Canceling one timer left the other running
  through the pantry confirmation. Finish stopped the session. The Pixel
  had alerts disabled, so physical sound and lock-screen delivery
  remain unverified. Robolectric checked alarm scheduling and notification
  contents, including permission denial. No phone permissions changed.
- A swipe from ingredients to instructions worked on the Pixel. Compose
  tests exercised tablet and simulated tabletop layouts, opening a timer
  while editing a pantry draft and ignoring a stale timer link. These tests
  do not establish hinge placement or behavior on a physical foldable.
- Android shopping tests read 125 named aisle examples and 11 unknown
  names from the iOS tests. A guess applies when creating an item.
  Existing categories remain unchanged. Bulk removal and undo compare
  the affected records inside one transaction. Undo is scoped to the
  active kitchen and held in memory. Tests cover a conflicting restore,
  canceled confirmation and separate tablet and phone layouts.
- On the Pixel, two local groceries entered from the quick field appeared
  under Produce and Dairy. Checking milk moved it into the cart. The
  Produce filter kept the cart visible. Clearing the checked row and
  deleting the selected apple row were both undone with their original
  checked states. Both rows survived an in-place update. A left swipe
  removed the apple row and Undo restored it. Clearing the two disposable
  groceries left an empty list. No share was sent.
- SQLite schema 7 adds a device-only inbox to each kitchen. Up to 12
  distinct shared inputs of 50,000 characters each wait in arrival order.
  A save inserts a new recipe and consumes the corresponding input in one
  transaction. The original stays queued if the photo or insert fails.
  Tests cover a populated schema 6 upgrade, account isolation, duplicate
  delivery, recreation, canceling review and preserving a pantry draft.
- [Incoming recipes](../android/app/src/main/java/com/georgevina/souschef/RecipeInbox.kt)
  use Android share intents with text or a single web URI. The selected
  kitchen owns each input from delivery. A switch before the local write
  prompts the sender to share again. Meal edits, publication dialogs and
  Settings stay open. Like [iOS](../ios/SousChef/Features/Recipes/RecipesView.swift),
  Android opens an existing recipe from the same page without fetching it.
  Matching ignores scheme, leading www, trailing slashes, fragments and
  utm_, fbclid and gclid tracking parameters. Android also collapses pending
  links by this key and distinguishes encoded path separators and ordered
  query values. It checks the oldest input and the saved recipe together in
  SQLite. An active review keeps its edits if the page is saved elsewhere.
  A [Pixel test](../android/app/src/androidTest/java/com/georgevina/souschef/RecipeShareDeviceTest.kt)
  queued three inputs while editing meal notes in a disposable household
  seeded by a simulated CloudKit gateway. Two links opened one saved recipe
  and a different dish stayed available for review after state restoration.
  Only the meal was pending for sync. Reopening SQLite confirmed one meal,
  the original two recipes and an empty queue after dismissal.
- [On-device reading](../android/app/src/main/java/com/georgevina/souschef/DeviceReading.kt)
  follows the [iOS merge rules](../ios/SousChef/Domain/RecipeParsing.swift)
  for paste, scanned text and unstructured web imports. Android gives
  Gemini Nano numbered lines and accepts groups of consecutive line
  numbers. A quoted line must match exactly one source line. Both paths
  remove recognized section headings from the model’s ingredient and
  method groups. Quantities, instructions and metadata come from the source.
  Structured data bypasses inference. Beyond 6,000 characters or 400
  nonempty lines Android uses the full plain reader. It preserves longer
  ingredient and step lists from a clearly divided recipe. An introductory
  sentence like “A quick lunch” no longer starts the ingredient list.
- The [package reader](../android/app/src/main/java/com/georgevina/souschef/PackageReading.kt)
  checks the printed brand and name, restricts categories, parses net amounts,
  and computes nutrition from printed values with one unambiguous basis.
  This extends offline label reading to devices without an available model.
  Scanned nutrients stay in the batch’s existing `foodFactsJSON` field. Both
  platforms use explicit nutrition first. Manual edits retain the existing
  same-name sharing behavior. The companion upload sends shared nutrition
  only. A [round-trip test](../android/app/src/test/java/com/georgevina/souschef/DeviceReadingTest.kt)
  covers the CloudKit record codec without contacting Apple.
- The [Pixel scan tests](../android/app/src/androidTest/java/com/georgevina/souschef/ReadingDeviceTest.kt)
  used real English OCR and controlled model responses on generated photos.
  A two-page recipe kept both servings, three ingredients and three steps.
  The 500 g oat package yielded 375 kcal per 100 g. Saving and reopening
  preserved the manually chosen place, note and another batch’s nutrition.
  With Gemini Nano disabled, correcting the same scan to a drink with
  90 kcal per 200 ml updated the preview to 45 kcal per 100 ml. Opting out
  of nutrition preserved the entered name and quantity and saved the
  corrected note without nutrients. Temporary pages were removed.
  The live Pixel rerun used the same debug images and real Gemini Nano
  output. It kept the three ingredients and three steps without importing
  their headings. The oats scan preserved the printed brand, name, amount,
  manual location, note and nutrition after reopening. A separate live
  text check preserved the berry salad amounts and directions and converted
  18 g of protein per 200 g of yogurt to 9 g per 100 g. Neither test
  opened the camera or personal photo library.
- The parser tests use the iOS app’s pancake HTML, fenced recipe JSON,
  omelette and cookbook fixtures. The Android link reader uses HTTPS,
  checks redirect destinations and caps a page at 4 MB and a photo at
  8 MB. Pasting text never fetches remote images. The Android review
  form requires a tap to contact the site after receiving a link.
- On the Pixel an Android SEND intent delivered a public bread recipe
  link. The editor showed the photo, title, servings, time, ingredients
  and an amount warning. Canceling returned to the URL, which remained
  queued across relaunch. Dismissing it saved no recipe. A separate
  synthetic text share edited to contain JSON saved two ingredients
  and two steps. The only saved test recipe survived an in-place
  update, then was removed. The library was empty afterward.
  These tests used Android intents directly and did not
  exercise the system chooser in another app.
- The [Android photo strip](../android/app/src/main/java/com/georgevina/souschef/ScanInput.kt)
  follows [PhotoStrip on iOS](../ios/SousChef/UI/PhotoStrip.swift) with
  up to four label images or six cookbook pages, removable previews and
  direct Camera and Photos actions. Android only opens a previously
  authorized camera on first entry into an empty scan. Manual arrows
  allow reordering after a picker returns. Compose tests checked the
  remaining selection limit, the final single slot, cancellation,
  malformed images, an over-limit provider, restored six-image label
  drafts and camera cancellation across recreation.
- The [Pixel picker check](../android/README.md#pixel-photo-picker-check)
  used Android 16’s system photo picker with camera permission off.
  Two marked pages were selected in reverse gallery order, read by
  offline English OCR and reviewed. The title image became the cover.
  Canceling a new selection and canceling a cover replacement preserved
  the prior state. After removing the originals, the reopened SQLite
  kitchen retained one pending recipe, two servings, three ingredients,
  three steps and the cover without its test metadata. The test did
  not use an Apple account or capture a physical book.
- The same Pixel chose an isolated UPC-A image and a separate oat label
  through the real system picker. Online lookup and Gemini Nano were
  disabled. The draft kept stock unchanged through the nutrition review.
  After saving and reopening, one pending 500 g batch retained the barcode
  and 375 kcal per 100 g. No label photo was attached. Only the generated
  media was selected. Physical camera capture remains unverified.
- Scans use a bundled English model. Page images
  stay in private cache outside the recipe database. Removing a page,
  canceling the import or saving the recipe deletes the corresponding
  temporary files. The next import prunes abandoned pages after 24 hours.
  Page layout tests reuse the iOS two-column and orphaned-number fixtures.
- On the Pixel, two generated page images were reordered, read, reviewed,
  read again after canceling review, and saved as one recipe. The result
  contained all three ingredients, two servings and all three steps.
  Cook offered a three-minute timer for the first step. The test recipe
  was removed. Real photos, camera capture and the system picker remain
  unverified. The debug sample is absent from the release APK.
- Existing kitchens skip onboarding. Tests cover interrupted setup, opting
  out, preference changes across recreation and tablet navigation. On the
  Pixel the in-place update skipped setup, Settings opened the Household
  screen and replaying the tour allowed a notification opt-out.
- Android schedules one inexact alarm for the next eligible local day and
  rechecks the active kitchen at delivery. Tests cover stock changes,
  grouping, yesterday’s cutoff, daylight saving time, duplicate delivery
  and switching kitchens. The physical Pixel kept notifications off.
- Community supports guest and signed-in v2 reads, including search and inline
  detail photos. Direct browsing computes pantry matches locally. The editor
  receives new recipe, ingredient and step IDs. SQLite schema 8 adds
  device-local associations by kitchen, service and publication. Saving
  again opens the existing recipe. Deleting a recipe removes its link.
  Tests cover upgrade from schema 7, invalid images, failed transactions,
  origin and kitchen isolation, local edits, outage and retry.
- Pixel testing used a public flan recipe in an empty local recipe book.
  Search, Trending, profile, inline photo, ingredients and save worked.
  A favorite followed the copy through another in-place update. The saved
  copy opened in Cook and was removed, leaving the library empty. No
  live Community writes or CloudKit sync were performed in that check.
- iOS Community uses native Apple authentication. On Android the
  [Chrome sign-in](../android/app/src/main/java/com/georgevina/souschef/AppleCommunity.kt)
  uses an associated Services ID and requires
  [Community configuration](COMMUNITY.md#sign-in-with-apple-on-android).
  The [isolated Pixel exchange](../android/README.md#isolated-apple-account-test)
  recovered an iOS cook and unlisted recipe with simulated Apple responses.
  The installed filter resolved the callback. Duplicate delivery was rejected.
  The server verified both revocations after account deletion. A second
  Pixel test tapped through the sign-in dialog, opened My shared recipes,
  verified the unlisted recipe and signed out with a simulated browser.
  Compose tests checked the Chrome launch intent, cancellation and email fallback. Live
  Apple registration, consent and automatic return are unverified.
- Both sign-in paths use the Community publisher token. There is no
  automatic account linking by email. The app discards the temporary login,
  encrypts the service-specific token and profile with an Android Keystore
  key and excludes the file from backups. Offline startup reads this file
  locally. A 401 clears the session. Sign-out removes the local credentials.
  The backend retains the token hash for up to 90 days unless revoked.
- The [Pixel account test](../android/README.md#isolated-community-device-test)
  exercised the Kotlin client against the repository’s in-memory Community
  functions with a synthetic author and reader. It verified signup, edit,
  reopening, sign-out and sign-in, following and unfollowing, likes, tip
  creation, editing and removal, account deletion and tamper detection.
  Compose tests cover form validation, failed submission and retry, removal
  confirmation and the self-rating restriction. The release service, Apple
  authentication and email delivery were outside these tests.
- Android’s direct publishing flow uses the v1 recipe snapshot and v2
  account list. Local publication references are separate from saved
  recipe links and scoped by service, cook and kitchen. Production CloudKit
  UUIDs use the iOS source key calculation. Local recipes and development
  kitchens use separate keys. No private kitchen migration is involved.
  The service can provide a public HTTPS link for the Android share sheet.
- On the Pixel, the Kotlin client published a fictional unlisted recipe
  with a JPEG against the isolated service. A public update kept the
  publication ID, advanced the revision and appeared in the feed. The
  service verified that private notes, pantry mappings and the excluded
  URL were absent. After unpublishing it returned 404 and retained no
  uploaded photo. A separate signed-out device check opened sign-in from
  a local recipe without submitting credentials. Compose tests cover
  consent, visibility, opting out of the URL, updates and removal. Live
  publishing and cross-device iOS edits remain unverified.
- The word filter follows iOS whole-word, case, accent and plural rules
  across Community listings, recipe snapshots and tips. It leaves private
  kitchen fields and the cook’s publication manager alone. Filtered
  downloads stop before saving. The feed follows up to five hidden or
  duplicate pages at once and preserves the next cursor for manual loading.
  Tests cover shared iOS examples, full hidden pages and ingredient notes.
  On the Pixel, the client skipped a filtered first page and returned the
  second page’s recipe from a synthetic feed.
- [Community settings](../android/app/src/main/java/com/georgevina/souschef/CommunityViews.kt)
  mirror the [iOS safety section](../ios/SousChef/Features/Settings/OtherSettingsViews.swift).
  The filter count opens separate lists for blocked cooks and hidden
  recipes. Guidelines and the contact address open an external browser
  or an empty email draft. Compose tests inspect both intents, verify that
  a draft service address survives navigation and recreation, and check
  actions at double font size. An [isolated Pixel test](../android/app/src/androidTest/java/com/georgevina/souschef/CommunitySettingsDeviceTest.kt)
  checked identical IDs across two services after reopening preferences.
  Direct filters stay local to each Community service.
- [From your pantry](../android/app/src/main/java/com/georgevina/souschef/CommunityPantry.kt)
  ranks up to 100 recent public recipes by fraction of distinct ingredients
  on hand, then number on hand, then original order. As on iOS, direct
  browsing normalizes case and whitespace and excludes shopping entries
  and amounts at or below 0.000001. It compares names only. Stock changes
  reorder the loaded candidates offline. V2 companions compute matches
  on the selected kitchen server using its own ingredient rules. V1
  keeps the original search order with local ingredient checks.
- Compose tests exercise a two-column grid and a single column at double
  text size, tag and search changes, sign-in prompts, opening a recipe,
  ingredient status, hiding and canceling a block. The Pixel reopened
  a disposable SQLite kitchen, added missing cream and re-ranked two
  synthetic pages without more network reads. The companion test ranked
  pear pie ahead of a tart missing cream. The public request contained
  only the tag, page size and sort order.
- An [unlocked Pixel test](../android/app/src/androidTest/java/com/georgevina/souschef/CommunityGridDeviceTest.kt)
  displayed a fictional guest feed in dark mode. Normal text showed two
  columns, and double text showed one. The first large-text capture
  clipped the selected filter. After the fix, changing text size kept
  **From your pantry** fully visible. The heart offered sign-in, and
  replacing basil with cream ranked the soup first without a feed request.
  **Save recipe** and **Open saved copy** returned the same local ID.
  Reopening the isolated database confirmed one copy and both pantry rows.
  The test checked the card description and separate heart action.
  Spoken TalkBack output and live publication remain unverified.
- The [iOS cook profile](../ios/SousChef/Features/Community/CookProfileView.swift)
  and [Android profile](../android/app/src/main/java/com/georgevina/souschef/CommunityCook.kt)
  show a bio and counts for recipes, followers and cooks followed. Android
  stacks the counts at larger text sizes. A cook can block another cook
  from the profile menu and unblock from the same screen. Back returns
  through recipes and profiles to the original feed and filters.
- [Android social state](../android/app/src/main/java/com/georgevina/souschef/CommunityReactions.kt)
  is scoped to the current Community screen, account and kitchen.
  Cards, profiles and recipes share immediate changes. Concurrent taps
  on the same action are ignored. A failed request restores the prior
  state, and older reads cannot replace a pending or more recent write.
  A fresh response with viewer data reconciles the counts. Switching
  accounts cancels pending UI work. A request already received by the
  service can still complete for the original account.
- Guests can choose Like, Follow or I made this. Direct browsing offers
  Community sign-in. Companion browsing describes the server connection.
  Neither path replays the original action on sign-in. Cards group
  recipe facts into a screen reader description with a separate heart.
  Compose renders at standard and doubled text size and interaction
  tests cover nested navigation, account changes, rollback, missing
  profiles, confirmation, unblock and the two guest paths. Physical
  TalkBack, vibration and an unlocked cook profile check remain open.
- In the isolated Pixel test, requesting a cook’s profile before, during
  and after following returned follower counts of zero, one and zero.
  The test also fetched the author’s recipes. The service checked the
  ordered requests including one write per like and follow despite
  duplicate taps. Companion tests checked a linked profile and social
  writes against an in-memory kitchen server.
- Like the [iOS client](../ios/SousChef/Server/CommunityClient.swift),
  [Android](../android/app/src/main/java/com/georgevina/souschef/ServerCommunity.kt)
  prefers the companion when viewing a server kitchen. The v2 account
  check runs after guideline acceptance. Browsing, linked profile edits,
  Following, likes, ratings, tips, reports, blocks and hides use the
  kitchen session. The phone’s direct publisher credentials stay separate.
  Server filters are cached by host and kitchen account. Unconfirmed
  hides stay local. The user can explicitly switch back to direct access.
- On v2, feed, detail and save requests name the kitchen on screen. Saving checks
  the server’s existing copy, then resolves its ID through the offline
  mirror. A download preserves unsent edits and pending deletions. Requests
  do not replay automatically. A preflight check cannot guarantee uniqueness
  for simultaneous saves from separate devices.
- The [Pixel companion test](../android/README.md#isolated-server-community-test)
  used real SQLite authentication and kitchen operations, a temporary
  loopback HTTP adapter and a fictional public service. It edited a linked
  profile, followed, liked, rated, removed a rating, blocked and unblocked,
  reported a tip and recovered a committed save after an HTTP 503.
  Reopening and retrying left one server copy and one counted save. The
  offline recipe retained ingredients and steps after the session cleared.
  Local tests also cover a changed viewer, kitchen switch, stale revision,
  unsent draft and pending deletion. This checks the data path. Interaction
  on the physical screen and live server credentials remain unverified.
- [Server update review](../android/app/src/main/java/com/georgevina/souschef/ServerUpdates.kt)
  maps offers by kitchen and saved recipe ID, including multiple copies of
  one publication. The feed banner and saved recipe both ask for confirmation
  before replacing or skipping for the entire kitchen. Checks run on resume
  and Community entry after consent with a 15-minute interval and manual
  refresh. Replacing refuses unsynced edits to the fields it would replace.
  Other local changes remain pending through the download.
- [SQLite review checks](COMMUNITY_API.md) compare the saved record,
  ingredient and step rows, origin and public revision during the write.
  Tests simulate a step edited while the public response is in flight.
  A standalone Next build with isolated storage and fictional upstream
  responses rejected stale apply and dismiss requests over HTTP, skipped
  version 3 and replaced the original copy in place with version 4.
  Older servers can still change between preflight and the action. The
  confirmation explains that they use the latest available revision.
- The isolated Pixel test also skipped version 2, applied version 3, lost
  the reply and reopened the revised steps offline with the original ID.
  Notes, favorite and calories stayed local and pending. The service
  recorded one dismissal and one replacement. Compose covers both
  confirmations, cancel and refresh. No live household was used.
- [Companion publishing](../android/README.md#publish-from-a-server-kitchen)
  follows the [iOS sharing sheet](../ios/SousChef/Features/Community/PublishRecipeSheet.swift)
  with a linked cook, public and unlisted options, update and removal.
  Android asks before syncing other pending kitchen changes. It requires
  the reviewed publishing operations on the server to preserve photo
  and source link choices. Source lookup uses the publication ID and
  selected kitchen. Unpublishing works by ID even without a local source.
  The direct publisher remains available separately. Legacy companion
  publishing lacks the reviewed photo and source controls and stays off.
- [Older services](../android/README.md#older-community-services) support
  one page of 50 recipes, search, details, local pantry matches, offline
  copies, device-local filters and a manual email report draft. A missing
  v2 account operation selects the older companion API. Direct access
  probes the unfiltered feed before falling back to nested v1 snapshots.
  Permission and connection failures do not trigger a switch.
- On v1, the iOS client uses a server save operation that targets the
  server’s current kitchen. Android uses the private recipe creation
  operation with an explicit kitchen ID. It strips legacy pantry mapping
  markers from ingredient notes. The per-kitchen import table records
  the attempt and returned recipe ID separately from local imports.
  Lost receipts require confirmation before another write. These copies
  have no server revision link. Two devices can still save separate copies.
- The [legacy Pixel test](../android/README.md#pre-v2-server-test)
  exercised the pre-v2 server from commit 157f3c0 with in-memory SQLite
  and fictional public recipes. The default kitchen stayed empty and
  the second kitchen had two private recipes after an interrupted save,
  database reopen and download. The Pixel reopened the JPEG offline.
  The archived file reader allowed another member of that kitchen to
  open it and rejected anonymous access. A local test loses the attachment
  response and checks that a retry downloads the copy without uploading
  twice. Compose tested hidden controls and the email draft.
  The device also used synthetic direct responses to check search,
  author attribution, revision tracking and reopening a saved copy offline.
- The [isolated Pixel test](../android/README.md#isolated-server-community-test)
  exercised an unlisted post with a lost receipt, linked account listing,
  exact source lookup, public update with a JPEG and link, removal and
  reopening the offline kitchen. The fictional service received neither
  private notes, stock mappings, nutrition nor kitchen IDs. Compose
  checks guideline acceptance, confirmation before sync, visibility,
  updating and canceling removal. No public service was contacted.
- Reports support all seven iOS reasons, guest and signed-in submission
  and optional notes. The device tracks the most recent 500 reported tip
  IDs per service. A recipe report hides the recipe independently of
  its saved copy. HTTP 405 or 501 offers a manual email draft. A 404
  indicates missing content. Other failures keep the form open for retry.
  Compose tests cover retry, filtering tips, block confirmation and the
  draft screen. No email was sent.
- The Pixel submitted two identical guest reports about one fictional tip
  to the in-memory service. It stored one open report. A signed-in cook
  reported a recipe separately. The test verified isolation across test
  installations and filtered only the reported tip.
- The iOS client exposes moderator methods without a dedicated moderator
  screen. Android supports queue and resolution methods through both
  the direct and companion accounts. The Pixel verified a regular server
  account stopped before requesting queue data. Local tests
  use mock responses for queue access and four resolution actions. The
  Pixel checked that the app rejected a regular account locally and the
  isolated service returned 403 on a direct queue request. No action was
  taken on a live report.
- SQLite schema 10 adds the cook ID and skipped revision to device-local
  Community links. Existing links retain their IDs and acquire a cook ID
  on update. After guideline acceptance, revision checks send public IDs
  in batches of 100. Save counts use a service-specific installation hash
  without a bearer token. Failures leave the offline copy usable.
- The Pixel saved a fictional recipe in a disposable kitchen, skipped
  revision 2 and applied revision 3 against the isolated service. After
  reopening, the note, favorite, nutrition, cooking date and ingredient
  mapping remained. The service counted two save requests once. Local
  tests cover populated schema 9 upgrades, rollback, edits during download,
  switching kitchens, active cooking, dismissal, undo, cancel and retry.
  This test used no live account or CloudKit connection.
- SQLite schema 9 adds nullable nutrition and product JSON to pantry rows.
  Upgrade tests start with populated version 8 stock. Native test sync maps
  both byte fields and preserves the original UTF-8 on unrelated changes.
  Tests cover the shared Open Food Facts fixtures, conversions, rollback
  across batches and recipe estimates. Live label transfer still needs
  verification in a development household.
- Pantry and the food editor can start live barcode scanning. CameraX
  analyzes the newest frame, closes it after reading and releases the
  camera on pause or exit. Live and photo scans share a product decoder.
  Android makes online lookup an explicit choice before starting a live
  scan. iOS uses the global lookup preference. Neither saves food until
  the cook reviews the draft. The offline path uses a prior product in
  the selected kitchen without requesting a remote image.
- [The iOS editor](../ios/SousChef/Features/Pantry/PantryItemEditor.swift)
  applies the latest matching pantry item when adding food. Android also
  offers this offline choice for a typed barcode in a new draft. It treats
  UPC-A and its EAN-13 representation as the same package. An explicit
  amount edit takes precedence even after returning to one each. The
  Pixel test reopened the matching batch and verified the note, location
  and package-only nutrition. The other same-name batch stayed unchanged.
- Android checks returned product identifiers and the preview image path
  against the requested package. All 15 saved product responses pass.
  When a refill changes the barcode, Android drops the previous package’s
  facts if no replacement label is available. This differs from
  [iOS refill behavior](../ios/SousChef/Domain/Kitchen+Refill.swift).
  CloudKit and companion merges keep the chosen barcode and package facts
  together when the household and phone have different products.
  Equal barcodes still allow an independent label update. Shared nutrition
  remains a separate field.
- iOS highlights a recognized product with VisionKit. Android draws the
  decoded line across the bars during confirmation and uses the system
  confirmation haptic on Android 11 and newer. Live decoding uses the
  CameraX crop. The line follows the sensor and preview transforms.
  A missing transform suppresses the line without blocking the read.
- A [Pixel image queue check](../android/README.md#barcode-preview-check)
  placed one generated EAN-13 in the center of a YUV frame and another
  in the visible crop. Only the visible product reached confirmation.
  Pixel checks covered the rotated line position, throttling, frame
  closure, invalid crops and cancellation with queued callbacks. A
  separate offline scan canceled a refill, then saved it and reopened
  one jar on the original row with its note and fridge location intact.
  These checks require no camera permission.
- On a disposable Android 15 emulator with only a virtual rear camera,
  device discovery retries consumed most of the initial preview timeout.
  After separating the two timeouts, the first offline scan after a cold
  launch highlighted the generated barcode, opened the correct unsaved
  draft and released the camera. Cancel left an empty pantry. At 320 dp
  and double font size the scanner and draft moved adjacent actions onto
  separate rows without splitting the button labels.
- Unit tests cover all six product formats, rotation, padded buffers, timing,
  duplicate suppression, unrelated QR codes, swapped products and lookup
  fallback. Compose tests cover editing, prefill, missing products and retry.
  The Pixel decoded a generated EAN-13 from two padded frames and opened
  an unsaved draft. Cancel returned to the empty pantry. This test didn’t
  grant camera permission or access personal images.
- On an isolated Android 15 emulator, a generated EAN-13 passed through
  the virtual rear camera, system camera app and photo picker. Initial
  resampling softened the bars enough to defeat normal decoding. A shared
  scan-line contrast retry recovered both live frames and the captured JPEG.
  Permission denial left manual entry and the picker available. Camera
  service events confirmed disconnect on stop and backgrounding, then
  reconnect on resume. An offline save survived restart, a rescan offered
  a refill, and canceling kept the original count. An explicit online scan
  returned the expected 400 g package. Physical optics remain unverified.
- The Pixel decoded a generated UPC locally. An explicit Open Food Facts
  lookup returned a 12-can pack with a preview. Selecting two packs and
  changing the measure gave 288 fl oz. The barcode, brand, package and
  quantity survived relaunch and an in-place upgrade. Changing the barcode
  hid the old label.
  A separate generated oat label filled name and notes after OCR review.
  A manual 380 kcal per 100 g yielded 190 kcal per serving for 200 g
  divided by four. Scaling to five changed the amount to 250 g and kept
  the same per-serving value. These tests used the device-local kitchen.
  The recipe and both foods were removed. The release APK excludes the
  debug sample controls. No camera capture or personal photos were used.
- Deletion history covers pantry items, individual and bulk shopping
  removals, recipes with their planned meals and individual meals. Restore
  uses the original IDs and retains photo references while the kitchen
  is open. It skips rows already present and preserves any newer saved
  Community copy. It leaves ended cooking sessions and timers stopped.
  The history follows the same household through a refresh and is dropped
  on a change of kitchen, account revocation or process death.
- The two undo switches default to off, matching iOS. The button follows
  Android accessibility timeout recommendations. Shake uses the foreground
  accelerometer with the same alternating swings, time limits and gravity
  filter as iOS. Tests cover shaking, drops, tilting, pause, confirmation
  and cancel. A physical shake remains unverified.
- On the Pixel, deleting and restoring a pantry row brought back its photo.
  Deleting a recipe and tapping Undo restored the scheduled dinner. The
  planner also restored the meal independently. After an update, a long
  press moved dinner to lunch. Swipe removal and Undo kept the new slot.
  Pantry swipes exercised both use and delete. Tests cover failed writes,
  expired stock prompts and a simulated household delete, sync, undo and
  re-upload. The undo flow has yet to be checked against live CloudKit.
- The [iOS recipe panel](../ios/SousChef/Features/Recipes/RecipeInsightsPane.swift)
  and [Android panel](../android/app/src/main/java/com/georgevina/souschef/RecipeInsights.kt)
  filter the library by ingredient coverage, expiry, cooking time, favorites,
  popularity, creation date and tag. Both count recipes with no missing
  ingredient in **Ready to cook**. Android also marks amounts that need
  checking in Pantry, Recipes and Cook. The recipe details explain each check.
  [Layout tests](../android/app/src/testDebug/java/com/georgevina/souschef/RecipeInsightsTest.kt)
  measure the expiry label inside its tile, stacking at 320 dp and long
  titles with right-to-left layout at double text size.
- The [Pixel library test](../android/README.md#isolated-recipe-library-checks)
  exercised six recipes in a disposable offline household. The monthly
  leader was leek soup with three meals. Changing to **This week** put
  pears first with two meals, counting a planned and cooked meal once.
  The Pixel opened toast beside the ranking at a simulated 820 dp width,
  switched filters, then showed recent recipes at double text size.
  The pear recipe called for 120 g. One pear by count triggered **Check
  amounts**, 60 g showed **Need 1** and 150 g showed **Ready**.
  Reopening SQLite verified the final weight and unchanged bread, recipes
  and meals. Real folding hardware and spoken TalkBack remain unverified.
- The [Android library](../android/app/src/main/java/com/georgevina/souschef/RecipeViews.kt)
  follows the [iOS recipe book](../ios/SousChef/Features/Recipes/RecipesView.swift).
  Compared the six sample cards in an iPhone 17 Pro simulator with the same
  titles on a Pixel 9 Pro XL in dark mode. Both show a two-column grid,
  favorite hearts, time and ingredient coverage. Android keeps Material
  navigation and opens search from the header. The add menu includes
  writing, link import, scanning, pasted text and recipe ideas.
  [RecipeLibraryDeviceTest](../android/app/src/androidTest/java/com/georgevina/souschef/RecipeLibraryDeviceTest.kt)
  used an isolated offline kitchen with 30 recipes. Searches for `cafe`
  and `creme` found an accented ingredient and title. After opening the
  last card, Back kept the last row visible without focusing the keyboard.
  At double text size, the grid used one column. Clearing **Ready to cook**
  returned to the first recipe. Reopening SQLite confirmed that only the
  intended favorite changed and pantry stock stayed intact. A separate
  tablet layout test checks switching from a popular recipe to **Almost
  there** in the adjacent panel.
- The [Android editor](../android/app/src/main/java/com/georgevina/souschef/RecipeEditor.kt)
  follows the [iOS editor](../ios/SousChef/Features/Recipes/RecipeEditorView.swift)
  for editing instructions, picking units, linking pantry items, changing
  portions and time, and confirming discard on imported drafts. Android
  also supports pasting multiple lines, typing numbers and using move
  buttons instead of dragging. Only new tag input splits on commas.
  [Compose tests](../android/app/src/testDebug/java/com/georgevina/souschef/RecipeEditorFlowTest.kt)
  exercised drag, a move button, inline validation, changing a pantry
  link, removing a unit and saving pending inputs at double text size.
  Import tests covered rotation with the discard dialog open and returning
  to the source or suggestion prompt. A [Pixel import test](../android/app/src/androidTest/java/com/georgevina/souschef/RecipeEditorDeviceTest.kt)
  restored Compose state while editing an incoming recipe. It verified
  the inbox entry stayed pending until save, then reopened the disposable
  kitchen and found exactly one edited recipe and an empty inbox.
- A [Pixel test](../android/app/src/androidTest/java/com/georgevina/souschef/KitchenFeatureDeviceTest.kt)
  edited an offline recipe in a disposable development cache and reopened
  it. A paused cook followed its step from second to first, kept its timer,
  meal and remaining checked ingredient, and dropped the removed ingredient.
  Stale saves failed after an edit and after deletion. The edited recipe
  survived local CloudKit record encoding and decoding. This check used
  no Apple service.
- A [Pixel editor test](../android/app/src/androidTest/java/com/georgevina/souschef/RecipeEditorDeviceTest.kt)
  injected touch drags on the ingredient and instruction handles, searched
  pantry stock and cleared a unit. A second SQLite connection changed the
  recipe while the editor was open. After cancelling and retrying the
  copy prompt, reopening showed both recipes, independent row IDs and
  the original meal and paused timer. The copy survived a CloudKit
  record round trip in memory. Live cross-device changes remain open.
  [Activity tests](../android/app/src/testDebug/java/com/georgevina/souschef/KitchenFlowTest.kt)
  covered deletion during editing and keeping a draft across recreation.
  Android extends the [iOS deletion guard](../ios/SousChef/UI/DeletedElsewhereGuard.swift)
  with an explicit choice to save a separate recipe. New serving and time
  entries follow iOS stepper limits. Existing larger values can be kept.
- [Recipe detail](../android/app/src/main/java/com/georgevina/souschef/RecipeDetail.kt)
  follows [the iOS detail screen](../ios/SousChef/Features/Recipes/RecipeDetailView.swift)
  with a pinned cooking action, pantry coverage, portion changes, ingredient
  status, numbered steps, notes, nutrition and source links. The image
  area shows the photo or a cutlery symbol over a gradient. On a wide
  screen the library and planner retain their chart or plan until the
  reader expands the recipe. The summary and instructions then scroll
  separately. A horizontal fold puts instructions and cooking below the
  summary. Android keeps the multiplier for recipes without stated servings.
- Compared Penne all’arrabbiata on an iPhone 17 Pro simulator and the
  Pixel in dark mode. Both show the heart, actions menu, elapsed time
  since cooking, pantry coverage, a servings control and a card with
  ingredient names and scaled quantities. Android uses a Material
  overflow button and keeps the cooking action above system navigation.
  Labels and amounts stack when the available width is too small.
  [The Pixel check](../android/README.md#isolated-recipe-detail-checks)
  cancelled deletion and verified that the recipe, linked meal and
  five pantry rows remained after reopening SQLite. The Compose tests
  check that Share opens the chooser with the original amounts, that
  chat requires an available model and that publication opens its own
  review. The iOS and Android scenes used disposable data.
- [Compose checks](../android/app/src/testDebug/java/com/georgevina/souschef/RecipeReadingTest.kt)
  cover a 320 dp phone at double text size, a 390 dp phone, a 900 dp
  tablet, expansion and a simulated horizontal fold. In large text, the
  step number stays in the header and the full recipe title scrolls with
  the instructions. Cooking options include a confirmed end action.
  The [offline Pixel test](../android/app/src/androidTest/java/com/georgevina/souschef/KitchenFeatureDeviceTest.kt)
  scaled a four-serving recipe to five. Two shopping requests left a single
  50 g shortage and 2.5 tbsp of oil. After reopening, the saved session
  kept the gathered ingredient, step and scale. Cooking used the 450 g on
  hand once. Repeating the stale request failed. This test ran without a
  visible activity.
- A separate [Pixel walkthrough](../android/app/src/androidTest/java/com/georgevina/souschef/RecipeReadingDeviceTest.kt)
  used the recipe screen at double text size. It increased portions from
  four to five, added the shortages twice, started cooking from the bottom
  of the recipe and checked off the beans. Reopening the isolated kitchen
  preserved the two shopping rows, unchanged pantry quantities, five
  portions, gathered ingredient and first step. Only the ingredient section
  shows servings, matching iOS and avoiding a conflicting original count.
  TalkBack remains unverified.
- Pantry, Recipes and Shopping use a shared layout for phone, side-by-side
  and stacked views. On a phone the chart button opens a full-screen panel
  for Pantry and Recipes. Shopping uses its existing actions menu. On a
  tablet the chart stays open beside the recipe detail. Tests cover opening
  a popular recipe, filtering from its detail, restoring an active filter
  and a simulated horizontal fold. Physical folding hardware remains untested.
- Pantry freshness and recipe popularity reproduce the fixtures in
  [PantryFilterTests](../ios/SousChefTests/PantryFilterTests.swift) and
  [MealPlannerTests](../ios/SousChefTests/MealPlannerTests.swift). The recipe
  library counts missing ingredients. Cooking still checks amounts and units.
  Tests cover local calendar boundaries across daylight saving, duplicate
  tags, same-day meal and cooking history, the expiry window, out-of-stock
  rows, category grouping and used versus discarded counts.
- On a Pixel, a disposable nectarine showed up under Tomorrow, opened its
  editor and filtered the pantry by fridge. A fruit cup used the expiring
  item. The almost-ready filter showed only the lemon bowl. Adding one
  lemon to Shopping unlocked exactly that recipe and selecting Produce
  narrowed the list. After removing the nectarine, both recipes appeared
  in the almost-ready filter. All sample rows were removed.
- [Weekly shopping](../android/app/src/main/java/com/georgevina/souschef/MealPlanner.kt)
  and its [tests](../android/app/src/test/java/com/georgevina/souschef/MealPlannerTest.kt)
  follow [WeekShoppingListTests](../ios/SousChefTests/WeekShoppingListTests.swift).
  Both screens report new and updated rows from the SQLite transaction.
  Several shortages can change one row. Checked purchases count toward
  the total and remain untouched. A converted quantity that rounds back
  to the current value counts as covered. The [layout tests](../android/app/src/testDebug/java/com/georgevina/souschef/WeekPlannerLayoutTest.kt)
  exercise a 320 dp phone with double text size and a 320 dp tall landscape
  view with enlarged text.
- [Meal editing](../android/app/src/main/java/com/georgevina/souschef/MealViews.kt)
  follows the [iOS add sheet](../ios/SousChef/Features/Plan/AddToPlanSheet.swift)
  and [planned meal actions](../ios/SousChef/Features/Plan/PlannedMealRow.swift).
  The Android calendar preserves a highlighted date through rotation. A
  320 dp activity test uses all four meal slots, changes servings and
  saves a note at double text size. A separate test cancels a date change
  and removes the linked recipe before adding a meal.
- The [local write](../android/app/src/main/java/com/georgevina/souschef/MealEdit.kt)
  checks the kitchen, original meal and linked recipe. Two moves are
  reviewed as complete schedules. Independent notes and portions merge.
  A missing recipe prevents a new plan. An existing meal that already
  lacked a recipe when opened can still be moved or marked cooked.
  [Transaction tests](../android/app/src/test/java/com/georgevina/souschef/MealEditTest.kt)
  cover repeated marks, stale deletes, a newer edit during review, and
  rescaling a paused cook without changing a pending server request.
- The [Pixel meal test](../android/app/src/androidTest/java/com/georgevina/souschef/MealEditDeviceTest.kt)
  opened a two-serving dinner and edited its time and note. A simulated
  CloudKit owner moved it to breakfast for four. Choosing the household
  schedule retained the local note. The linked pause doubled its scale
  with the timer intact. After reopening and losing an upload reply, the
  gateway saw one update to the note and timestamp. The 500 g of rice
  stayed in stock. This tests incoming changes already applied to SQLite.
  Updates still in transit use CloudKit field merging at sync time. Live
  Apple delivery and concurrent edits from an iPhone remain unverified.
- Two [Pixel workflows](../android/app/src/androidTest/java/com/georgevina/souschef/WeekPlannerDeviceTest.kt)
  used isolated preferences and databases. Searching for “creme” found
  Crème pancakes. The four-serving plan preserved the stock, a checked
  milk purchase, meal notes and a personal carrot note. Reopening showed
  the week covered in both list and grid. Marking it cooked left stock alone.
  Shopping’s At a glance test used the native CloudKit gateway with a simulated
  browser transport. It retained an owner’s separate note, updated milk to
  300 ml, created one 200 g flour entry and lost the commit reply. After
  reopening, one read resolved the pending receipt without a second write.
  Live Apple delivery remains unverified.
- The grid follows [WeekPlannerPane](../ios/SousChef/Features/Plan/WeekPlannerPane.swift).
  Android accepts drags inside the active planner. The phone adds a
  scrollable strip of recipes. Tablet tests drag across panes, move a meal
  and open its recipe. Phone tests defer the plan link during a food edit,
  restore the selected week and manage two meals in one slot. SQLite tests
  check a stale drag, a deleted source, meal identity across a restart,
  the cooking session and a CloudKit diff limited to day, slot and timestamp.
- On the Pixel, dragging an oat bowl onto Monday lunch and then moving it
  to Saturday dinner left one meal. Editing two servings to four changed the
  shortage to four cups. A cold launch from the plan link kept its note and
  showed the shortage covered. Shopping had one four-cup entry and Cook
  requested four cups. Searching and then dragging onto next week’s Sunday
  lunch created two meals in one slot. The local test rows were removed.
- Android builds Shopping List, Use Soon and Tonight’s Meal from the active
  SQLite cache in read-only mode. [WidgetTests](../ios/SousChefTests/WidgetTests.swift)
  provides reference cases for dates, amounts and open groceries. Android
  recomputes the current day from local dates at refresh time. A non-waking
  alarm targets 11 AM, 4 PM and midnight. Views refresh on edits, settings,
  app resume, clock changes, restart and kitchen selection. Tests cover
  deleting a cache, changing kitchens and reusing an existing view without
  leaving names, a photo or a stale recipe action in it.
- Android handles `souschef://` links for pantry, pantry/use-soon, shopping,
  recipes, recipe/UUID, cook, cook/use-it-up, cook/now, plan and community.
  Android also supports shopping/add and recipes/import. Only the active
  kitchen can resolve a widget recipe. Launcher actions open editors or
  filtered views. [Kitchen shortcuts](../android/README.md#kitchen-shortcuts)
  add 17 direct actions under Settings and `souschef://assistant/`.
- [iOS shortcuts](../ios/SousChef/Intents/SousChefShortcuts.swift)
  cover inventory, expiry, groceries, suggestions, recipe creation, import
  and saved recipes. Android maps fixed names to
  [OPEN_APP_FEATURE](https://developer.android.com/develop/devices/assistant/inline-inventory)
  and handles [GET_THING](https://developer.android.com/develop/devices/assistant/get-started)
  with a local search for recipes, pantry rows and open groceries.
  For a named recipe the user selects a result to cook or review
  shortages. Adding, checking off or depleting stock still requires
  confirmation. Voice-driven background edits are not implemented.
- [Routing tests](../android/app/src/test/java/com/georgevina/souschef/KitchenFeatureTest.kt)
  check the fixed inventory, variant targets, input limits and unrecognized
  links. Compose covers deferred navigation, recreation, location selection,
  private search, a mismatched kitchen, import modes and launcher rejection.
  The [installed Pixel test](../android/app/src/androidTest/java/com/georgevina/souschef/KitchenFeatureDeviceTest.kt)
  read the packaged action metadata, resolved each link, built explicit
  pin intents and checked fridge, freezer and shopping results in a
  disposable offline database. No pins were placed. Live voice delivery,
  launcher confirmation and the unlocked walkthrough remain open.
- On the Pixel, [WidgetHostTest](../android/app/src/androidTest/java/com/georgevina/souschef/WidgetHostTest.kt)
  loaded all three installed providers into Android’s native widget host
  with a disposable database. It checked compact and wide content and
  clearing the old view. The device registered four dynamic shortcuts.
  Opening Import recipe while entering a grocery preserved the draft and
  opened the importer after cancellation. Plan, shopping, pantry and cook
  links opened their destinations. Tests exercised the tap intents separately.
  The Pixel launcher was left unchanged. The host test also checks the
  header icons, a tall three-line compact meal title, two lines in a
  taller wide view, the serving count and the separate recipe action.
  Responsive variants share thumbnails only within the same update.
  Without a meal widget, a refresh skips the recipe and photo lookup.
- On a fresh Android 15 emulator, the [launcher check](../android/README.md#isolated-launcher-check)
  pinned all three widgets. Tapping Shopping and checking off Milk offline
  changed the launcher count from four to three. **Use Soon** opened the
  filtered pantry. Widening Tonight’s Meal revealed the serving count and
  **Recipe**. Tapping the body opened the plan for four portions, while
  **Recipe** opened Lemon chicken. Switching to a separate local kitchen
  replaced the shopping names with Pears and cleared the meal, link and
  expiring items. Switching back preserved the three-item list.
  After a switch, tapping where **Recipe** had been opened the empty
  kitchen’s meal plan. With all three widgets resized to one row across
  four columns, Shopping showed the count and names, Use Soon showed
  two dates and Tonight showed the missing count. The system kept the
  non-waking alarm until the last widget was removed, then canceled it.
- The emulator launcher stayed visible with the app process stopped
  across local midnight. About three minutes later a new process updated
  Spinach to Expired, Greek yogurt to Today and the meal to Spinach omelet.
  The next refresh targeted 11 AM. Its original one-hour window led to a
  change to [windowed alarms](https://developer.android.com/develop/background-work/services/alarms).
  We verified a ten-minute window for distant refreshes. Shorter leads
  keep Android’s default batching. Refreshes never wake the device. Battery
  restrictions can delay them. Overnight idle delivery is still unverified.
  Crossing midnight in both directions by changing the emulator time zone
  also updated the recipe action, servings, readiness and expiry labels.
- Android 12 and later resolve widget text colors in the launcher. With
  the process stopped, changing the emulator between dark and light themes
  preserved readable expiry dates, meal status and the fallback illustration.
  Older versions resolve text colors on publication. The Pixel launcher’s
  own placement, theme switching and background refresh remain untested.
- The browser test used two accounts in a development zone. Whether a newly
  created web-only Apple Account can join remains unverified. Keep production
  households separate from development and local fixtures.

See the [Android build instructions](../android/README.md) for reproducible checks.
