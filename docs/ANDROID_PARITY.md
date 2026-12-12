# Android feature coverage

The reference is the native iOS 1.3.2 app, build 40. Android is a separate
Kotlin and Jetpack Compose app. Its private SQLite kitchen works offline.
It has no production household sync yet. A successful browser experiment
does not give the installed app access to iCloud.

## Screen and integration audit

| iOS reference | Android implementation | Remaining work |
| --- | --- | --- |
| App, Onboarding, Settings | Native light and dark colors, bottom navigation, device-local status, debug Household entry | Welcome and setup, settings, Community tab, move Household to settings, tablet layouts, typography, large-text and screen-reader review |
| Pantry | Add, edit, delete, name and category placement rules, photos, notes, brand, barcode, sorting, location counts, search, Use soon, quick quantity changes, out-of-stock refills and monthly outcomes | Undo, barcode and label scanning, package and nutrition editing, multi-item import and insight details |
| Recipes | Adaptive grid, search, favorites, ready and tag filters, manual editor, parsed ingredient and step lines, links, scaling, nutrition, notes, photos, text sharing | Review flows for URLs, text, scans and AI, incoming Android shares, statistics and wide layouts |
| Cook | Ranked suggestions, use it up with adjustable expiry window, ingredient checklist, step navigation, screen stays awake, saved progress, stock preview and transactional deduction | Timers, alerts, resume outside Cook, companion-server cooking |
| Plan | Local calendar and editor, day and slot changes, portions, meal notes, history, weekly shortages and list reconciliation | Drag and drop, wide planner layouts, undo, deeper links and household sync |
| Shopping | Check off, edit, remove, notes, optional amounts, category editor, recipe and weekly shortages, review checked purchases before stocking | Aisle suggestions and grouping, multi-select, clear and undo, insights and suggested refills |
| Community | No native client yet | Browse, search, accounts, save and publish, profiles, social actions, moderation and updates |
| Cloud, household and server | [Development browser experiment](ANDROID_CLOUDKIT_PROBE.md) with Mac owner and Pixel guest, manual native test sync with isolated offline caches, field merges and photo transfer | Live native exchange, production authentication, background delivery, roles, share management, server connection and migration |
| Platform integrations | Android share sheet for recipe text, native date picker, camera intent and single-image picker | Physical camera and gallery verification, notifications, widgets, shortcuts, app links, voice actions, background refresh and timer controls |

## Evidence and boundaries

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
- Android still combines matching in-stock lots with identical name, unit,
  location and expiry during stocking. iOS creates a fresh lot when it
  cannot refill an empty one. The pantry uses an overflow menu for quick
  adjustments and an explicit Use soon filter.
- The browser test used two accounts in a development zone. Whether a newly
  created web-only Apple Account can join remains unverified. Keep production
  households separate from development and local fixtures.

See the [Android build instructions](../android/README.md) for reproducible checks.
