// Runs the actual CloudKit JS SDK with intercepted Apple services. The
// optional device test connects Android in place of the scripted phone.
import { execFileSync } from "node:child_process";
import { mkdtemp, readFile, rm } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { createHash } from "node:crypto";
import { createRequire } from "node:module";
import assert from "node:assert/strict";
import { test } from "node:test";
import { containerIdentifier, marker } from "./probe.mjs";
import { pixelSessions } from "./pixel-fixture.mjs";
const { chromium, devices } = createRequire(import.meta.url)("playwright");

for (const variant of ["page-switch", "receipt-switch", "mixed-receipt"])
  test(variant + " withholds unverifiable data on the phone channel", (t) => transfer(t, variant));

test("a conflict through the Apple SDK requires a fresh snapshot and new upload", (t) =>
  transfer(t, "conflict"));

test("a shopping merge guards an unchanged keeper and rereads a concurrent check-off", (t) =>
  transfer(t, "grocery"));

for (const variant of [
  "invite",
  "invite-open",
  "invite-lost",
  "invite-lost-network",
  "invite-lost-retry",
  "invite-lost-offline",
  "invite-lost-account",
  "invite-lost-cancel",
  "invite-lost-renamed",
  "invite-lost-other",
  "invite-lost-paste",
  "invite-cancel",
  "invite-changed",
  "invite-renamed",
  "invite-own",
])
  test(variant + " handles a native invitation only on the verified message port", (t) =>
    transfer(t, variant),
  );

for (const variant of ["usb", "development", "production"])
  test(variant + " passes the complete Apple SDK snapshot and tagged operations to Android", (t) =>
    transfer(t, variant),
  );

for (const variant of ["development", "production"])
  test(variant + " leaves only the guest share through the Apple SDK", (t) => transfer(t, variant, true));

for (const kind of ["invite", "first", "remove", "stop", "cancel", "resend", "back"]) {
  test("owner " + kind + " uses only the verified private share", (t) =>
    transfer(t, kind === "remove" ? "production" : "development", false, kind),
  );
}

for (const variant of ["development", "production"])
  test(variant + " previews the member's private kitchen without a write or roster request", (t) =>
    transfer(t, variant, false, null, true),
  );

for (const variant of ["development", "production"])
  test(variant + " checks the existing owner kitchen before restoring without writes or a roster", (t) =>
    transfer(t, variant, false, null, "restore"),
  );

for (const exit of ["removed-local", "access-active", "access-changed"])
  test("returning guest checks the exact household before clearing offline data: " + exit, (t) =>
    transfer(t, "development", false, null, false, exit),
  );

for (const exit of ["left", "removed", "changed", "missing"])
  test("reopening the member's private kitchen after exit: " + exit, (t) =>
    transfer(t, exit === "removed" ? "production" : "development", exit !== "removed", null, false, exit),
  );

for (const setup of ["development", "production", "existing", "deleted", "changed", "race"])
  test("explicit private kitchen setup through Apple SDK " + setup, (t) =>
    transfer(t, setup === "production" ? setup : "development", false, null, false, null, setup),
  );

for (const removal of ["development", "production", "changed", "remote", "uncertain", "other-account"])
  test("private zone removal through Apple SDK " + removal, (t) =>
    transfer(t, removal === "production" ? removal : "development", false, null, false, null, null, removal),
  );

if (process.env.CLOUDKIT_PIXEL_PORT) {
  test("Pixel sync through the browser bridge and Apple SDK", async (t) => {
    assert.ok(process.env.CLOUDKIT_SDK, "Use a local SDK for the paired device fixture");
    await pixelSessions(Number(process.env.CLOUDKIT_PIXEL_PORT), (pixel) => transfer(t, pixel));
  });
}

async function transfer(
  t,
  variant,
  leaving = false,
  ownerAction = null,
  personal = false,
  exit = null,
  setup = null,
  removal = null,
) {
  const pixel = typeof variant === "object" ? variant : null;
  if (pixel) variant = pixel.lostAcceptance ? "invite-lost" : pixel.first ? "invite" : "development";
  const lost = variant.startsWith("invite-lost");
  const hosted = variant !== "usb";
  const pasted = variant === "invite-lost-paste";
  const nativeInvite = variant.startsWith("invite") && !pasted;
  const production = variant === "production" || variant === "invite-open";
  const environment = production ? "production" : "development";
  const origin = !hosted
    ? "https://localhost:8794"
    : production
      ? "https://icloud.souschefkitchen.app"
      : "https://icloud-dev.souschefkitchen.app";
  const temp = await mkdtemp(join(tmpdir(), "bridge-"));
  t.after(() => rm(temp, { recursive: true, force: true }));
  const site = join(temp, "site");
  const policy = {};
  if (hosted) {
    const fingerprint = Array(32).fill("AB").join(":");
    execFileSync(
      process.execPath,
      [new URL("../cloudkit-bridge/build.mjs", import.meta.url).pathname, environment, site],
      {
        env: {
          ...process.env,
          ANDROID_SIGNING_SHA256: fingerprint,
          CLOUDKIT_WEB_API_TOKEN: "synthetic-test-token",
        },
      },
    );
    const links = JSON.parse(await readFile(join(site, ".well-known/assetlinks.json"), "utf8"));
    assert.deepEqual(links, [
      {
        relation: ["delegate_permission/common.use_as_origin"],
        target: {
          namespace: "android_app",
          package_name: "com.georgevina.souschef" + (production ? "" : ".debug"),
          sha256_cert_fingerprints: [fingerprint],
        },
      },
    ]);
    for (const line of (await readFile(join(site, "_headers"), "utf8")).split("\n")) {
      if (line.includes(": ")) policy[line.split(": ")[0].trim()] = line.substring(line.indexOf(": ") + 2);
    }
  }
  const browser = await chromium.launch();
  t.after(() => browser.close());
  const page = await browser.newPage(devices["Pixel 7"]);
  async function checkReturn() {
    const link = page.getByRole("link", { name: "Return to Sous Chef" });
    await link.waitFor();
    const name = "com.georgevina.souschef" + (production ? "" : ".debug");
    assert.equal(await link.getAttribute("href"), "intent://household/return#Intent;scheme=souschef;package=" + name + ";end");
    assert.equal(page.url(), origin + "/");
    await page.setViewportSize({ width: 320, height: 720 });
    await page.evaluate(() => { document.documentElement.style.fontSize = "200%"; });
    assert.equal(await page.evaluate(() => document.documentElement.scrollWidth), 320);
    const bounds = await link.boundingBox();
    assert.ok(bounds.height >= 48 && bounds.x >= 0 && bounds.x + bounds.width <= 320);
  }
  page.setDefaultTimeout(8000);
  if (ownerAction)
    await page.addInitScript(() => {
      Object.defineProperty(navigator, "contacts", {
        value: {
          select: async (fields, options) => {
            window.picker = { fields, options };
            return [{ tel: ["+1 (555) 123-4567"], email: ["new@example.org"] }];
          },
        },
      });
      Object.defineProperty(navigator, "share", {
        value: async (data) => {
          window.sent = data;
        },
      });
    });
  const errors = [];
  const calls = [];
  const messages = [];

  const popup = "https://sign-in.invalid/fixture";
  const headers = {
    "access-control-allow-origin": origin,
    "access-control-allow-credentials": "true",
  };
  const zoneID = {
    zoneName: production ? "Kitchen" : "SousChefAndroidTest",
    ownerRecordName: "test-owner",
  };
  const share = {
    zoneID,
    containerIdentifier,
    environment,
    databaseScope: "SHARED",
    share: { recordName: "cloudkit.zoneshare", recordType: "cloudkit.share" },
  };
  const name = "39016CB7-C8DA-4F07-8934-B5252ADBE415";
  const remove = "ECE6841D-3C67-4659-9B0F-5493DA28B4C5";
  const pair = "20320/ad837983-7eec-407e-8608-8338564390e5";
  const change = {
    recordType: "ShoppingItem",
    recordName: name,
    recordChangeTag: "v1",
    fields: { checked: { type: "INT64", value: 1 } },
  };
  function groceries() {
    const checked = calls.some((call) => call.path === "shared/records/modify");
    const fields = { name: { type: "STRING", value: "Milk" }, checked: { type: "INT64", value: 0 } };
    return [
      {
        ...change,
        recordChangeTag: checked ? "checked" : "v1",
        fields: checked ? { ...fields, ...change.fields } : fields,
      },
      { recordName: remove, recordType: "ShoppingItem", recordChangeTag: "v2", fields },
    ];
  }
  const image = Buffer.alloc(100001, 97);
  const digest = createHash("sha256").update(image).digest("hex");
  const photo = {
    type: "ASSET",
    value: { downloadURL: "https://test.icloud-content.com/private/photo.jpg" },
  };
  const recipe = {
    recordType: "Recipe",
    recordName: "7CCAADB8-5884-4AFD-8A33-5312305DDFA2",
    fields: {
      photo: { type: "ASSET", value: digest },
      title: { type: "STRING", value: "Soup" },
    },
  };
  const secondRecipe = { ...recipe, recordName: "8117ACB7-F779-44C1-8B67-0014CD43FF6F" };
  let uploads = 0;
  const operations = [
    { operationType: "update", record: change },
    {
      operationType: "delete",
      record: {
        recordName: remove,
        recordType: "ShoppingItem",
        recordChangeTag: "v2",
      },
    },
    { operationType: "create", record: recipe },
  ];
  const privateZone = { zoneName: zoneID.zoneName };
  const action = ownerAction === "first" ? "invite" : ownerAction;
  const ownerParticipant = { type: "OWNER", userIdentity: { userRecordName: "test-owner" } };
  const invited = {
    type: "USER",
    acceptanceStatus: "INVITED",
    permission: "READ_WRITE",
    userIdentity: { lookupInfo: { emailAddress: "pending@example.org" } },
  };
  const accepted = {
    type: "PRIVATE_USER",
    acceptanceStatus: "ACCEPTED",
    permission: "READ_ONLY",
    userIdentity: { userRecordName: "other-user-id", nameComponents: { givenName: "Riley" } },
  };
  const addition = {
    type: "PRIVATE_USER",
    acceptanceStatus: "PENDING",
    permission: "READ_WRITE",
    userIdentity: { lookupInfo: { emailAddress: "new@example.org" } },
  };
  let ownerShare =
    ownerAction === "first"
      ? null
      : {
          ...share.share,
          zoneID: privateZone,
          recordChangeTag: "share-original",
          publicPermission: "NONE",
          shortGUID: { value: "fixture_link" },
          participants: [ownerParticipant, invited, accepted],
        };
  const commands = personal
    ? [
        { path: "public/users/caller", body: {} },
        { path: "private/changes/zone", body: { includePeople: true, zones: [{ zoneID: privateZone }] } },
        { path: "private/photos/read", body: { digest } },
        { path: "private/photos/stage", body: { digest, data: image.toString("base64") } },
        { path: "private/records/modify", body: { zoneID: privateZone, atomic: true, operations } },
        { path: "shared/changes/zone", body: { zones: [{ zoneID }] } },
        { done: true, success: true },
      ]
    : ownerAction
      ? [
          { path: "private/household/review", body: { zoneID: privateZone } },
          action === "back"
            ? { done: true, success: false }
            : { path: "private/household/confirm", body: { zoneID: privateZone, action } },
          { done: true, success: true },
        ]
      : leaving
        ? [
            { path: "public/users/caller", body: {} },
            { path: "shared/household/leave", body: { zoneID } },
            { done: true, success: true },
          ]
        : [
            { path: "public/users/caller", body: {} },
            {
              path: "shared/changes/zone",
              body: {
                includePeople: true,
                zones: [{ zoneID, desiredRecordTypes: ["PantryItem", "ShoppingItem"] }],
              },
            },
            { path: "shared/photos/read", body: { digest } },
            {
              path: "shared/photos/stage",
              body: { digest, data: image.toString("base64") },
            },
            { path: "public/users/caller", body: {} },
            {
              path: "shared/records/modify",
              body: { atomic: true, zoneID, operations },
            },
            { path: "shared/photos/stage", body: { digest, data: image.toString("base64") } },
            { path: "public/users/caller", body: {} },
            {
              path: "shared/records/modify",
              body: { atomic: true, zoneID, operations: [{ operationType: "create", record: secondRecipe }] },
            },
            { done: true, success: true },
          ];
  if (nativeInvite) commands.unshift({ invitation: "native_test_link" });
  const interruptedAt =
    variant === "page-switch" ? 2 : ["receipt-switch", "mixed-receipt"].includes(variant) ? 6 : null;
  if (interruptedAt) commands.splice(interruptedAt, commands.length, { done: true, success: false });
  if (variant === "grocery") {
    const [caller, snapshot] = commands;
    const guard = { ...change, fields: { updatedAt: { type: "TIMESTAMP", value: 1750000000000 } } };
    commands.splice(
      0,
      commands.length,
      caller,
      snapshot,
      caller,
      {
        path: "shared/records/modify",
        body: {
          atomic: true,
          zoneID,
          operations: [operations[1], { operationType: "update", record: guard }],
        },
      },
      caller,
      snapshot,
      { done: true, success: true },
    );
  }
  if (variant === "conflict") {
    const retry = structuredClone(commands.slice(0, 6));
    retry[5].body.operations[0].record.recordChangeTag = "owner-edit";
    commands.splice(6, 0, ...retry);
  }
  if (exit) {
    commands.splice(
      0,
      commands.length,
      { path: "public/users/caller", body: {} },
      leaving
        ? { path: "shared/household/leave", body: { zoneID } }
        : { path: "shared/changes/zone", body: { zones: [{ zoneID }] } },
      ...(!leaving ? [{ path: "public/users/caller", body: {} }] : []),
      { done: true, success: true, reopen: true },
      ...(exit === "changed"
        ? [{ done: true, success: false }]
        : [
            { sequence: 1, path: "public/users/caller", body: {} },
            { sequence: 2, path: "private/changes/zone", body: { zones: [{ zoneID: privateZone }] } },
            ...(exit === "missing"
              ? [{ done: true, success: false }]
              : [
                  {
                    sequence: 3,
                    path: "private/records/modify",
                    body: { zoneID: privateZone, atomic: true, operations },
                  },
                  { done: true, success: true },
                ]),
          ]),
    );
  }
  if (exit === "removed-local") commands.splice(3, commands.length, { done: true, success: true });
  if (exit?.startsWith("access-")) commands.splice(2, commands.length, { done: true, success: false });
  const remoteRemoval = removal === "remote";
  const succeeded = remoteRemoval || ["development", "production"].includes(removal);
  if (removal) {
    commands.splice(
      0,
      commands.length,
      { path: "public/users/caller", body: {} },
      { path: "private/changes/zone", body: { zones: [{ zoneID: privateZone }] } },
      { path: "public/users/caller", body: {} },
      ...(remoteRemoval ? [] : [{ path: "private/household/remove", body: { zoneID: privateZone } }]),
      { done: true, success: succeeded },
    );
  }
  let testItem;
  const canCreate = setup === "development" || setup === "production";
  if (setup) {
    const create = {
      path: "private/household/create",
      body: { zoneID: privateZone },
    };
    commands.splice(
      0,
      commands.length,
      { path: "public/users/caller", body: {} },
      create,
      ...(canCreate
        ? [
            {
              path: "private/changes/zone",
              body: { zones: [{ zoneID: privateZone }] },
            },
            create,
            {
              path: "private/records/modify",
              body: { zoneID: privateZone, atomic: true, operations },
            },
            {
              path: "private/photos/stage",
              body: { digest, data: image.toString("base64") },
            },
          ]
        : []),
      { done: true, success: canCreate },
    );
  }
  page.on("pageerror", (e) => errors.push(e.message));
  await page.context().route("**/*", async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    if (
      url.origin === origin &&
      [
        "/",
        "/style.css",
        "/app.mjs",
        "/native.mjs",
        "/probe.mjs",
        "/site.mjs",
        "/port.mjs",
        "/owner.mjs",
        "/manage.mjs",
      ].includes(url.pathname)
    ) {
      return route.fulfill({
        headers: policy,
        path: hosted
          ? join(site, url.pathname === "/" ? "index.html" : url.pathname)
          : new URL("." + (url.pathname === "/" ? "/index.html" : url.pathname), import.meta.url).pathname,
        contentType:
          url.pathname === "/" ? "text/html" : url.pathname.endsWith(".css") ? "text/css" : "text/javascript",
      });
    }
    if (url.href === popup)
      return route.fulfill({
        contentType: "text/html",
        body: '<script>opener.postMessage({ckSession:"fixture"},"' + origin + '");window.close()</script>',
      });
    if (url.href === "https://cdn.apple-cloudkit.com/ck/2/cloudkit.js")
      return process.env.CLOUDKIT_SDK
        ? route.fulfill({
            path: process.env.CLOUDKIT_SDK,
            contentType: "text/javascript",
          })
        : route.continue();
    if (url.href === "http://127.0.0.1:" + pair) {
      const message = request.postDataJSON();
      messages.push(message);
      const sequence = messages.length;
      return route.fulfill({
        headers,
        json: { sequence, ...commands[sequence - 1] },
      });
    }
    if (url.href === photo.value.downloadURL)
      return route.fulfill({ headers, body: pixel ? pixel.photo() : image, contentType: "image/jpeg" });
    if (url.href === "https://test.icloud-content.com/upload") {
      if (pixel) pixel.upload(request.postDataBuffer());
      else if (request.postDataBuffer().includes(image)) uploads++;
      return route.fulfill({
        headers,
        json: { singleFile: { fileChecksum: "receipt" } },
      });
    }
    const prefix = "/database/1/" + containerIdentifier + "/" + environment + "/";
    if (url.hostname !== "api.apple-cloudkit.com" || !url.pathname.startsWith(prefix)) {
      errors.push("Unexpected origin or path " + url.pathname);
      return route.abort();
    }
    const path = url.pathname.slice(prefix.length);
    const body = request.postDataJSON() || {};
    calls.push({ path, body });
    switch (path) {
      case "public/users/caller":
        if (!url.searchParams.has("ckWebAuthToken"))
          return route.fulfill({
            headers,
            status: 401,
            json: {
              serverErrorCode: "AUTHENTICATION_REQUIRED",
              redirectURL: popup,
            },
          });
        if (
          pixel?.switched() ||
          (variant === "invite-lost-account" && calls.some((c) => c.path === "shared/zones/lookup")) ||
          (variant === "page-switch" && calls.some((c) => c.path === "shared/changes/zone")) ||
          (variant === "receipt-switch" && calls.some((c) => c.path === "shared/records/modify"))
        )
          return route.fulfill({ headers, json: { userRecordName: "another-account" } });
        if (
          removal === "other-account" &&
          calls.filter((c) => c.path === "private/changes/zone").length === 2
        )
          return route.fulfill({ headers, json: { userRecordName: "another-owner" } });
        if (setup === "changed" && calls.some((call) => call.path === "private/zones/lookup"))
          return route.fulfill({
            headers,
            json: { userRecordName: "different-person" },
          });
        if (exit === "access-changed" && calls.some((call) => call.path === "shared/zones/lookup"))
          return route.fulfill({ headers, json: { userRecordName: "different-person" } });
        if (exit === "changed" && calls.some((call) => call.path === "shared/records/modify"))
          return route.fulfill({ headers, json: { userRecordName: "different-person" } });
        return route.fulfill({
          headers,
          json: { userRecordName: ownerAction ? "test-owner" : "test-guest" },
        });
      case "public/records/resolve":
        if (variant === "invite-lost-offline" && calls.filter((c) => c.path === path).length === 3)
          return route.abort("connectionreset");
        if (
          variant === "invite-own" ||
          (variant === "invite-changed" && calls.filter((c) => c.path === path).length > 1)
        )
          return route.fulfill({
            headers,
            json: {
              results: [
                {
                  ...share,
                  zoneID: {
                    ...zoneID,
                    ownerRecordName: variant === "invite-own" ? "test-guest" : "other-owner",
                  },
                },
              ],
            },
          });
        if (nativeInvite && variant !== "invite-open") {
          const renamed =
            (variant === "invite-renamed" && calls.filter((c) => c.path === path).length > 1) ||
            (variant === "invite-lost-renamed" && calls.some((c) => c.path === "public/records/accept"));
          const fields = {
            "cloudkit.title": {
              type: "STRING",
              value: renamed ? "New title" : "  Sam’s <b>kitchen</b>\u202e",
            },
          };
          return route.fulfill({
            headers,
            json: { results: [{ ...share, share: { ...share.share, fields } }] },
          });
        }
        return route.fulfill({ headers, json: { results: [share] } });
      case "public/records/accept":
        if (variant === "invite-lost-network") return route.abort("connectionreset");
        if (lost) return route.fulfill({ headers, json: { results: [] } });
        return route.fulfill({ headers, json: { results: [share] } });
      case "private/zones/lookup": {
        const current = { zoneID: privateZone };
        if (setup !== "existing")
          current.serverErrorCode = setup === "deleted" ? "USER_DELETED_ZONE" : "ZONE_NOT_FOUND";
        return route.fulfill({ headers, json: { zones: [current] } });
      }
      case "private/zones/modify":
        if (removal)
          return route.fulfill({
            headers,
            json: { zones: [{ zoneID: privateZone, deleted: removal !== "uncertain" }] },
          });
        return route.fulfill({
          headers,
          json: { zones: [{ zoneID: privateZone }] },
        });
      case "private/changes/zone":
        if (removal) {
          const cursor = body.zones[0].syncToken;
          const records = cursor
            ? removal === "changed"
              ? [change]
              : []
            : [
                {
                  recordName: name,
                  recordType: "PantryItem",
                  recordChangeTag: "one",
                  fields: { name: { type: "STRING", value: marker } },
                },
                {
                  ...share.share,
                  recordChangeTag: "share",
                  fields: { secret: { type: "STRING", value: "hidden" } },
                },
              ];
          const page = remoteRemoval
            ? { zoneID: privateZone, serverErrorCode: "USER_DELETED_ZONE" }
            : { zoneID: privateZone, syncToken: "latest", records, moreComing: false };
          return route.fulfill({ headers, json: { zones: [page] } });
        }
        if (setup)
          return route.fulfill({
            headers,
            json: {
              zones: [
                {
                  zoneID: privateZone,
                  moreComing: false,
                  records: setup === "race" ? [change] : testItem ? [testItem] : [],
                },
              ],
            },
          });
        if (exit === "missing")
          return route.fulfill({
            headers,
            json: { zones: [{ zoneID: privateZone, serverErrorCode: "ZONE_NOT_FOUND" }] },
          });
        return route.fulfill({
          headers,
          json: {
            zones: [
              {
                zoneID: privateZone,
                moreComing: false,
                records: [
                  ...(personal
                    ? [{ ...recipe, recordChangeTag: "v3", fields: { ...recipe.fields, photo } }]
                    : []),
                  {
                    recordName: name,
                    recordType: "PantryItem",
                    fields: { name: { type: "STRING", value: marker } },
                  },
                ],
              },
            ],
          },
        });
      case "private/records/lookup":
        return route.fulfill({
          headers,
          json: {
            records: [
              ownerShare ?? {
                recordName: share.share.recordName,
                serverErrorCode: "UNKNOWN_ITEM",
                reason: "No share",
              },
            ],
          },
        });
      case "private/records/modify": {
        if (setup) {
          testItem = {
            ...body.operations[0].record,
            recordChangeTag: "created",
          };
          return route.fulfill({ headers, json: { records: [testItem] } });
        }
        const next = (ownerShare?.participants ?? [ownerParticipant]).filter(
          (row) => !((action === "cancel" && row === invited) || (action === "remove" && row === accepted)),
        );
        if (action === "invite") next.push(addition);
        ownerShare =
          action === "stop"
            ? null
            : {
                ...share.share,
                zoneID: privateZone,
                publicPermission: "NONE",
                shortGUID: { value: "fixture_link" },
                recordChangeTag: "share-confirmed",
                participants: next,
              };
        return route.fulfill({
          headers,
          json: {
            records: [
              ownerShare ?? {
                recordName: share.share.recordName,
                deleted: true,
              },
            ],
          },
        });
      }
      case "shared/zones/lookup":
        if (lost || variant === "invite-open") {
          assert.deepEqual(body.zones, [zoneID]);
          const zone = { zoneID };
          if (variant === "invite-lost-other") zone.zoneID = { ...zoneID, ownerRecordName: "other-owner" };
          if (variant === "invite-lost-retry" && calls.filter((c) => c.path === path).length === 1)
            zone.serverErrorCode = "ZONE_NOT_FOUND";
          return route.fulfill({ headers, json: { zones: [zone] } });
        }
        if (!exit || leaving) throw new Error("Unexpected guest lookup");
        assert.deepEqual(body.zones, [zoneID]);
        if (exit === "access-active") return route.fulfill({ headers, json: { zones: [{ zoneID }] } });
        return route.fulfill({ headers, json: { zones: [{ zoneID, serverErrorCode: "ZONE_NOT_FOUND" }] } });
      case "shared/changes/zone":
        if (pixel) return route.fulfill({ headers, json: pixel.snapshot(body, zoneID) });
        if (exit && !leaving)
          return route.fulfill({ headers, json: { zones: [{ zoneID, serverErrorCode: "ZONE_NOT_FOUND" }] } });
        return route.fulfill({
          headers,
          json: {
            zones: [
              {
                zoneID,
                moreComing: variant === "page-switch",
                ...(variant === "page-switch" && { syncToken: "second-page" }),
                records: [
                  ...(variant === "grocery" ? groceries() : []),
                  ...(variant === "conflict"
                    ? [{ ...change, recordChangeTag: uploads ? "owner-edit" : "v1" }]
                    : []),
                  {
                    recordName: "0575BCD7-B4DA-4603-8171-E92D1F4D66C4",
                    recordType: "PantryItem",
                    recordChangeTag: "v3",
                    fields: {
                      name: { value: production ? "Peas" : marker, type: "STRING" },
                      photo,
                    },
                  },
                ],
              },
            ],
          },
        });
      case "shared/assets/upload":
        return route.fulfill({
          headers,
          json: { tokens: [{ url: "https://test.icloud-content.com/upload" }] },
        });
      case "shared/records/lookup":
        return route.fulfill({
          headers,
          json: {
            records: [
              {
                ...share.share,
                recordChangeTag: "share-v1",
                zoneID,
                participants: [
                  {
                    type: "OWNER",
                    userIdentity: { userRecordName: "test-owner", nameComponents: { givenName: "Sam" } },
                  },
                  { type: "PRIVATE_USER", userRecordName: "test-guest", acceptanceStatus: "ACCEPTED" },
                  {
                    type: "PRIVATE_USER",
                    userRecordName: "another-identity",
                    acceptanceStatus: "PENDING",
                    lookupInfo: { emailAddress: "hidden@example.org" },
                  },
                ],
              },
            ],
          },
        });
      case "shared/records/modify":
        if (pixel) {
          const json = pixel.modify(body, zoneID, photo);
          // Commit first. Let the real port deliver the page shutdown, then
          // release the delayed Apple reply after the session has ended.
          if (pixel.closeAfterWrite)
            await page.evaluate(() => window.dispatchEvent(new PageTransitionEvent("pagehide")));
          return route.fulfill({ headers, json });
        }
        if (variant === "mixed-receipt")
          return route.fulfill({
            headers,
            json: {
              records: [
                { ...change, recordChangeTag: "v4" },
                { recordName: remove, serverErrorCode: "CONFLICT" },
                { recordName: recipe.recordName, serverErrorCode: "ATOMIC_ERROR" },
              ],
            },
          });
        if (variant === "grocery")
          return route.fulfill({
            headers,
            json: {
              records: [
                { recordName: remove, serverErrorCode: "ATOMIC_ERROR" },
                {
                  recordName: name,
                  serverErrorCode: "SERVER_RECORD_CHANGED",
                  serverRecord: { ...change, zoneID },
                },
              ],
            },
          });
        if (variant === "conflict" && body.operations[0].record.recordChangeTag === "v1")
          return route.fulfill({
            headers,
            json: {
              records: [
                { recordName: remove, serverErrorCode: "ATOMIC_ERROR" },
                { recordName: name, serverErrorCode: "CONFLICT", serverRecord: { ...change, zoneID } },
                { recordName: recipe.recordName, serverErrorCode: "ATOMIC_ERROR" },
              ],
            },
          });
        if (leaving)
          return route.fulfill({
            headers,
            json: { records: [{ recordName: "cloudkit.zoneshare", deleted: true }] },
          });
        if (body.operations[0].record.recordName === secondRecipe.recordName)
          return route.fulfill({
            headers,
            json: {
              records: [
                { ...secondRecipe, recordChangeTag: "v6", fields: { ...secondRecipe.fields, photo } },
              ],
            },
          });
        return route.fulfill({
          headers,
          json: {
            records: [
              { ...change, recordChangeTag: "v4" },
              { recordName: remove, deleted: true },
              {
                ...recipe,
                recordChangeTag: "v5",
                fields: { ...recipe.fields, photo },
              },
            ],
          },
        });
      default:
        errors.push("Unexpected path " + path);
        return route.abort();
    }
  });
  try {
    if (pixel) {
      await pixel.run(page, origin);
      assert.deepEqual(errors, []);
      assert.equal(calls.filter((c) => c.path === "public/records/accept").length, pixel.first ? 1 : 0);
      assert.equal(calls.filter((c) => c.path === "shared/zones/lookup").length, pixel.lostAcceptance ? 1 : 0);
      await browser.close();
      return;
    }
    if (hosted) {
      await page.goto(origin + "/");
      await page.evaluate(
        ({ environment, commands, leaving, ownerAction, personal, exit, setup, removal, nativeInvite }) => {
          const pair = (name) => {
            const bus = new MessageChannel();
            // Chrome sends the port in an empty message, then the app's
            // start message arrives over that port.
            bus.port1.postMessage(
              JSON.stringify({
                protocol: "souschef.cloudkit.1",
                environment: name,
                mode: removal
                  ? removal === "remote"
                    ? "owner"
                    : "remove"
                  : setup
                    ? "create"
                    : exit && !leaving
                      ? "guest"
                      : personal
                        ? personal === "restore"
                          ? "restore"
                          : "personal"
                        : ownerAction
                          ? "manage"
                          : leaving
                            ? "leave"
                            : nativeInvite
                              ? "invite"
                              : "connect",
              }),
            );
            window.postMessage("", location.origin, [bus.port2]);
            return bus.port1;
          };
          window.pair = pair;
          pair("wrong").close();
          window.received = [];
          window.start = () => {
            const peer = pair(environment);
            let input = "";
            let parts;
            peer.onmessage = ({ data }) => {
              const [kind, n, p, last, chunk] = data.split(":");
              const index = Number(n);
              const part = Number(p);
              function send(i) {
                peer.postMessage(["sc1", index, i, Number(i === parts.length - 1), parts[i]].join(":"));
              }
              if (kind === "ok") return send(part + 1);
              if (kind !== "sc1" || index !== window.received.length) throw Error("Unexpected message");
              input += chunk;
              if (last === "0") return peer.postMessage(["ok", index, part].join(":"));
              window.received.push(JSON.parse(atob(input)));
              input = "";
              const reply =
                nativeInvite && index === 0
                  ? commands[0]
                  : { sequence: index + (nativeInvite ? 0 : 1), ...commands[index] };
              parts = btoa(JSON.stringify(reply)).match(/.{1,32768}/g);
              send(0);
            };
          };
        },
        { environment, commands, leaving, ownerAction, personal, exit, setup, removal, nativeInvite },
      );
      await page.evaluate(
        () => new Promise((r) => requestAnimationFrame(() => requestAnimationFrame(() => r()))),
      );
      assert.equal(await page.isVisible("#connect"), false);
      assert.equal(calls.length, 0);
      assert.equal(await page.isVisible("#return"), false);
      assert.equal(await page.getAttribute("#back", "href"), null);
      await page.evaluate(() => window.start());
      await page.click("#connect");
      assert.equal(await page.isVisible("#return"), false);
    } else {
      await page.goto(origin + "/#native=" + pair);
      await page.fill("#token", "fixture");
      await page.click("#start");
    }
    await page.click("#apple-sign-in-button .apple-auth-button");
    if (removal) {
      if (remoteRemoval) await page.click("#sync");
      else {
        await page.waitForSelector("#remove");
        assert.equal(await page.isVisible("#sync"), false);
        assert.equal(await page.isVisible("#invitation"), false);
        assert.equal(await page.isDisabled("#remove"), true);
        assert.equal(
          calls.some((c) => c.path.startsWith("private/")),
          false,
        );
        await page.check("#understand");
        await page.click("#remove");
      }
      await page.waitForFunction((count) => window.received.length >= count, remoteRemoval ? 4 : 5);
      const responses = await page.evaluate(() => window.received);
      assert.deepEqual(errors, []);
      assert.equal(responses[0].removing, remoteRemoval ? undefined : true);
      if (remoteRemoval) {
        assert.deepEqual(responses[2].response, { account: "test-guest", zoneID: privateZone, absent: true });
      } else {
        assert.equal(responses[2].response.zones[0].records.length, 1);
        assert.equal(
          responses[4].error,
          {
            changed: "KITCHEN_CHANGED",
            uncertain: "REMOVAL_UNCONFIRMED",
            "other-account": "ACCOUNT_CHANGED",
          }[removal],
        );
        if (succeeded) assert.equal(responses[4].response.removed, true);
      }
      await page.getByText(succeeded ? /offline copy is in Sous Chef/ : /didn’t finish/).waitFor();
      const writes = calls.filter((c) => c.path.endsWith("/modify"));
      assert.deepEqual(
        writes,
        ["development", "production", "uncertain"].includes(removal)
          ? [
              {
                path: "private/zones/modify",
                body: { operations: [{ operationType: "delete", zone: { zoneID: privateZone } }] },
              },
            ]
          : [],
      );
      assert.equal(calls.filter((c) => c.path === "private/zones/lookup").length, succeeded ? 1 : 0);
      assert.equal(uploads, 0);
      return;
    }
    if (setup) {
      await page
        .getByRole("button", {
          name: production ? "Create empty kitchen" : "Create test kitchen",
        })
        .waitFor();
      assert.equal(await page.isVisible("#invitation"), false);
      assert.equal(
        calls.some(({ path }) => path.startsWith("private/")),
        false,
      );
      await page.click("#sync");
      await page.waitForFunction(() => window.received.length >= 3);
      const answer = await page.evaluate(() => window.received[2]);
      assert.equal(
        answer.error,
        {
          existing: "KITCHEN_EXISTS",
          deleted: "USER_DELETED_ZONE",
          changed: "ACCOUNT_CHANGED",
          race: "SETUP_UNCONFIRMED",
        }[setup],
      );
      await page.getByText(canCreate ? /Kitchen created/ : /didn’t finish/).waitFor();
      const answers = await page.evaluate(() => window.received);
      assert.deepEqual(errors, []);
      assert.equal(answers[0].creating, true);
      assert.equal(answers[0].shared, false);
      assert.equal(answers[0].owner, "test-guest");
      const writes = calls.filter((c) => c.path.endsWith("/modify"));
      const privateCalls = calls.filter((c) => !c.path.startsWith("public/"));
      assert.deepEqual(privateCalls[0], {
        path: "private/zones/lookup",
        body: { zones: [privateZone] },
      });
      if (canCreate || setup === "race") {
        assert.deepEqual(writes[0], {
          path: "private/zones/modify",
          body: {
            operations: [{ operationType: "create", zone: { zoneID: privateZone } }],
          },
        });
      }
      if (!canCreate) {
        assert.equal(writes.length, setup === "race" ? 1 : 0);
        return;
      }
      assert.deepEqual(answer.response, {
        zoneID: privateZone,
        created: true,
        account: "test-guest",
      });
      assert.equal(answers[3].response.zones[0].records.length, production ? 0 : 1);
      assert.deepEqual(
        answers.slice(4).map((m) => m.error),
        Array(3).fill("INVALID_REQUEST"),
      );
      assert.equal(writes.length, production ? 1 : 2);
      if (!production) {
        assert.equal(writes[1].body.operations.length, 1);
        assert.equal(writes[1].body.operations[0].operationType, "create");
        assert.equal(testItem.recordType, "PantryItem");
        assert.equal(testItem.fields.name.value, marker);
      }
      assert.equal(uploads, 0);
      return;
    }
    if (personal) {
      if (personal === "restore") await page.getByText("Restore from this phone").waitFor();
      await page
        .getByRole("button", {
          name: personal === "restore" ? "Open existing kitchen" : "Preview my iCloud kitchen",
        })
        .waitFor();
      assert.equal(await page.isVisible("#invitation"), false);
      assert.equal(await page.isVisible("#leave"), false);
      await page.click("#sync");
      await page.getByText(/Preview ready/).waitFor();
      const answers = await page.evaluate(() => window.received);
      assert.deepEqual(errors, []);
      assert.equal(answers[0].personal, true);
      assert.equal(answers[0].shared, false);
      assert.equal(answers[0].owner, "test-guest");
      assert.equal(answers[2].response.zones[0].people, undefined);
      assert.equal(answers[2].response.zones[0].records[0].fields.photo.value, digest);
      assert.equal(answers[3].response.data, image.toString("base64"));
      assert.deepEqual(
        answers.slice(4).map((m) => m.error),
        Array(3).fill("INVALID_REQUEST"),
      );
      assert.deepEqual(
        calls.filter((c) => !c.path.startsWith("public/")).map((c) => c.path),
        ["private/changes/zone"],
      );
      assert.equal(uploads, 0);
      return;
    }
    if (ownerAction) {
      await page.locator("#recipient").waitFor();
      assert.equal(await page.isVisible("#sync"), false);
      assert.equal(await page.isVisible("#invitation"), false);
      const click = (name) => page.getByRole("button", { name, exact: true }).click();
      if (action === "invite") {
        if (ownerAction === "first") {
          await click("Choose from contacts");
          await click("new@example.org");
          assert.deepEqual(await page.evaluate(() => window.picker), {
            fields: ["tel", "email"],
            options: { multiple: false },
          });
          assert.equal(await page.inputValue("#recipient"), "new@example.org");
        } else await page.fill("#recipient", "new@example.org");
        await click("Review invitation");
      } else
        await click(
          {
            back: "Stop sharing",
            stop: "Stop sharing",
            remove: "Remove member",
            cancel: "Cancel invitation",
            resend: "Resend",
          }[action],
        );
      await page.getByRole("button", { name: "Go back" }).waitFor();
      assert.equal(
        calls.some((c) => c.path.endsWith("/modify")),
        false,
      );
      if (action === "back") {
        await click("Go back");
        await page.click("#cancel");
        await page.getByText(/Cancelled. Return/).waitFor();
      } else {
        await click(
          {
            invite: "Invite this person",
            stop: "Stop sharing with everyone",
            remove: "Remove member",
            cancel: "Cancel invitation",
            resend: "Get private link",
          }[action],
        );
        if (["invite", "resend"].includes(action)) {
          await page.getByRole("button", { name: "Copy private link" }).waitFor();
          assert.equal(await page.evaluate(() => window.sent), undefined);
          await click("Share invitation");
          assert.equal(
            await page.evaluate(() => window.sent.url),
            "https://souschefkitchen.app/join#fixture_link",
          );
        } else await page.getByText(/Household updated/).waitFor();
      }
      assert.doesNotMatch(JSON.stringify(calls), /15551234567/);
      messages.push(...(await page.evaluate(() => window.received)));
      assert.deepEqual(errors, []);
      assert.equal(messages[0].managing, true);
      assert.equal(messages[0].shared, false);
      assert.equal(
        calls.some((c) => c.path.startsWith("shared/")),
        false,
      );
      assert.doesNotMatch(
        JSON.stringify(messages),
        /fixture_link|share-original|share-confirmed|other-user-id/,
      );
      for (const c of calls.filter((c) => c.path === "private/records/lookup")) {
        assert.deepEqual(c.body.zoneID, privateZone);
        assert.deepEqual(c.body.records, [{ recordName: "cloudkit.zoneshare" }]);
      }
      const writes = calls.filter((c) => c.path === "private/records/modify");
      if (action === "back") {
        assert.equal(messages[1].error, "CANCELLED");
        assert.equal(writes.length, 0);
        return;
      }
      assert.equal(messages[2].response.confirmed, true);
      assert.equal(messages[2].response.action, action);
      assert.equal(messages[2].response.people.length, ownerShare?.participants.length ?? 1);
      if (action === "resend") {
        assert.equal(writes.length, 0);
        return;
      }
      assert.equal(writes.length, 1);
      const body = writes[0].body;
      assert.equal(body.atomic, true);
      assert.deepEqual(body.zoneID, privateZone);
      assert.equal(body.operations.length, 1);
      const op = body.operations[0];
      assert.equal(
        op.operationType,
        action === "stop" ? "delete" : ownerAction === "first" ? "create" : "update",
      );
      assert.equal(op.record.recordName, "cloudkit.zoneshare");
      assert.equal(op.record.recordChangeTag, ownerAction === "first" ? undefined : "share-original");
      if (action !== "stop") {
        assert.equal(op.record.publicPermission, "NONE");
        assert.equal(op.record.recordType, "cloudkit.share");
        assert.deepEqual(
          op.record.participants,
          ownerShare.participants.slice(1).map((p) => ({
            type: p.type,
            permission: p.permission,
            userIdentity: p === accepted ? { userRecordName: "other-user-id" } : p.userIdentity,
          })),
        );
      }
      return;
    }
    if (exit) {
      await page.locator("#return-option").waitFor();
      assert.equal(await page.isChecked("#reopen"), true);
      if (exit === "removed-local") await page.uncheck("#reopen");
      await page.click(leaving ? "#leave" : "#sync");
      if (exit === "removed-local" || exit.startsWith("access-")) {
        const removed = exit === "removed-local";
        await page.getByText(removed ? /Shared kitchen access ended/ : /Sync didn’t finish/).waitFor();
        const answers = await page.evaluate(() => window.received);
        assert.deepEqual(errors, []);
        assert.deepEqual(
          calls.map((c) => c.path).filter((path) => !path.startsWith("public/")),
          ["shared/changes/zone", "shared/zones/lookup"],
        );
        if (removed) {
          assert.equal(answers[0].reopen, undefined);
          assert.deepEqual(answers[2].response, { membershipEnded: true, account: "test-guest", zoneID });
          assert.deepEqual(answers[3].response, { userRecordName: "test-guest" });
        } else {
          assert.equal(answers[2].response, undefined);
          assert.equal(answers[2].error, exit === "access-changed" ? "ACCOUNT_CHANGED" : "ZONE_NOT_FOUND");
        }
        return;
      }
      const failed = exit === "missing" || exit === "changed";
      await page.getByText(failed ? /Couldn’t reopen/ : /Your personal kitchen is open/).waitFor();
      const answers = await page.evaluate(() => window.received);
      assert.deepEqual(errors, []);
      assert.equal(answers[0].reopen, true);
      assert.equal(answers[0].shared, true);
      if (leaving) assert.equal(answers[2].response.left, true);
      else {
        assert.deepEqual(answers[2].response, { membershipEnded: true, account: "test-guest", zoneID });
        assert.deepEqual(answers[3].response, { userRecordName: "test-guest" });
      }
      const requests = calls.map((call) => call.path).filter((path) => !path.startsWith("public/"));
      assert.deepEqual(requests, [
        "shared/changes/zone",
        ...(leaving ? ["shared/records/lookup", "shared/records/modify"] : ["shared/zones/lookup"]),
        ...(exit === "changed" ? [] : ["private/changes/zone"]),
      ]);
      const handshake = answers[leaving ? 3 : 4];
      assert.equal(handshake.sequence, 0);
      if (exit === "changed") assert.equal(handshake.error, "ACCOUNT_CHANGED");
      else {
        assert.equal(handshake.personal, true);
        assert.equal(handshake.shared, false);
        assert.equal(handshake.owner, "test-guest");
        assert.equal(answers.at(-1).error, failed ? "ZONE_NOT_FOUND" : "INVALID_REQUEST");
      }
      return;
    }
    if (leaving) {
      await page.locator("#leave").waitFor();
      assert.equal(await page.isVisible("#sync"), false);
      assert.equal(await page.isVisible("#invitation"), false);
      assert.equal(calls.filter((c) => c.path.startsWith("shared/")).length, 0);
      await page.uncheck("#reopen");
      await page.click("#leave");
      await page
        .getByText(/You left the household/)
        .first()
        .waitFor();
      messages.push(...(await page.evaluate(() => window.received)));
      assert.deepEqual(errors, []);
      assert.equal(messages[0].leaving, true);
      assert.equal(messages[0].reopen, undefined);
      assert.equal(messages[0].resume, true);
      assert.equal(messages[0].shared, true);
      assert.deepEqual(messages[2].response, { account: "test-guest", left: true, zoneID });
      const shared = calls.filter((c) => c.path !== "public/users/caller");
      assert.deepEqual(
        shared.map((c) => c.path),
        [...(production ? [] : ["shared/changes/zone"]), "shared/records/lookup", "shared/records/modify"],
      );
      const lookup = shared.at(-2).body;
      assert.deepEqual(lookup.zoneID, zoneID);
      assert.deepEqual(
        lookup.records.map((r) => r.recordName),
        ["cloudkit.zoneshare"],
      );
      const body = shared.at(-1).body;
      assert.equal(body.atomic, true);
      assert.deepEqual(body.zoneID, zoneID);
      assert.equal(body.operations.length, 1);
      const op = body.operations[0];
      assert.equal(op.operationType, "delete");
      assert.equal(op.record.recordName, "cloudkit.zoneshare");
      assert.equal(op.record.recordChangeTag, "share-v1");
      assert.ok(!JSON.stringify(messages).includes("share-v1"));
      return;
    }
    if (nativeInvite) {
      if (variant !== "invite-own") {
        await page.waitForSelector("#join");
        assert.equal(await page.isVisible("#sync"), false);
        assert.equal(await page.isVisible("#link"), false);
        assert.equal(await page.isChecked("#fresh"), true);
        if (variant === "invite" || lost) await page.check("#bring");
        assert.equal(await page.inputValue("#link"), "");
        assert.equal(
          await page.textContent("#kitchen"),
          variant === "invite-open" ? "Sous Chef kitchen" : "Sam’s <b>kitchen</b>",
        );
        assert.equal(await page.locator("#kitchen b").count(), 0);
        await page.setViewportSize({ width: 320, height: 720 });
        assert.equal(await page.evaluate(() => document.documentElement.scrollWidth), 320);
        assert.equal(page.url(), origin + "/");
        assert.doesNotMatch(await page.content(), /native_test_link/);
        assert.equal(calls.filter((c) => c.path === "public/records/resolve").length, 1);
        assert.ok(
          JSON.stringify(calls.find((c) => c.path === "public/records/resolve").body).includes(
            "native_test_link",
          ),
        );
        assert.equal(
          calls.some((c) => c.path === "public/records/accept" || c.path.startsWith("shared/")),
          false,
        );
        await page.click(
          variant === "invite-cancel" ? "#cancel" : variant === "invite-open" ? "#open" : "#join",
        );
        if (lost) {
          await page.waitForSelector("#recover");
          assert.equal(await page.isVisible("#join"), false);
          assert.equal(await page.isVisible("#open"), false);
          assert.equal(await page.isChecked("#bring"), true);
          assert.equal(await page.isDisabled("#bring"), true);
          assert.equal(await page.isVisible("#choices"), false);
          assert.match(await page.textContent("#choice"), /review what to copy/);
          assert.ok(
            await page.evaluate(() =>
              ["#recover", "#cancel"].every((id) => document.querySelector(id).getBoundingClientRect().bottom <= innerHeight),
            ),
          );
          assert.equal(await page.evaluate(() => document.documentElement.scrollWidth), 320);
          assert.doesNotMatch(await page.content(), /native_test_link/);
          assert.equal(await page.evaluate(() => window.received.length), 1);
          assert.equal(calls.filter((c) => c.path === "public/records/accept").length, 1);
          assert.equal(calls.some((c) => c.path.startsWith("shared/")), false);
          if (variant === "invite-lost-cancel") await page.click("#cancel");
          else {
            // A second attempt to activate the original button must be inert.
            await page.evaluate(() => document.getElementById("join").click());
            await page.click("#recover");
            if (["invite-lost-retry", "invite-lost-other", "invite-lost-offline"].includes(variant)) {
              await page.getByText(/Couldn’t verify access/).waitFor();
              assert.equal(await page.evaluate(() => window.received.length), 1);
              assert.equal(
                calls.filter((c) => c.path.startsWith("shared/")).length,
                variant === "invite-lost-offline" ? 0 : 1,
              );
              await page.click(variant === "invite-lost-other" ? "#cancel" : "#recover");
            }
          }
        }
      }
      await page.waitForFunction(() => window.received.length >= 2);
      const [request, answer] = await page.evaluate(() => window.received);
      assert.deepEqual(request, {
        sequence: 0,
        invitation: true,
        environment,
        zone: zoneID.zoneName,
        account: "test-guest",
      });
      const refused = ["invite-lost-cancel", "invite-lost-account", "invite-lost-renamed", "invite-lost-other"];
      if (refused.includes(variant)) {
        await checkReturn();
        assert.equal(
          answer.error,
          variant === "invite-lost-account" ? "ACCOUNT_CHANGED" :
            variant === "invite-lost-renamed" ? "INVALID_INVITATION" : "JOIN_UNCONFIRMED",
        );
        assert.equal(calls.filter((c) => c.path === "public/records/accept").length, 1);
        assert.equal(calls.some((c) => c.path.startsWith("shared/") && c.path !== "shared/zones/lookup"), false);
        assert.deepEqual(errors, []);
        return;
      }
      if (!lost && variant !== "invite" && variant !== "invite-open") {
        await checkReturn();
        assert.equal(
          answer.error,
          variant === "invite-cancel"
            ? "CANCELLED"
            : variant === "invite-own"
              ? "OWN_HOUSEHOLD"
              : "INVALID_INVITATION",
        );
        assert.equal(
          calls.some((c) => c.path === "public/records/accept" || c.path.startsWith("shared/")),
          false,
        );
        assert.deepEqual(errors, []);
        return;
      }
    } else {
      await page.fill(hosted ? "#link" : "#invite", "https://souschefkitchen.app/join#test_fixture");
      await page.click(hosted ? "#verify" : "#inspect");
      await page.click("#join");
      if (pasted) {
        await page.waitForSelector("#recover");
        assert.equal(await page.isVisible("#paste"), false);
        assert.equal(await page.isVisible("#sync"), false);
        assert.equal(await page.inputValue("#link"), "");
        assert.match(await page.textContent("#choice"), /local items will stay separate/);
        assert.equal(await page.evaluate(() => window.received.length), 0);
        await page.click("#recover");
      }
    }
    if (interruptedAt) {
      await page
        .getByText(/Sync didn’t finish/)
        .first()
        .waitFor({ timeout: 5000 });
      await checkReturn();
      const answers = await page.evaluate(() => window.received);
      assert.deepEqual(answers[interruptedAt], {
        sequence: interruptedAt,
        error: variant === "mixed-receipt" ? "UNCONFIRMED_WRITE" : "ACCOUNT_CHANGED",
      });
      assert.equal(answers.length, interruptedAt + 1);
      assert.equal(calls.filter((c) => c.path === "shared/changes/zone").length, 1);
      assert.equal(
        calls.filter((c) => c.path === "shared/records/modify").length,
        interruptedAt === 2 ? 0 : 1,
      );
      assert.deepEqual(errors, []);
      return;
    }
    await page
      .getByText(hosted ? /Kitchen synced/ : /Sync finished/)
      .first()
      .waitFor();
    if (hosted) {
      await checkReturn();
      messages.push(...(await page.evaluate(() => window.received)));
    }
    assert.deepEqual(errors, []);
    if (nativeInvite) {
      messages.shift();
      assert.equal(messages[0].reviewLocal, variant === "invite" || lost);
      assert.doesNotMatch(JSON.stringify(messages), /native_test_link/);
      const checks = variant === "invite-lost-retry" ? 2 : lost || variant === "invite-open" ? 1 : 0;
      assert.equal(calls.filter((c) => c.path === "shared/zones/lookup").length, checks);
      const resolutions = variant === "invite-lost-offline" ? 4 : lost ? 2 + checks : 2;
      assert.equal(calls.filter((c) => c.path === "public/records/resolve").length, resolutions);
    }
    if (pasted) {
      assert.equal(messages[0].reviewLocal, false);
      assert.equal(calls.filter((c) => c.path === "shared/zones/lookup").length, 1);
      assert.doesNotMatch(JSON.stringify(messages), /test_fixture/);
    }
    assert.equal(messages[0].environment, environment);
    assert.equal(messages[0].zone, zoneID.zoneName);
    assert.equal(
      calls.filter((c) => c.path === "public/records/accept").length,
      variant === "invite-open" ? 0 : 1,
    );
    assert.equal(messages[0].account, "test-guest");
    assert.equal(messages[1].response.userRecordName, "test-guest");
    if (variant === "grocery") {
      const writes = calls.filter((call) => call.path === "shared/records/modify");
      assert.equal(writes.length, 1);
      const { operations, atomic } = writes[0].body;
      assert.equal(atomic, true);
      assert.deepEqual(
        operations.map((op) => [op.operationType, op.record.recordName, op.record.recordChangeTag]),
        [
          ["delete", remove, "v2"],
          ["update", name, "v1"],
        ],
      );
      assert.deepEqual(operations[1].record.fields, {
        updatedAt: { type: "TIMESTAMP", value: 1750000000000 },
      });
      assert.equal(messages[2].response.zones[0].records[0].fields.checked.value, 0);
      assert.deepEqual(messages[4], { sequence: 4, error: "WRITE_CONFLICT" });
      const [checked, open] = messages[6].response.zones[0].records;
      assert.equal(checked.recordChangeTag, "checked");
      assert.equal(checked.fields.checked.value, 1);
      assert.equal(open.recordName, remove);
      assert.equal(open.fields.checked.value, 0);
      return;
    }
    if (variant === "conflict") {
      assert.deepEqual(messages[6], { sequence: 6, error: "WRITE_CONFLICT" });
      assert.equal(messages[8].response.zones[0].records[0].recordChangeTag, "owner-edit");
      assert.equal(messages[12].response.records[0].recordChangeTag, "v4");
      assert.equal(messages[15].response.records[0].recordChangeTag, "v6");
      assert.equal(calls.filter((c) => c.path === "shared/changes/zone").length, 2);
      const writes = calls.filter((c) => c.path === "shared/records/modify");
      assert.equal(writes.length, 3);
      assert.equal(writes[1].body.operations[0].record.recordChangeTag, "owner-edit");
      assert.equal(uploads, 3);
      assert.ok(!JSON.stringify(messages).includes("downloadURL"));
      return;
    }
    assert.equal(messages[2].response.zones[0].records[0].fields.photo.value, digest);
    assert.equal(messages[2].response.zones[0].moreComing, false);
    assert.deepEqual(messages[2].response.zones[0].people, [
      { owner: true, invited: false, me: false, name: "Sam" },
      { owner: false, invited: false, me: true },
      { owner: false, invited: true, me: false },
    ]);
    assert.doesNotMatch(JSON.stringify(messages), /share-v1|hidden@example|another-identity/);
    const lookup = calls.filter((c) => c.path === "shared/records/lookup");
    assert.equal(lookup.length, 1);
    assert.deepEqual(lookup[0].body.zoneID, zoneID);
    assert.deepEqual(lookup[0].body.records, [{ recordName: "cloudkit.zoneshare" }]);
    assert.equal(messages[6].response.records[0].recordChangeTag, "v4");
    assert.equal(messages[6].response.records[1].deleted, true);
    assert.equal(messages[3].response.data, image.toString("base64"));
    assert.equal(messages[4].response.digest, digest);
    assert.equal(messages[6].response.records[2].fields.photo.value, digest);
    assert.ok(!JSON.stringify(messages).includes("downloadURL"));
    assert.equal(uploads, 2);
    assert.equal(messages[9].response.records[0].recordChangeTag, "v6");
    assert.equal(messages[9].response.records[0].fields.photo.value, digest);
    assert.equal(calls.filter((c) => c.path === "shared/records/modify").length, 2);
    const body = calls.find((c) => c.path === "shared/records/modify").body;
    assert.equal(body.atomic, true);
    assert.deepEqual(body.zoneID, zoneID);
    assert.deepEqual(
      body.operations.map((o) => o.operationType),
      ["update", "delete", "create"],
    );
    assert.equal(body.operations[2].record.fields.photo.value.fileChecksum, "receipt");
    assert.equal(body.operations[1].record.recordChangeTag, "v2");
  } catch (error) {
    t.diagnostic(
      JSON.stringify({
        calls: calls.map((c) => c.path),
        messages: hosted
          ? await page.evaluate(() => window.received?.map((m) => m.error || m.sequence))
          : messages.map((m) => m.error || m.sequence),
        errors,
        status: await page.textContent("#status"),
      }),
    );
    throw error;
  }
}
