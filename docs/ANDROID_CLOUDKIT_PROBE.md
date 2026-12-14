# Android CloudKit household experiment

**Browser sharing, December 12, 2026.** Chrome on a Pixel 9 Pro XL running
Android 16 joined a private CloudKit development share owned by a different
Apple Account on a Mac. Both sides read and wrote the same shopping item.
The owner then removed the guest and the Pixel lost access.

The Android app uses local SQLite. This browser test required manual
refresh. The guest's previous iCloud activation history was uncertain, so
a newly created web-only account still needs a separate test.

The [probe](../scripts/cloudkit-probe/index.html) uses Apple's CloudKit JS
directly. It runs separately from the app and has no kitchen server, community
account, or migration step. It only targets the development environment.
An invitation joins the test Apple Account to the owner's share. In the original
browser-only mode, the only kitchen write is creation of a new test shopping item in that share.

## Direct Chrome connection

**Implementation status.** Settings → Household → Connect with iCloud opens
a Chrome Custom Tab only after site verification. The two hosts below are
proposed deployment targets. Neither site has been provisioned as part of
this change. Release builds disable this connection by default.

| Build | Required origin | Package | CloudKit zone |
| --- | --- | --- | --- |
| Debug | `https://icloud-dev.souschefkitchen.app` | `com.georgevina.souschef.debug` | Development `SousChefAndroidTest` with pantry marker |
| Opt-in release | `https://icloud.souschefkitchen.app` | `com.georgevina.souschef` | Production `Kitchen` |

An owner can open a private kitchen or [create one](#creating-a-personal-kitchen).
A member can [open a private invitation](#opening-an-invitation) in
Android or paste it in Chrome, check it, then explicitly accept or open
the already joined kitchen. Returning members sync the previously selected
zone. Sync runs in the foreground. An account change switches to local
storage and retains the previous offline kitchen. A confirmed shared-zone
removal discards that shared cache, including unsent changes. Network
failures leave the kitchen available offline. Local-only items stay in a
separate database. Connecting alone never imports them.

The app uses [Chrome's verified messaging channel](https://developer.chrome.com/docs/android/post-message-twa).
It pins the source and target origin and checks the protocol, environment,
zone, account and owner. Chrome opens the channel only after the site
verifies the app. It hands the page a port in an empty message from
`android-app://<site host>`. The app start message then arrives on that
port. The page takes only one port and closes it after a malformed or
missing start message. Native messages contain kitchen data, member labels and
opaque identifiers. The Apple session and signed asset URLs stay in Chrome.
Remembering the Apple session is opt-in. The foreground page and the
Android app exchange numbered fragments of up to 32,768 base64 characters.
Each nonfinal fragment waits for a receipt. Each JSON message is limited
to 8 MiB. Asset transfers retain the 1,500,000 byte per-photo limit.
The browser contacts Apple directly. This path needs no loopback port,
workstation or personal kitchen server.

### Checking a connected kitchen

Tap the header refresh button or pull down on Pantry, Recipes or Shopping
to review the selected household. Only **Sync with iCloud** starts the
verified browser connection. The same confirmation time is visible in
Household and Sync and Storage. A missing reply takes priority over the
pending count, even when an undo leaves no differences. Pending purchases, amounts and
recipe changes take priority over the shortcut, in that order.

When a download leaves a decision in SQLite, Android reloads the selected
kitchen and reports the type of review on the verified channel. Chrome
shows **Sync paused**. The page accepts this result only for ordinary sync
after a complete read. An interrupted download or a failed final request
still shows a failure. On the phone, **Review now** opens **Sync and Storage**.
**Later** leaves the decision pending. Review and sync are separate actions.

After success, a pause, cancellation or failure, a paired page offers
**Return to Sous Chef**. The [Chrome intent](https://developer.chrome.com/docs/android/intents)
uses the same package as the site's Digital Asset Links entry. The return
handler is enabled only on builds with the Chrome connection. The link
opens `souschef://household/return` with no account, invitation, kitchen
or result. The app ignores any data added to the link. Closing the tab
also returns to the app.

A paired page can send `sc1:closed` during a transfer on `pagehide`.
**Cancel sync** on the phone also sends this signal to the page.
It carries no result or identity. It ends the current exchange and wakes
a waiting reader, including one waiting for a fragment acknowledgement.
A hidden tab alone does nothing, since Apple sign-in may temporarily
cover Chrome. If the browser exits without delivering a signal, the
timeout and manual cancellation still work.

The page checks the connection again before submitting a record batch
or leaving a household. A write already sent to Apple may succeed after
cancellation. Android keeps its outstanding receipt in SQLite, ignores
late messages from that session and checks the next complete snapshot
before sending anything again. A close signal never authorizes a second
invitation acceptance, household removal or a switch of kitchens.

SQLite schema 17 adds a single confirmation timestamp in each kitchen
database. Only a successful household exchange or completed personal
restore records the phone’s time, in the same transaction that retires
the final sync groups. Older caches show an unknown time until then.
Page receipts still advance independently. Partial transfers, a rejected
account, and a restore deferred for unsent changes leave the time alone.
This is a local record of success, never a server change token or a claim
that other devices have no newer edits.

### Opening an invitation

The Android share target accepts the branded HTTPS link, Apple’s
`www.icloud.com/share/` link or the iOS invitation message ending in one
of those links. The branded Android App Link filter covers only
`https://souschefkitchen.app/join` and the trailing-slash form. The code
comes from the URL fragment and must be 8–128 ASCII letters, digits,
underscores or hyphens. Ambiguous links and malformed invitation codes are refused
before it can reach the recipe inbox. A pending invitation lives in memory
through rotation. Cancelling discards it. The sender’s message never names
the kitchen in the review.

A site verification failure, unavailable Chrome, interrupted channel or
timeout before the first reply returns to the invitation with **Try again**.
Retry requires a tap. The code stays in memory only. The first browser
reply clears the retry option before validation or sending the code.
Even a lost acknowledgement or a browser error named `TIMEOUT` cannot
trigger a replay. After an interruption at that point, reopen the link
and check membership before accepting again.

The app opens the same fixed Chrome origin as a normal connection.
The public launch message contains only protocol, environment and mode.
After Apple sign-in the page requests the invitation on the verified port.
Android checks the environment, zone and account before returning the code.
The app then requires a fresh shared connection for that account.
The browser resolves the invitation and shows the share’s title as plain
text when available. A generic title covers missing names. Owner links
are refused. The browser checks the owner, title and signed-in account
again before acceptance. **I already joined** skips acceptance.

After an interrupted or incomplete acceptance reply, the browser
keeps the reviewed choice in memory. It hides the acceptance button
and offers **Check access and sync**. This works for both native
invitations and links pasted into the page. The check and **I already
joined** both resolve the invitation again, compare the owner and title,
and ask the shared database for that exact zone. The browser checks
the account before and after the lookup. A missing, deleted, mismatched
or unconfirmed zone cannot start a sync. Each subsequent check requires
a tap. None of these checks calls `acceptShares`.

If the phone loses contact after sending the invitation but before
receiving the shared kitchen details, Android keeps its local selection
and explains how to reopen the link to check membership. No invitation
code goes into the recovery message or the local database.

**Start fresh with theirs** is selected by default. **Bring my kitchen
along** requests a review of local items after opening the shared kitchen.
Neither option copies anything automatically. A previous membership stays
in place when returning to local storage. Reopening a known household can
send its own existing offline changes. A different household cannot
receive those changes.

The branded domain needs its own Android association for direct taps.
Merge the `delegate_permission/common.handle_all_urls` relation for the
release package and its app signing certificate into
`https://souschefkitchen.app/.well-known/assetlinks.json`. Preserve
existing associations. The isolated Chrome hosts use the separate
`common.use_as_origin` relation described below. Neither the branded
domain nor the Chrome hosts were changed here. On the Pixel the installed
debug filter resolved both paths in a package-scoped query, but the
domain was unverified. The branded association URL returned HTTP 404
on December 13, 2026. Neither proposed Chrome hostname resolved from
the test Mac. Use Share to test delivery without changing Android link
preferences. The Chrome host must still verify before connection.

Browser tests exercised both choices, cancellation, reopening, an owner’s
own link, a changed owner and a changed title using intercepted responses
with Apple’s SDK. Device tests used a simulated tab for invitation handoff,
photo transfer, an offline grocery edit and interrupted sync recovery.
Live link handling and acceptance through the hosted flow remain unverified.

### Creating a personal kitchen

Start in the **Local kitchen** view of **Settings → Household**. Choose
**Create test kitchen** in debug or **Create iCloud kitchen** in an enabled
release. Confirm in Chrome after signing in as the owner. **Connect with
iCloud** remains the way to open an existing kitchen.

1. The phone checks its cache for that account and zone. An empty database
   from a failed first connection is safe to retry. A saved kitchen,
   offline edit or pending receipt blocks setup.
2. Chrome looks up the fixed private zone. Only a single matching
   `ZONE_NOT_FOUND` allows creation. Account changes, deleted zones,
   ambiguous replies and existing zones stop setup. Chrome checks the
   account again before each write.
3. Production starts empty. Debug adds one pantry marker only after a
   successful zone creation and an empty first read. The phone verifies
   the snapshot before switching kitchens. This session cannot upload
   user records or photos, invite anyone or edit a share.
4. Review local items on the phone. **Keep separate** leaves both copies
   unchanged. **Copy to iCloud** stages the batch locally. The next manual
   sync makes those copies visible to anyone sharing the kitchen. Reopen
   **Review local kitchen** to copy later or continue a larger batch.

After an interruption, try **Connect with iCloud** before starting over.
An unmarked development zone needs inspection by its owner. Setup will
never add the marker to an existing zone.

Chromium ran the Apple SDK against intercepted responses for both sites.
It checked the zone creation request, the development marker, existing and
deleted zones, an account change and a concurrent item appearing before
the marker write. Pixel tests used a simulated tab and isolated databases
to check setup, restart, offline edits and copying linked records with a
photo after an interrupted sync. Live creation still needs the verified
site and a disposable account with no Android test zone.

### Removing a personal kitchen

**Settings → Household → Remove kitchen from iCloud** is for an already
connected owner. Debug labels it **Remove test kitchen from iCloud**.
It is separate from leaving as a member and from stopping sharing.
Everyone sharing the kitchen loses access if removal succeeds. The
verified Chrome connection requires confirmation in the app and a
separate acknowledgement and removal action after Apple sign-in.

- Pending edits or uncertain uploads must sync first. Android checks the
  complete current snapshot against the saved records and change tags.
  It checks that referenced photos are available and readable.
- The phone marks the selected database as an offline copy before it
  requests removal. A restart reads that marker even if the selection
  file still points to iCloud. A new connection to the same owner and
  zone gets a different database. Existing installations keep their
  original database names until a copy is detached.
- Chrome checks the current account and checks for changes since the
  snapshot. New changes stop the request. The last read and deletion
  are separate requests, so a concurrent edit can still race removal.
  Chrome sends one [zone deletion](https://developer.apple.com/documentation/cloudkitjs/cloudkit.database/deleterecordzones)
  for the fixed private zone. Debug requires the test marker and targets
  only `SousChefAndroidTest`. Production targets only `Kitchen`. Android
  leaves the legacy SwiftData mirroring zone untouched.
- Confirmation requires a matching deletion receipt and a separate
  lookup showing that the same zone is missing. An ordinary owner sync
  also checks a scoped missing-zone error with a separate lookup before
  detaching. Ambiguous errors, other accounts and missing photos cannot
  confirm removal. A lost reply after a request leaves the copy offline.
  Reconnect from the local kitchen to check the cloud state. Deletion
  never retries automatically.
- **Switch to local kitchen** opens the original on-device kitchen.
  **Offline kitchens** lists retained copies by date on that phone.
  These copies remain editable without signing in. Their edits stay in
  the selected copy. They do not join a later sync automatically.

Automated tests use intercepted Apple responses. They cover the exact
delete operation, new edits, changed accounts, invalid receipts, missing
zones, a failed local save and repeated requests. The Pixel fixture uses
a temporary selection file and generated database names. Live owner
removal, production access and Apple device behavior after removal have
not been tested. Use only a newly created, disposable development kitchen
for any future live test.

### Restoring a saved kitchen

From **Settings → Household → Offline kitchens**, open the saved copy.
Use **Open existing kitchen** for a read-only check in Chrome. To start a
new kitchen, choose **Create test kitchen** in debug or **Create iCloud
kitchen** in an enabled release. The [setup checks](#creating-a-personal-kitchen)
still apply. Both paths require the verified site.

1. Sign in with the Apple Account that owned the saved copy. Android
   checks the account, environment and private zone against the saved
   database name before requesting a snapshot or creating anything.
   A wrong account leaves the saved kitchen open.
2. Check **Restore missing items?** in Sous Chef. **Review items** shows
   the current batch. **Keep separate** opens the destination without
   importing. If that destination still has pending edits or an uncertain
   upload, sync them first.
3. **Restore items** queues the reviewed rows in the destination database.
   The offline copy stays intact. Sync separately to send the changes to
   iCloud, including anyone sharing the current kitchen.
4. From the current owner kitchen, **Household → Offline kitchens →
   Review copy** reopens the review for that account. Repeat after each
   sync for larger batches. Members and other owners cannot import a
   different account’s saved copies through this control.

Restoration retains original record IDs. Rows already present with the
same ID keep the destination version. Edits to those rows in the saved
copy remain there. Planned meals and groceries use the existing recipe
ID where available. Different IDs for matching open groceries follow the
same [combining rules](#bringing-a-local-kitchen-along) as local imports.
The phone checks the selected copy and batch again at confirmation.
Receipts prevent the same batch from restoring items again after a
later deletion. The development marker stays out of the import.

Compose tests cover wrong accounts, new and existing kitchens, pending
changes, rotation, declining and reopening. Chromium intercepted Apple
responses for both sites and checked that the read-only path rejected
writes and photo uploads. A Pixel fixture restored a recipe, its planned
meal and a pantry item with a shared photo. It kept the current pantry
quantity, skipped the old test marker, and confirmed exactly one photo
upload and one record batch after a lost reply and database reopen.
The fixture used isolated databases and simulated cloud responses.
Live owner recovery still requires verification.

### People in a household

Android requests participant details with the kitchen snapshot. The
browser looks them up after the final page. In development the correct pantry
marker must also be present. The browser fetches only the zone-wide
share from the selected private or shared database and rechecks the
signed-in account. It uses the [share participants](https://developer.apple.com/documentation/cloudkitjs/cloudkit.share)
when available. A failed share lookup alone cannot remove the local cache.
A wrong account or zone stops the transfer.

The page returns display names, role, invitation status and a current-user
flag. It includes an available pending invitation address only for the
owner. Other participant IDs, share links and change tags stay in Chrome.
Android sorts the list by role, status and name. It holds these display
values in memory across device rotation and offline edits, clears them
when another exchange begins and never saves them to SQLite or preferences.
A restarted app needs another sync to show people. No permission or access
decision uses the labels.

Mobile Chromium tests pass simulated shares through the Apple SDK for
USB, development and production site fixtures. The Pixel received
fictional people through the simulated tab. A separate device test
expanded and collapsed a six-person list and checked that the guest
view omitted the pending address. Verify which participant names and
pending invitations the live Apple service exposes to each role before
enabling production. Owner actions use a separate browser session.

### Managing a household

**Settings → Household → Manage household** appears for the owner of an
already connected kitchen when the verified Chrome connection is enabled.
This path needs the hosted site. It is unavailable through the USB probe.
The app requests a review from the signed-in owner in Chrome and checks
the account, environment, private zone and action again at confirmation.
This action leaves pending kitchen edits in place. The development
browser checks the test marker before using the share.

- Invite by entering a single Apple Account email or phone number. Where
  [Chrome’s contact picker](https://developer.chrome.com/docs/capabilities/web-apis/contact-picker)
  is available, the owner can pick one contact and choose one of its
  addresses. The other choices stay in the page. The recipient is reviewed
  before submitting a private read/write invitation. No message is sent
  automatically. Sharing the branded link through the share sheet or
  copying it requires a separate tap. The delivery buttons expire after
  two minutes or when the page closes.
- **Resend** prepares the current private link for a pending invitation.
  **Cancel invitation** or **Remove member** targets the reviewed person.
  Ambiguous entries have no individual controls. Removing the last person
  or choosing **Stop sharing** targets only the zone share. The owner
  keeps the kitchen. Pending groceries and other offline edits stay local.
- The browser compares the current share and participants against the
  review. It refuses changed invitations, unexpected owners, public
  access or unsupported roles. Existing share writes carry the change
  tag. After a write the browser reads back the participant list. A
  missing acknowledgment requires a new sync and review before retrying.
  No access change is queued for automatic replay.

This is an experimental implementation. The [CloudKit record and participant dictionaries](https://developer.apple.com/library/archive/documentation/DataManagement/Conceptual/CloudKitWebServicesReference/Types.html)
describe share fields. They do not establish that the live service
accepts a zone-wide share create or participant update through CloudKit
JS. Chromium tests run the SDK with intercepted account, database,
contact and delivery calls. They verify the exact request, private
permission, preserved member permissions, link handling and readback.
The Pixel exercise uses a fictional owner, pending invitation and
simulated tab. No live invitation, membership change or message was sent.

Before enabling production, use disposable accounts in the verified
development site. Check the first invitation in a marked unshared zone,
link acceptance on a second account, resend before acceptance, retention
of existing participants and their permissions, cancellation, individual
removal and stopping sharing. Confirm access changes from the other
account and verify the owner’s pantry and recipes are unchanged.

### Bringing a local kitchen along

The browser handles the invitation. When the member chooses to bring
local data along, Android offers a separate review. Older connections
without a choice offer that review when first opening a new member cache. **Start fresh
with theirs** or Back dismisses it. This leaves membership in place.
**Settings → Household → Bring my kitchen along** reopens the review for
the active member. A pending change or an uncertain write must sync first.

**Copy to household** queues the reviewed batch on the phone. The next
sync sends it to all members. The original device kitchen stays intact.
Recipes, pantry items, shopping, planned meals and
pantry history can include notes, photos, nutrition, source links, favorites
and cooking dates. Account credentials, Community update links, active
cooking sessions, undo history and unreviewed recipe shares stay separate.
Use disposable local data when testing with a development share.

- Recipes copy first. New IDs are specific to the destination so links
  continue to work across batches. Matching unchecked groceries by name
  and unit keep the household row, larger amount and existing filled notes
  and category. Checked items and individual pantry lots remain separate.
- Review covers up to 180 source entries, 7 MB of estimated operation data
  and 22 MB of distinct photos. Sync the batch, then open the review again
  for remaining items. There is no automatic background transfer.
- Receipts commit with the data in the member cache. Repeating a copy skips
  prior entries, including later local edits and items removed by members.
  This is a one-time copy per item. Leaving or losing access discards the
  cache and its receipts. If you later rejoin, review the list carefully.
  A previously deleted item can be copied again after the cache is gone.

### Previewing a personal iCloud kitchen

After joining, a member can select **Settings → Household → Preview my
iCloud kitchen**. This uses a new verified Chrome session. Sign in as the
member and tap **Preview my iCloud kitchen** in Chrome. Review the current
batch in Android before deciding to copy. If there are more entries, sync
the shared kitchen, then request a new preview for the next batch.

- The phone derives the private zone from the active member’s account,
  environment and zone name. Android and the browser both enforce the
  `personal` session mode. Only identity, private changes and photo reads
  are allowed. The preview excludes the participant list and the Android
  test marker. The development zone still requires the marker.
- The source is a snapshot of saved iCloud data. The browser closes its
  connection before the copy is confirmed. Pending edits on other devices
  or in a personal offline cache are excluded. Cancelling the preview or
  terminating the app before confirmation discards the in-memory snapshot.
  The app keeps the member kitchen selected. A different Apple Account
  triggers the usual switch to local storage.
- Confirmation rechecks the member kitchen and queues one reviewed batch
  in the same transaction as the receipts. The next normal **Sync with
  iCloud** sends the copies. Local and personal sources have distinct
  identifiers, so importing similar content from both can create duplicates.
  The usual rule for combining open groceries still applies.

The browser tests use the Apple SDK and intercepted endpoints. The Pixel
test uses a simulated CloudKit transport and real SQLite. Before relying on
this with live data, verify on the development site with two disposable
accounts and marked test zones. Cancel a preview and check both originals.
Then copy, sync and verify the member’s photo, meal link and grocery from
the owner’s device. Confirm the original personal records and change tags
are unchanged, and that another preview skips copied entries.

### Leaving a household

**Switch to local kitchen** keeps the offline copy and membership. In a
build configured for the verified Chrome connection, **Leave household**
is a separate member-only action. Finish any active cooking or recipe
review and sync outstanding edits first. The app also checks for an
unconfirmed upload, even when reverting an edit made the pending count zero.
Confirm in Sous Chef, sign in to the same Apple Account and confirm in Chrome.
A successful leave removes this phone’s shared copy, refreshes widgets and
alerts, and selects the separate local kitchen before any further requests.

For existing members, Chrome offers **Reopen my personal iCloud kitchen**
by default during leave and sync. A verified leave receipt or confirmed
removal during sync allows the app to request a second exchange. Both
sides must agree to reopen. The same verified port keeps its frame order,
but the app closes the shared session and checks the identity again before
reading the member’s private zone. This read-only session permits identity,
zone and photo reads. It cannot invite anyone, copy shared records or send
edits. A clean personal cache refreshes after photo validation. Pending
changes and uncertain writes wait for an explicit sync. Declining, losing
the connection, switching accounts or finding no personal zone leaves the
local kitchen selected. The USB test connection also returns to local.

The browser accepts the leave operation only in a dedicated session for an
existing guest. It rechecks the signed-in identity, verifies the development
marker when applicable and reads the current change tag for
`cloudkit.zoneshare`. It issues one tagged delete for that share in the
participant’s shared database, following [Apple’s guidance for leaving a share](https://developer.apple.com/documentation/cloudkit/ckshare).
Normal sync and the USB test page cannot issue this command. A lost or
mismatched receipt keeps the cache. Sync again to check membership before
retrying. A rejected write keeps the pending edits.

When a returning member’s zone read reports a missing kitchen or denied
access, Chrome checks the caller and looks up the exact shared zone again.
Only a single matching zone error confirming absence or loss of permission
can end membership. After another identity check Chrome returns a receipt
containing the account, owner and zone. Android checks the receipt against
the selected household and asks for the caller again before clearing that
cache. This also applies to the USB test. A generic error from an older
page, a failed lookup or a mismatched receipt leaves pending edits intact.
If the account changes, Android hides the previous kitchen and opens local
storage. It never copies the former member’s records into another kitchen.

Mobile Chromium tests intercepted Apple requests for both site configurations
and verified the exact share operation and absence of private writes.
Fixtures cover opting out, voluntary departure, removal, an account change
between sessions and a missing private zone. Instrumented Pixel tests use
simulated responses and disposable databases.
The hosted site, real participant departure and Apple’s response format
still need a live development check with a disposable invitation.

### Preparing a site

1. Use separate dedicated HTTPS hosts. Restrict a separate CloudKit web
   API token for each environment to the exact origin above. The localhost
   token is only for the USB test. The web API token is public client
   configuration. Never supply a server key, password or user session.
2. Set `CLOUDKIT_WEB_API_TOKEN` and `ANDROID_SIGNING_SHA256` in the build
   environment. The fingerprint is the colon-separated SHA-256 of the
   installed APK signing certificate. For Play distribution use the app
   signing certificate. Generate a new directory outside this repository
   with `node scripts/cloudkit-bridge/build.mjs development /path/to/new-site`.
   The generator accepts `production` for a separate production build.
   It prepares files only. Keep generated settings out of source control.
3. Serve the files at the root of the matching host. The generator writes
   the same response headers to `_headers` and `vercel.json`. The
   development host is its own Vercel project, `souschef-icloud-dev`,
   separate from the marketing site. Deploy the generated directory with
   `vercel deploy --prod` from inside it. DNS stays on Cloudflare as a
   DNS-only CNAME. Apply the response
   headers, preserve JavaScript module MIME types and serve
   `/.well-known/assetlinks.json` directly as JSON without redirects.
   Check that only the intended package and certificate have the
   `delegate_permission/common.use_as_origin` relationship. Keep this
   origin isolated from other apps, analytics and service workers.
4. On the debug Pixel use the development zone only. Verify the Apple
   popup, owner and invited-member reads, offline edit, resume, photo
   transfer, account change and removal against disposable records.
   Verify revocation from a second account. Keep production disabled
   until live development verification and signing checks are complete.
   The opt-in build flag is `-PsousChefCloudKit=true`.

### Verification boundaries

On the Pixel, a disposable build opened a local page in a real Chrome
Custom Tab. After **Cancel**, tapping **Return to Sous Chef** brought
the same running activity and task back to the foreground. The page
simulated channel setup and blocked external requests. This checked the
return gesture independently of site verification and Apple sign-in.

Mobile Chromium tests build both site variants with synthetic settings,
load Apple's CloudKit JS SDK and intercept account, invitation, photo and
database requests. They exercise the browser end of the channel with a
simulated phone. The [Pixel invitation check](../android/README.md#isolated-invitation-check)
used Chrome’s verification service with the unresolved development host.
The phone kept the local kitchen and offered another review without
sending the code. The retry used a simulated gateway.
A separate instrumented test on the Pixel used a simulated tab and a
fresh random SQLite household. It transferred a generated recipe photo,
reopened offline, added a purchase, lost the write receipt and retried
without a duplicate. The test removes its own database at the end.
Run `./gradlew :app:connectedDebugAndroidTest` from `android/` with a
dedicated test device. These tests leave successful Digital Asset Links
verification, real Chrome port delivery and live hosted sign-in unverified.
The [paired Pixel test](#paired-pixel-and-browser-check) also runs both
sides together over a loopback relay. The previous Mac-backed and
browser-only results are separate.

## Native Pixel and signed Mac owner test

**Live result, December 12, 2026.** The native Pixel app exchanged real
development CloudKit records through a temporary test adapter on the Mac.
The Mac used the owner’s current Apple Account. The app never received a
password, web token or Apple session. The adapter is separate from the
standard CloudKit JS sign-in flow below.

1. A development-signed iOS test host running on the Mac read only the
   private development zone `SousChefAndroidTest`. It verified the pantry
   marker and required a complete snapshot. The normal `Kitchen` zone was
   outside the test.
2. The app’s **Connect test household** action opened a one-use local HTTPS
   page over a wireless ADB reverse tunnel. That page ran the repository’s
   `nativeSync` with the Mac test adapter in place of Apple's JavaScript
   database client. The adapter used a pseudonymous account identifier and
   supplied the real asset bytes in memory. The Pixel displayed the pantry
   marker, a checked shopping item and a recipe with its photo.
3. With the server stopped and forwarding removed, the Pixel added one
   grocery in Shopping. Closing and reopening the app preserved the row
   and one pending edit. The device stayed online throughout.
4. The next manual exchange sent one create. The adapter restricted writes
   to that one named test shopping item, used an atomic CloudKit save and
   returned the saved record. The Pixel reported zero pending changes.
   A separate Mac read found exactly one unchecked test item.
5. The Mac checked off that record and added a note. A fresh Mac read
   verified both fields. On the next transfer Android showed the item
   checked and displayed the note. The Mac removed only that new record.
   The next snapshot returned the original three kitchen records. The
   native list reflected the deletion. The Pixel switched back to its
   original local kitchen. The server and forwarding were stopped.

This verifies Android storage, offline queuing, the browser handoff,
photo transfer to Android and a two-way development record exchange.
It leaves the native app’s direct CloudKit JS account flow, guest access
through that path, live asset upload, production and background delivery
unverified. The Mac adapter was a temporary test tool. It is absent from
the Android app and the static probe server.

## Native debug sync over USB

The debug app can use a separate local copy of the development zone
`SousChefAndroidTest`. Only the Android test zone is eligible. The existing
local kitchen stays in its original database. This is a manual foreground
test, with a new browser sign-in for each exchange. It is unavailable in
release builds.

1. Prepare the separate test zone and marker as described below. Start
   the trusted HTTPS workstation server and USB forwarding in step 4 of
   the live test. Only use a workstation you control.
2. In the debug app open **Settings → Household → Connect test household**. Use only
   the page just opened by the app. The sign-in window belongs to Apple.
   The app waits up to four minutes for the first browser response.
3. Enter the development API token in the local page and sign in. For a
   guest, verify the invitation and accept it or reopen a joined household.
   For an owner, choose **Sync my private Android test kitchen**.
4. Return to the app after the browser confirms the transfer. Test records
   appear in the ordinary native tabs. Leave the pantry marker in place.
   Check off a test purchase, close and reopen the app and verify the
   pending count. **Settings → Household → Sync test household** sends pending changes.
   A returning guest can check the saved zone without the invitation.
5. Choose **Switch to local kitchen** to return to the untouched local
   database. This keeps the test cache and any unsent changes for the
   next verified connection. Removal confirmed by a missing shared zone
   discards the associated test cache and switches back to the local kitchen.
   A different Apple Account hides the previous cache and preserves its
   offline edits for the original account. A network failure preserves the
   cache. Close the test tab and remove
   forwarding as in the live test.

Chrome and CloudKit JS keep the account session. The app opens an IPv4
loopback listener on a random port for one exchange. The channel checks the
workstation origin, host, per-session path and message order. The URL
fragment is removed on page load. The workstation serves static files.
Apple credentials, web API tokens and photo URLs are excluded from the
native messages. Test records and opaque account and owner IDs pass between
Chrome and the Android app locally.

The native engine checks all pages before applying a zone snapshot. It
derives pending changes from a per-household SQLite baseline, sends changed
fields with record change tags and journals an attempted atomic write.

The browser checks the Apple Account before each page and after reading
the records, assets and optional roster. Each request must start with the
previous page’s continuation token. The first page starts without one.
Missing or repeated tokens on unfinished pages stop the read. These checks
apply to the initial snapshot and the retry after a conflict. Photo reads
check the caller before and after loading the image. Staging and committing
each verify the caller, and a successful write checks the caller again
before returning the receipt.

A detected account switch or contradictory write result ends the transfer
and discards the browser’s staged photos and asset URLs. Reconnect with the
original account in a new session. If a record was already submitted, Android
retains the journal. A failed check after submission cannot establish that
the changes were rejected. A response containing saved records and errors,
unknown failures mixed with a conflict, or duplicate receipt IDs also leaves
the journal intact. The phone checks every operation before accepting a
per-record rejection for the whole batch.

After a lost receipt, compare the journal for that one page with the
complete household snapshot. A changed row or deletion still at its
original tagged version proves the batch did not apply. Android then
recalculates pending changes against the latest household records. This
depends on [atomic zone writes](https://developer.apple.com/library/archive/documentation/DataManagement/Conceptual/CloudKitWebServicesReference/ModifyRecords.html)
and [record change tags](https://developer.apple.com/documentation/cloudkit/ckrecord/recordchangetag).
When another row changed, a missing creation, an unchanged guard or
matching content under a newer tag cannot establish rejection. If the
result is still uncertain, keep the journal and pause the upload unless
each change can be verified as part of a completed cook or qualifies
for amount or recipe review.

One upload can contain both kinds of update. Android validates the food
and recipe groups inside the same SQLite transaction. Either group can
reject the entire upload. If both need decisions, Android reports the
amount review to Chrome first. Sync and Storage shows the recipe choices
after the last amount. No choice triggers another iCloud request.

For amount review, every food update must change only quantity or unit on
an existing food with a new household tag. The original tag must match
the submitted tag. Check the ID, type, creation time and name against
the saved, sent, local and household versions. A missing row, unrelated
field in the food update or duplicate cleanup leaves the entire journal intact.

For an eligible page, merge independent fields and preserve both current
measurements. Save the formatted last upload as local `attemptedAmount`
metadata in the baseline for each difference. Replace the page journal
with those reviews in one SQLite transaction. Once decided, clear that
metadata. A `chosen:` entry protects a local choice until sync. If the
household measurement changes again, compare the two amounts again
before sending anything, even when the units match. This avoids applying
a deduction twice.

On a recipe update, Android compares `ingredientsJSON` and `stepsJSON`
by stable row ID against the last household snapshot. Each ingredient
stays together with its quantity, unit and pantry link. When only one
side changes the order of the surviving rows, its order applies. The
other device’s independent line edits follow their IDs.

If the same line changed differently, an edit competes with a removal,
IDs are ambiguous or the resulting lists have incompatible order,
Android holds the affected sections for review. A `recipe:` entry in
`sync_groups` identifies the recipe and section. The household data
stays in `cloud_base` and the device version stays in `recipes`. Other
fields keep the normal merge rules. The next upload waits for review.
A decision checks the active kitchen, both versions and their tag under
one SQLite transaction. Saving both uses new recipe and row IDs for the
copy. The original keeps its linked meals and paused cooking session.
These decisions apply to Android’s iCloud path. The iOS client still
merges each encoded list as one field.

For recipe review after a lost reply, each recipe update must change
at least one list of an existing recipe. Only the lists and `updatedAt` may
have changed in the upload. Check the ID, type, creation time, title
and tags as for amount review. If two current lists differ and that
section was submitted, hold it even if a cook has since undone the edit.
Save only the disputed submitted lists in local `attemptedRecipe` metadata.
An empty list uses JSON null. Preserve independent changes and replace
the journal with the review in one transaction. Remove the metadata at
confirmation or when both lists match. It never goes to CloudKit.

After an interrupted cook, Android checks the local links recorded when
the recipe used stock. An existing recipe or planned meal can leave the
journal if only its completion time and update time were sent, the same
completion is visible in the household, its identity is intact and the
record tag advanced. It keeps the submitted version as the merge base
for later independent edits. An exhausted lot must still be absent on
both sides. A new recipe, meal, open grocery or used-up outcome must
match the saved upload on both sides. These checks do not establish the
amount remaining. A disputed measurement still requires review.

The cook checks, measurement and recipe reviews and journal cleanup
share one transaction. Missing recipes, unrelated creations, unverified
deletions, unsupported updates and recipe receipts that would push a
cached row over 1,800,000 bytes keep the original journal and pause sync.

On a shopping update the app combines duplicate open rows using the same
name, unit, oldest identity, largest quantity and first filled metadata
rules as iOS. Checked items stay separate.

On a pantry or shopping edit, compare quantity and unit together. When
both devices changed that pair differently and a unit changed, preserve
the local pair in `food` and the household pair in `cloud_base`. An
`amount:` action in the existing `sync_groups` journal identifies each
decision. Independent fields merge normally. Commit that snapshot before
reporting the pause and send no further pages until review. Preserve a
pending grocery cleanup for the next attempt, including after a lost
reply. No new CloudKit fields or SQLite migration are required.

The decision checks the kitchen, current food, household record and
outstanding receipt before saving. Accepting the household amount replaces
only the quantity, unit and optional-quantity flag. Keeping the local
amount leaves its difference queued for a fresh tagged upload. Both paths
retain the normal merge for independent updates. Matching changes need no
review. Existing rules for same-unit changes and a cook that consumed a
replaced lot still apply.

A duplicate merge that requires an upload stays provisional. SQLite
keeps each entry until the household confirms the atomic page. A deletion
and its surviving entry share a batch. Even a surviving entry with no
changed fields receives a tagged timestamp update if the batch deletes a
household row. That prevents a concurrent check-off or rename from being
ignored. The first read into an empty cache and a personal restore still
preserve pre-existing duplicates. A smaller local request already covered
by a remote entry can be combined without writing to the household.

A rejected merge leaves the original requests available for a fresh
comparison. The existing `sync_groups` table retains the related IDs for
another attempt, including after process restart. For an uncertain write,
the keeper’s `cloud_attempt` entry includes its original fields and a
version hash for each other grocery in that merge. This metadata stays
in the phone’s journal. Recovery applies a confirmed merge in the same
transaction as its receipt, preserves later edits and removes only
unchanged duplicates. Ordinary receipts from earlier builds still decode.
No schema migration or CloudKit record change is required for the journal.

A queued purchase links the original grocery and the pantry item. After
recovering an interrupted write, Android checks for changes to the
grocery before adopting its latest tag for a deletion. A change to the
shopping fields pauses the upload. The new version goes into `cloud_base`
and a `review:edited:` marker in `sync_groups` preserves the pair. A tag
change alone does not force a decision. The review checks the kitchen,
the local stock and the saved grocery version again at confirmation.

Keeping the request restores the household row on the phone. Removing
it keeps the pantry update and the tagged grocery deletion
in one batch. A later change triggers a new comparison. If the grocery
disappears, Android checks for a competing purchase instead. When all
the linked stock has already been used, Android retains a changed request
without asking the user to review stock that no longer exists. An older
queue with no purchase link cannot distinguish checkout from an ordinary
deletion.

Cooking records the affected pantry IDs in the same SQLite transaction
as the meal, shopping changes and dated outcomes. Empty lots disappear
offline. For a matching ID, creation time, normalized name and unit, the
next snapshot keeps any increase over the confirmed amount and the
household’s updated metadata. The upload changes the remaining quantity
using the latest record tag. Without an increase, an exhausted lot still
produces a tagged deletion. A replacement or incompatible unit keeps its
own quantity. A deliberate removal clears the cooking marker. Existing
queued deletions from older builds retain their previous meaning because
their origin is unknown. No new CloudKit field or table is required.

When iCloud rejects an atomic batch for a record version conflict, the
browser returns `WRITE_CONFLICT`. It discards staged uploads, photo URLs
and the development marker. A single retry starts at the first page of
that same zone. The browser checks the account before and after reading
each page and checks the continuation token. After the complete snapshot
the app merges against the latest versions, recomputes the remaining
batches and stages any photos again. A second conflict stops the sync.
Confirmed pages retain their own baselines. A lost reply or mixed result
keeps the attempted write for verification on the next sync. An ambiguous
result pauses the transfer to avoid applying a stock change twice.

The Chromium fixture exercised the Apple SDK with an intercepted conflict
and atomic errors on adjacent records. It verified the second snapshot,
new record version and repeated photo staging. The Pixel test simulated
a 75 g offline deduction and a 100 g owner deduction from 500 g of rice.
After a conflict and a lost reply, reopening SQLite showed 325 g and the
owner’s note. The next read confirmed the result without another upload.
A live simultaneous edit through Apple still needs verification.

Apple stores pantry expiries as timestamps. The Android SQLite snapshot
keeps both the day and the instant. A matching timestamp retains the
known day after travel. A new timestamp is read in the phone’s local zone.
A new or edited day is written as local noon. No additional CloudKit
fields are required. A first download on another device can display a
different day if the time zones are far apart. Pantry outcome history
uses date strings throughout.

A [Pixel test](../android/app/src/androidTest/java/com/georgevina/souschef/HouseholdTransferTest.kt)
used simulated Apple responses and changed only the test process’s time
zone. An item read in New York time kept its original timestamp through
a note edit in Los Angeles time. An expiry edit lost its reply. After
reopening in Tokyo time the phone confirmed that edit without sending
it again, then accepted a new household date. Live Apple verification
is outstanding.

One connection can carry multiple atomic requests of up to 200 edits each.
Android plans these requests before writing, using a 7 MB target for record
data and a 22 MB budget for distinct staged photos per batch. Each request
checks the caller again and sends disjoint record IDs. Only the current
request enters the SQLite journal. Confirmed batches advance the baseline
immediately. A large meal plan can span batches. Android saves the
recipe before or with new dependents and removes meals before or with
their recipe. If a single cook, purchase, grocery merge or reviewed copy
cannot fit, the phone stops before sending anything.

[Pixel tests](../android/app/src/androidTest/java/com/georgevina/souschef/HouseholdTransferTest.kt)
used a simulated shared zone with 401 pantry rows and, separately, one
recipe with 400 meals. Each run committed two batches of 200, dropped
the second receipt and reopened the database after an offline edit.
The next sync sent just one remaining creation and one later edit.
All 400 meals kept the same recipe. The browser tests exercised two
photo-bearing requests against simulated Apple responses.

Unattended sync, permanent sign-in and production access remain outstanding.

### Offline household photos

During a normal sync the browser holds signed photo URLs until the final
page. Android checks each surviving pantry item or recipe against that
kitchen’s last accepted record. It reuses the local photo only when the
record ID, type and [CloudKit change tag](https://developer.apple.com/documentation/cloudkit/ckrecord/recordchangetag)
match, that version has a confirmed digest and the saved bytes still
match the digest. Android stores this confirmation in the local baseline
JSON only. Older baselines need one download to confirm the photo. A lost
write receipt may leave the uploaded fields paired with a newer tag while
a purchase awaits review. Android only confirms the digest if it matches
the version actually observed on the server. This preserves offline photo
edits. The phone sends no list of local photo identifiers to Chrome.

A new record version (even a text edit), missing bytes or a fresh restore
requires a download. Android requests one version at a time. The browser
checks the account before and after the download. Android verifies the
returned record, version, digest and image before merging. A mismatch,
interruption or oversized transfer stops the sync. The previous kitchen
and pending edits remain available offline.

Older bridges and reconnected owners with a retained offline copy still
use the immediate download path. Setup, removal and write receipts also
verify assets immediately. Signed URLs stay in the browser. On upload the phone sends only changed photos to the browser,
which hands blobs to Apple’s SDK for the atomic batch. A null photo clears
the asset. The limits are 1.5 MB per photo and 24 MB of staged uploads per
atomic request.

**Verification boundary.** The physical Pixel imported a simulated test
pantry and shopping item via the browser handoff, retained an offline check
across relaunch, sent that check, and returned to the local kitchen after
simulated access removal with an unsent edit. A simulated household photo
appeared in the Pixel pantry. Replacing the image survived an interrupted
handoff and uploaded when reconnected. A separate Chromium test ran
Apple’s SDK against simulated server and app endpoints, including a
recipe image upload, asset receipt and download. The signed Mac owner
test above separately exercised real CloudKit records. The direct
JavaScript path with a live Android guest still needs verification.

## Evidence so far

- A read-only export of the development schema confirmed the record types,
  photo assets and shopping fields. The native SDK returned
  `cloudkit.zoneshare` for `CKRecordNameZoneWideShare`.
- Chromium loaded CloudKit JS from Apple and reached the development
  `users/caller` endpoint. A deliberately invalid token returned HTTP 401.
- On a Mac, the same development token restricted to `https://localhost:8794`
  returned `AUTHENTICATION_FAILED` on HTTP and reached the Apple sign-in
  prompt on HTTPS. The live run used a one-use local HTTPS page forwarded
  over USB, with the development token and invitation supplied in memory.
  The server shut down and the port forward was removed before sign-in.
- The Pixel first received `ZONE_NOT_FOUND` in owner mode. A temporary
  comparison of salted CloudKit user record identifiers showed that the
  Mac and Pixel were using different identities. The guest needed a share.
- A development-signed Mac test host shared only `SousChefAndroidTest`.
  It verified a private zone-wide share, public access disabled, one owner
  and one read/write guest. The Pixel verified and accepted the invitation
  in `#isolated` mode. The Mac confirmed the change from pending to accepted.
- The Pixel read the pantry marker, recipe title and photo. It queued one
  shopping item online, sent it and verified it by record ID. Native CloudKit
  on the Mac found that item, checked it off and read the change back. The
  Pixel showed the checkmark next to the same item on manual refresh.
- With a second item queued but unsent, the Mac removed the guest. Refresh
  returned `ZONE_NOT_FOUND` and cleared the displayed records, photo and
  queue. Resolving the old invitation again returned `NOT_FOUND`.
- With simulated Apple responses, mobile Chromium passed the sign-in popup,
  invitation, zone read, photo decode, offline queue, create, readback,
  owner check-off and removal scenario. The fixture checks the requests
  that the real SDK sends. Offline delivery, automatic updates, session
  restoration and production access remain unverified on a real device.

## Same-account Mac and Android test

With the Mac fixtures already in place, use the workstation HTTPS server in
step 4 and open [Owner sync test](https://localhost:8794/#owner) in a new
tab. Sign in on the Pixel with the Mac owner's Apple Account. This mode
has no invitation step. It uses the private development database and
requests only `SousChefAndroidTest`. The pantry marker must be present
before results or write controls appear. Test the image and shopping item
as in step 6, using the Mac test host to check the write. This cannot prove
household sharing or web-only sign-in. Set `PROBE_OWNER=1` for the simulated
browser test of this path.

## Isolated Mac owner test

When the owner already has a kitchen, keep that zone private. For the Mac
owner experiment, use a separate development zone named `SousChefAndroidTest`
with its own private zone-wide share and the two fixtures in step 1. The
normal app only manages `Kitchen`. A test host must create the separate
zone and manage its participants. Never invite the test account to the
owner’s existing zone.

Open [the isolated probe](https://localhost:8794/#isolated) in a fresh tab.
Look for **Isolated Android test**. This mode accepts only
`SousChefAndroidTest`. The ordinary test page accepts only `Kitchen`.
The page picks its mode at load time and checks the zone again before
joining. To run the simulated browser test in this mode, set
`PROBE_ISOLATED=1` in addition to `NODE_PATH`.

## Live test

1. Use a development-signed iOS build with a dedicated test owner and a
   small, disposable kitchen. TestFlight and App Store builds use production.
   In the pantry create an item named exactly **Sous Chef Android Test**.
   Add a recipe with a nonprivate photo. Wait for iCloud sync.
2. Use a separate web-only Apple Account created on Android. Record whether
   the owner can invite that account through Settings → Household. Keep the
   link private. If lookup fails, repeat with an iCloud account already
   activated on an Apple device as a control. Don't activate the web-only
   account on iOS during the test.
3. Use a dedicated [CloudKit web API token](https://developer.apple.com/documentation/cloudkit/obtaining-an-api-token-for-an-icloud-container)
   for `iCloud.com.georgevina.souschef` with the default sign-in callback.
   Restrict the allowed origin to `https://localhost:8794`. Keep management
   tokens, signing keys and Apple passwords out of the probe. Use Apple's
   popup for account sign-in.
4. Set `ANDROID_SERIAL` to the USB serial from `adb devices`.
   Use a trusted workstation with Node 22.18+ and a localhost TLS certificate
   trusted by the test browser. Keep the certificate and private key outside
   the repository. Close the debug app's HTTP listener before forwarding the
   same port over USB. Run the server from the repository root.

   ```sh
   node scripts/cloudkit-probe/serve.mjs /path/to/localhost-cert.pem /path/to/localhost-key.pem
   # In another terminal with Android platform tools
   adb -s "$ANDROID_SERIAL" reverse --no-rebind tcp:8794 tcp:8794
   ```

   The server only listens on IPv4 loopback. It serves four static files.
5. Open [the HTTPS probe](https://localhost:8794/) in Chrome on Android.
   Enter the development web token, choose **Connect to Apple** and allow
   the sign-in popup. Paste the invitation into the link field after sign-in.
   Verify the development share before choosing **Accept invitation**.
   Use **Already joined** to recheck an existing membership. A rejected
   metadata check is inconclusive about account eligibility. Check the
   container, environment, scope, zone and share type before changing code.
6. Check the pantry, recipe title and decoded image. Keep the test kitchen
   under eight entries per list so all names fit the sample. Queue an item
   while offline, try sending, reconnect, then send it. Keep the tab open.
   The queue is in memory and sending is manual. Record the time until that
   exact name appears once on the iPhone. Check it off there, wait for sync
   and refresh on Android. Look for a checkmark beside the same item.
7. Queue another item without sending it. Remove the member on iPhone and
   wait for the change to sync. Refresh on Android. Verify the access error,
   cleared names, photo and pending item, then verify that reopening the
   invitation cannot read the zone. An offline error alone proves nothing.
8. Sign out, close the test tab and remove only the test items on the owner's
   device. Stop the server and remove the test port forward with
   `adb -s "$ANDROID_SERIAL" reverse --remove tcp:8794`. Revoke the temporary API token when done.
   Keep tokens, share links, signed asset URLs and account identifiers out
   of reports, screenshots and network captures.

Record the device, browser version, account type, first failed step, sanitized
error code and sync delay. If only the activated account succeeds, this path
doesn't meet the Android-only onboarding goal. If both fail, isolate test
configuration and SDK compatibility before drawing a conclusion. A full pass
supports further prototyping. Long-lived sessions, background sync, offline
conflicts, photo uploads and native Android integration need separate tests.

## Repeatable checks

Run the unit checks from the repository root with
`node --test scripts/cloudkit-probe/{probe,native,owner}.test.mjs scripts/cloudkit-bridge/port.test.mjs`. For the mobile browser
test, start `node scripts/cloudkit-probe/serve.mjs` without arguments for
the HTTP fixture and run these commands in another
terminal. This keeps Playwright outside the project dependency tree. The
test downloads Apple's SDK and simulates the account and database endpoints.
Set `CLOUDKIT_SDK` to a local copy of the SDK for offline browser tests.

```sh
probe_tools="$(mktemp -d)"
npm install --prefix "$probe_tools" --no-save playwright@1.58.2
"$probe_tools/node_modules/.bin/playwright" install chromium
NODE_PATH="$probe_tools/node_modules" node --test scripts/cloudkit-probe/{browser,native.browser}.test.mjs
```

### Paired Pixel and browser check

[CloudBridgeDeviceTest](../android/app/src/androidTest/java/com/georgevina/souschef/CloudBridgeDeviceTest.kt)
uses a disposable SQLite kitchen and the app’s normal message framing,
CloudKit gateway and sync engine. The [browser fixture](../scripts/cloudkit-probe/pixel-fixture.mjs)
passes each frame through a real JavaScript MessageChannel. Playwright
serves the built development page and local Apple SDK in Chromium. It
intercepts Apple sign-in, invitation, asset and database calls. No Apple
Account, certificate changes or API token are needed. The relay replaces
Custom Tabs transport, so this check cannot verify site association,
Chrome delivery on the phone or live Apple access.

Use the Playwright installation above. Set `CLOUDKIT_SDK` to the absolute
path of a local copy of CloudKit JS 2 and `ANDROID_SERIAL` to a dedicated
test device with the debug and debug test APKs installed. With the device
attached to the browser host, run this from the repository root in Bash.

```sh
(
  set -eu
  : "${ANDROID_SERIAL:?select a test device}" "${CLOUDKIT_SDK:?select the local SDK}"
  port=23795
  adb -s "$ANDROID_SERIAL" reverse --no-rebind tcp:$port tcp:$port
  trap 'adb -s "$ANDROID_SERIAL" reverse --remove tcp:$port' EXIT
  log=$(mktemp)
  CLOUDKIT_PIXEL_PORT=$port CLOUDKIT_SDK="$CLOUDKIT_SDK" NODE_PATH="$probe_tools/node_modules" \
    node --test --test-name-pattern="Pixel sync" scripts/cloudkit-probe/native.browser.test.mjs >"$log" 2>&1 &
  server=$!
  until grep -q 'Ready for CloudBridgeDeviceTest' "$log"; do
    kill -0 "$server" 2>/dev/null || { cat "$log"; exit 1; }
    sleep 1
  done
  adb -s "$ANDROID_SERIAL" shell am instrument -w -e cloudBridgePort "$port" \
    -e class com.georgevina.souschef.CloudBridgeDeviceTest \
    com.georgevina.souschef.debug.test/androidx.test.runner.AndroidJUnitRunner
  wait "$server" || { cat "$log"; exit 1; }
  cat "$log"
  rm "$log"
)
```

Check both the Android result and all 37 browser phases. Repeat with
`export CLOUDKIT_PIXEL_LOST_ACCEPT=1` before the subshell to simulate
an empty acceptance receipt in the first phase. The page then checks
access before continuing. The harness requires exactly one acceptance
request and one lookup of the reviewed zone in that phase. Unset
`CLOUDKIT_PIXEL_LOST_ACCEPT` to restore the normal join.

1. **Join** reads two pages. Offline, the Pixel uses 100 g of 500 g of
   rice, checks off oats and saves a recipe with a generated JPEG.
2. **Page switch** changes the simulated account during the first page.
   No second page or write follows. The phone keeps all three edits.
3. **Interrupt** returns an empty write receipt and changes the owner’s
   rice to 450 g. The guest adds a grocery note.
4. **Recover** reopens SQLite and merges to 350 g, preserving both notes
   and the checked state.
5. **Receipt switch** changes the simulated account after accepting a
   25 g deduction. The phone keeps its unconfirmed write across a restart.
6. **Confirm** reconnects with the original account. Another offline 25 g
   deduction updates the confirmed 325 g to 300 g in one write.
   Both stock updates make zero photo downloads.
7. **Photo switch** changes the recipe’s version and JPEG bytes, then
   changes the account during the download. The old photo stays intact.
8. **Photo refresh** reconnects, downloads the changed JPEG once and
   verifies its new bytes without sending a write.
9. **Restore** downloads the recipe photo once into an empty cache,
   compares the new JPEG byte for byte and verifies 300 g of rice with
   no pending writes. The Pixel puts the oats away offline.
10. **Checkout review** changes the request to three boxes and unchecks
    it. The Pixel pauses before sending any write and reopens the review
    from SQLite. The test approves removal.
11. **Checkout race** verifies the submitted change tag, changes the
    request to four boxes and rejects the whole batch. Android reads
    both pages again and pauses for a second decision.
12. **Checkout keep** retains the four-box request and uploads only the
    single pantry item. These three sessions reuse the cached JPEG.
13. **Amount switch** changes accounts after accepting 275 g of rice.
    Offline, the Pixel reduces the amount to 250 g.
14. **Amount review** restores the original account. The owner now has
    225 g and a new note. The Pixel shows all three values and keeps
    250 g pending without sending a write.
15. **Amount recheck** changes the household stock to 175 g. The Pixel
    requests a second decision before it can send 250 g.
16. **Amount confirm** sends exactly 250 g with the owner’s note. Local
    review metadata stays on the phone.
17. **Amount readback** confirms 250 g without another upload.
18. **Recipe merge** combines a step edited offline with an instruction
    added by the owner. The Pixel sends only `stepsJSON` with both IDs.
19. **Recipe switch** saves a four-minute rest and changes accounts
    before the phone can confirm the upload.
20. **Recipe review** changes the same rest time to five minutes on the
    phone and ten in the household. The phone reopens the review from
    SQLite, checks the four-minute upload and chooses the five-minute
    version without uploading.
21. **Recipe recheck** changes the household time to 15 minutes. The
    phone pauses for another choice before it can submit the edit.
22. **Recipe confirm** sends the five-minute instruction once under the
    latest change tag. The updated photo is checked on the receipt.
23. **Recipe readback** verifies both instructions and the original
    photo bytes with no more writes or downloads.
24. **Mixed switch** saves 220 g of rice and a six-minute rest in the same
    request. The account changes before Android can confirm either write.
25. **Mixed review** compares the submitted pair with 210 g and seven
    minutes on the Pixel and 190 g and nine minutes in the household.
    The phone keeps both decisions through separate database opens.
26. **Mixed confirm** sends 210 g and seven minutes in one atomic request
    with both new tags. The browser checks the exact changed fields and
    confirms the local review metadata is absent.
27. **Mixed readback** checks the rice, owner’s note, steps and photo
    without sending another change or downloading the same photo.
28. **Cook switch** uses 50 g of the 210 g of rice. The browser verifies
    the tagged stock and recipe updates in one atomic request. The
    account changes after the service saves them.
29. **Cook review** lowers the household stock to 130 g. The Pixel
    reopens the kitchen, verifies the cooking time, compares the 160 g
    upload with the new amount and keeps the household value.
30. **Cook readback** confirms 130 g, the owner’s note, the original
    cooking time, recipe steps and photo with no further write.
31. **Package start** gives the rice a barcode. The Pixel saves a
    different barcode offline.
32. **Package update** adds a label for the original barcode and changes
    the owner’s note. The Pixel updates the code and clears the mismatched
    label in one tagged write. It leaves the quantity and note alone.
33. **Package readback** verifies the new code, absent label and retained
    note after reopening the kitchen. The Pixel then edits the label.
34. **Package replace** restores the first barcode on the owner side.
    The Pixel keeps the owner’s replacement and 130 g of rice without
    uploading the offline label for the other package.
35. **Phone cancel** starts with an offline change to 115 g. The Pixel
    cancels after the handshake. The page closes without fetching a zone
    or submitting a write. SQLite keeps the pending edit.
36. **Close write** applies the edit on the simulated Apple service.
    Before returning its response, the browser fixture dispatches
    `pagehide`. The Pixel receives the interruption and keeps its last
    confirmation time and outstanding receipt.
37. **Close confirm** opens a new session. The Pixel verifies 115 g, the
    owner's note, the barcode and the recipe photo. It clears the
    outstanding receipt without repeating the write.

Both the normal join and recovery after an empty invitation receipt
passed all 37 phases on the Pixel. A separate local page in an actual
Chrome Custom Tab on the Pixel sent a `pagehide` beacon on Back. The
beacon confirms the browser event only. A verified hosted origin is
still needed to check native message delivery during dismissal.

In the earlier 34-phase recovery run, an in-memory
SwiftData adapter on the Mac encoded the original package label with the
iOS models and CloudRecordMapping. The adapter read the Pixel result
with the same UUID, 130 g, the owner’s note and no old label.

A separate signed owner test verified that the development zone was
private, contained the test marker and had no guests. It checked the
generated UUID was unused, saved one rice record with the iOS label,
then used the replacement code from the Pixel run and cleared the
label. SwiftData read back the same result from Apple. The owner deleted
that record and verified its absence. The Mac performed the live writes.
Guest access and the browser’s Apple responses were simulated.

In a separate local compatibility run, a temporary Mac harness compiled
`Ingredient` and `RecipeStep` from the [iOS models](../ios/SousChef/Models/Models.swift).
Swift encoded the owner’s new step and both later revisions with one
UUID. The paired fixture used those values in the simulated responses.
Swift decoded `ingredientsJSON` and `stepsJSON` at merge, confirmation
and final readback. The edited texts, two stable step IDs and 50 g rice
pantry link survived. This exercised the Swift serialization used by the
app, with simulated delivery and no Apple Account.

For the mixed upload, a second local run used the iOS models and
[CloudRecordMapping](../ios/SousChef/Cloud/CloudRecordMapping.swift)
in a temporary Mac program. A test adapter converted the simulated
service fields to in-memory CloudKit records. SwiftData read 220 g and
six minutes from the Pixel, then Swift supplied 190 g and nine minutes
as the competing edit. After Android saved the chosen changes, a fresh
in-memory store read 210 g, the owner’s note and a seven-minute rest.
Both record IDs, both step IDs and the 50 g rice ingredient’s ID and
pantry link survived. Pixel tests checked photo bytes separately. This
exercise used no Apple Account or real household.

For the interrupted cook, the Mac test program read the Pixel’s 160 g
balance and cooking timestamp into the iOS SwiftData models. It deducted
30 g and wrote the field through the iOS mapper into the simulated owner
response. After the Pixel accepted the household amount, a fresh store
read 130 g and the same cooking timestamp. The owner’s note, seven-minute
rest, ingredient link and five IDs (stock, recipe, ingredient and two
steps) survived. This checked model compatibility without live iCloud.

### Live development check for an interrupted cook

On December 13, 2026, a separate paired run used a temporary signed Mac
adapter for the cooking records. The adapter verified a development
entitlement, the `SousChefAndroidTest` zone, the test marker, owner-only
access and two unused random IDs. It created a 210 g stock item and a
recipe with the generated JPEG. It applied the Pixel’s 160 g balance and
cooking timestamp atomically with change tags, fetched them from CloudKit
and applied the SwiftData owner’s 30 g deduction. The adapter read the
130 g result from Apple, deleted only those two records and verified
their absence. A second zone scan also found neither ID.

The browser fixture supplied those returned fields and record tags to
the Pixel. It compared Apple’s asset bytes to the generated JPEG and
used the test asset URL for delivery. Android kept 130 g without a second
write. Swift checked the cooking time, note, steps and ingredient link
on readback. The relay, browser sign-in, account switch, invitation and
guest authorization were simulated. This test verified Apple storage
through the Mac owner in a private test zone. It did not exercise the
hosted site, a live guest, a web-only Apple Account or production.

### Live development check for concurrent pantry edits

On December 13, 2026, a separate run of the [Pixel pantry editor
test](../android/README.md#isolated-pantry-check) used a temporary USB
connection to a signed Mac owner adapter. The adapter checked its
development entitlement, the private test zone, owner-only access, the
marker and a new random record ID. It wrote one empty tea batch to Apple.
A second empty item for the name picker stayed local.

The Pixel refilled the batch to 1.5 units. While the editor was open,
the iOS SwiftData models and CloudRecordMapping on the Mac changed the
batch to four boxes in the fridge. The Pixel saved its note and kept
the other changes. During a second edit the owner changed the amount
to six bags, then seven bags while Android was showing the comparison.
Android rejected the stale decision, showed the updated amount and
retained the cook’s new brand after choosing the household amount.

The Mac applied three versioned updates from the Pixel, one each for
quantity, notes and brand. The adapter fetched each result from Apple.
The final SwiftData read confirmed seven bags in the fridge, the owner’s
note, the new brand, the original package bytes and the same identifier.
A subsequent Android sync sent no update. After removing the test record,
the adapter verified its absence by ID and by a second zone scan.

This exercised the installed Android editor, SQLite and sync engine,
with a temporary test gateway in the instrumentation package. The Mac
authenticated all Apple requests. The test did not exercise Chrome,
guest authorization, delivery of background changes or a physical iPhone.

### Live development check for shopping and checkout

On December 13, 2026, a [Pixel checkout test](../android/app/src/androidTest/java/com/georgevina/souschef/PurchaseDeviceTest.kt)
used a temporary USB connection to the signed Mac owner adapter. The
regular [device test](../android/README.md#isolated-checkout-check)
uses an in-memory gateway. Only the temporary instrumentation build
sent the operations to the Mac. The adapter required the development
entitlement, the private test zone, its marker and owner-only access.

1. The Mac used the iOS SwiftData model and record mapper to create a
   request for one can of black beans with the note “For soup.” The
   Pixel separately added two cans before receiving that request.
2. Android kept the owner’s ID, updated only the requested quantity
   and then sent the checkmark. The adapter verified the change tags,
   wrote each change to Apple and fetched the result by ID. SwiftData
   read two cans and the original note before and after checkoff.
3. **Add to pantry** queued a new batch and removal of the shopping
   record together. The Mac committed both in one atomic operation,
   checked that the request was gone and read back the batch. The
   test withheld the successful response from the Android sync engine.
4. Reopening SQLite and fetching again cleared the pending receipt
   with no second write. SwiftData verified the new pantry ID, two
   cans, location and note. The adapter removed the new batch and
   verified that neither test ID remained. The USB mapping was removed
   and the normal test APK was reinstalled and checked by hash.

The first adapter run skipped the normal `CloudRecords.canonical`
conversion and exposed a server timestamp to the receipt comparison.
Android rejected that response. After cleanup the full run passed with
the same conversion used by the app’s gateway. The app’s receipt
checks were unchanged. Apple authentication ran on the Mac. Concurrent
purchases on a physical iPhone and Pixel, Chrome sign-in and guest
access through that path still need verification.

The iOS reference points are [invitation links](../ios/SousChef/Cloud/HouseholdInvites.swift),
[zone sharing](../ios/SousChef/Cloud/HouseholdSharing.swift) and
[record fields](../ios/SousChef/Cloud/CloudRecordMapping.swift). Apple's
[share acceptance](https://developer.apple.com/documentation/cloudkitjs/cloudkit.container/acceptshares)
and [shared database](https://developer.apple.com/documentation/cloudkitjs/cloudkit.container/sharedclouddatabase)
APIs provide the browser path under test.
