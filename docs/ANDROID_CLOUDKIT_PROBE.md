# Android CloudKit household experiment

**Open question** — Can a person who has never activated iCloud on an Apple
device join an iPhone owner's Sous Chef kitchen from Chrome on Android?

The [probe](../scripts/cloudkit-probe/index.html) uses Apple's CloudKit JS
directly. It runs separately from the app and has no kitchen server, community
account, or migration step. It only targets the development environment.
An invitation joins the test Apple Account to the owner's share. The only
kitchen write is creation of a new test shopping item in that share.

## Evidence so far

- A read-only export of the development schema confirmed the record types,
  photo assets and shopping fields. The native SDK returned
  `cloudkit.zoneshare` for `CKRecordNameZoneWideShare`.
- Chromium loaded CloudKit JS from Apple and reached the development
  `users/caller` endpoint. A deliberately invalid token returned HTTP 401.
- With simulated Apple responses, mobile Chromium passed the sign-in popup,
  invitation, zone read, photo decode, offline queue, create, readback,
  owner check-off and removal scenario. The fixture checks the requests
  that the real SDK sends. It cannot establish what Apple will accept.
- No signed-in Android device or web-only account has completed the live
  test. No real invitation was accepted. Web-only eligibility, the metadata
  shape of a live zone-wide share, photo delivery, device timing and
  revocation all remain unverified.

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
   Restrict the allowed origin to the test origin. Only enter this token
   into the local page. Keep management tokens, signing keys and Apple
   passwords out of the probe. Use Apple's popup for account sign-in.
4. In the [Android debug app](../android/README.md), open **Household →
   Open CloudKit test**. This serves the test page on the phone without USB
   forwarding. Proceed to step 5 in the browser tab that opens.

   Alternatively, on a trusted workstation with Node 22.18+ run the following from the
   repository root. The server listens only on IPv4 loopback. For Chrome
   on a USB-connected Android device forward its localhost port to the
   workstation. Leave the server running during the test.

   ```sh
   node scripts/cloudkit-probe/serve.mjs
   # In another terminal with Android platform tools
   adb reverse tcp:8794 tcp:8794
   ```

5. If using the workstation, open [the probe](http://localhost:8794/) in Chrome on Android. In either case, allow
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
   device. If using a workstation, stop its server and remove the test port forward with
   `adb reverse --remove tcp:8794`. Revoke the temporary API token when done.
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
`node --test scripts/cloudkit-probe/probe.test.mjs`. For the mobile browser
test, start the loopback server as above and run these commands in another
terminal. This keeps Playwright outside the project dependency tree. The
test downloads Apple's SDK and simulates the account and database endpoints.

```sh
probe_tools="$(mktemp -d)"
npm install --prefix "$probe_tools" --no-save playwright@1.58.2
"$probe_tools/node_modules/.bin/playwright" install chromium
NODE_PATH="$probe_tools/node_modules" node --test scripts/cloudkit-probe/browser.test.mjs
```

The iOS reference points are [invitation links](../ios/SousChef/Cloud/HouseholdInvites.swift),
[zone sharing](../ios/SousChef/Cloud/HouseholdSharing.swift) and
[record fields](../ios/SousChef/Cloud/CloudRecordMapping.swift). Apple's
[share acceptance](https://developer.apple.com/documentation/cloudkitjs/cloudkit.container/acceptshares)
and [shared database](https://developer.apple.com/documentation/cloudkitjs/cloudkit.container/sharedclouddatabase)
APIs provide the browser path under test.
