// Optional integration test. Use the actual Apple SDK but intercept every
// database request before it can leave Chromium. No credentials required.
import { createRequire } from "node:module";
import { test } from "node:test";
import assert from "node:assert/strict";
import { containerIdentifier, marker } from "./probe.mjs";
const { chromium, devices } = createRequire(import.meta.url)("playwright");

test("mobile Chromium: CloudKit JS database flow with simulated Apple responses", async (t) => {
  const browser = await chromium.launch();
  t.after(() => browser.close());
  const page = await browser.newPage(devices["Pixel 7"]);
  page.setDefaultTimeout(6000);
  const errors = [];
  page.on("pageerror", (e) => errors.push(e.message));
  const owner = process.env.PROBE_OWNER === "1";
  const isolated = process.env.PROBE_ISOLATED === "1";
  const zoneID = owner
    ? { zoneName: "SousChefAndroidTest", ownerRecordName: "test-user" }
    : {
        zoneName: isolated ? "SousChefAndroidTest" : "Kitchen",
        ownerRecordName: "test-owner",
      };
  const scope = owner ? "private" : "shared";
  const share = {
    zoneID,
    containerIdentifier,
    environment: "development",
    databaseScope: "SHARED",
    share: { recordName: "cloudkit.zoneshare", recordType: "cloudkit.share" },
  };
  let missing = owner;
  let revoked = false,
    accepted = false,
    writes = 0;
  const records = [
    { recordName: "pantry", recordType: "PantryItem", fields: { name: { value: marker } } },
    {
      recordName: "recipe",
      recordType: "Recipe",
      fields: {
        title: { value: "Test soup" },
        photo: { value: { downloadURL: "https://test.icloud-content.com/asset/${f}" } },
      },
    },
  ];
  const requests = [];
  const headers = {
    "access-control-allow-origin": "http://localhost:8794",
    "access-control-allow-credentials": "true",
  };
  const popup = "https://sign-in.invalid/fixture";
  await page.context().route("**/*", async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    if (process.env.CLOUDKIT_SDK && url.href === "https://cdn.apple-cloudkit.com/ck/2/cloudkit.js")
      return route.fulfill({ path: process.env.CLOUDKIT_SDK, contentType: "text/javascript" });
    if (url.href === popup) {
      return route.fulfill({
        contentType: "text/html",
        body: '<script>opener.postMessage({ckSession:"test-session"},"http://localhost:8794"); window.close()</script>',
      });
    }
    if (
      url.origin === "http://localhost:8794" ||
      url.href === "https://cdn.apple-cloudkit.com/ck/2/cloudkit.js"
    )
      return route.continue();
    if (url.href === "https://test.icloud-content.com/asset/photo.jpg") {
      return route.fulfill({
        contentType: "image/png",
        body: Buffer.from(
          "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jRZkAAAAASUVORK5CYII=",
          "base64",
        ),
      });
    }
    const prefix = "/database/1/" + containerIdentifier + "/development/";
    if (url.hostname !== "api.apple-cloudkit.com" || !url.pathname.startsWith(prefix)) {
      errors.push("Unexpected request " + url.pathname);
      return route.abort();
    }
    const endpoint = url.pathname.slice(prefix.length);
    const body = request.postDataJSON() || {};
    requests.push(endpoint);
    let json;
    switch (endpoint) {
      case "public/users/caller":
        if (!url.searchParams.has("ckWebAuthToken")) {
          return route.fulfill({
            headers,
            status: 401,
            json: { serverErrorCode: "AUTHENTICATION_REQUIRED", redirectURL: popup },
          });
        }
        json = { userRecordName: "test-user" };
        break;
      case "public/records/resolve":
      case "public/records/accept":
        assert.deepEqual(body.shortGUIDs, [{ value: "Test_code-123" }]);
        if (endpoint.endsWith("accept")) accepted = true;
        json = { results: [share] };
        break;
      case "private/zones/lookup":
        assert.ok(owner);
        assert.equal(body.zones.length, 1);
        assert.equal(body.zones[0].zoneName, zoneID.zoneName);
        if (!missing) assert.deepEqual(body.zones[0], zoneID);
        json = {
          zones: [missing ? { zoneID, serverErrorCode: "ZONE_NOT_FOUND" } : { zoneID }],
        };
        break;
      case scope + "/changes/zone":
        assert.equal(accepted, !owner);
        assert.deepEqual(body.zones[0].zoneID, zoneID);
        json = {
          zones: [
            revoked ? { zoneID, serverErrorCode: "ZONE_NOT_FOUND" } : { zoneID, records, moreComing: false },
          ],
        };
        break;
      case scope + "/records/modify": {
        assert.deepEqual(body.zoneID, zoneID);
        assert.equal(body.operations.length, 1);
        const { operationType, record } = body.operations[0];
        assert.equal(operationType, "create");
        assert.equal(record.recordType, "ShoppingItem");
        assert.equal(record.fields.checked.type, "INT64");
        assert.equal(record.fields.createdAt.type, "TIMESTAMP");
        assert.equal(record.fields.sourceRaw.value, "manual");
        assert.match(record.recordName, /^[A-F0-9-]{36}$/);
        records.push(record);
        writes++;
        json = { records: [record] };
        break;
      }
      case scope + "/records/lookup":
        assert.deepEqual(body.zoneID, zoneID);
        assert.deepEqual(body.records, [{ recordName: records.at(-1).recordName }]);
        json = { records: [records.at(-1)] };
        break;
      default:
        errors.push(endpoint);
        return route.abort();
    }
    return route.fulfill({ json, headers });
  });
  try {
    await page.goto("http://localhost:8794/" + (owner ? "#owner" : isolated ? "#isolated" : ""));
    if (owner) assert.equal(await page.innerText("h1"), "Owner sync test");
    else if (isolated) assert.equal(await page.innerText("header small"), "Isolated Android test");
    await page.fill("#token", "fixture-only");
    await page.click("#start");
    await page.click("#apple-sign-in-button .apple-auth-button");
    if (owner) {
      assert.equal(await page.locator("#invite").count(), 0);
      await page.locator("#status").filter({ hasText: "Test kitchen not found" }).waitFor();
      assert.equal(await page.isVisible("#write"), false);
      assert.equal(requests.includes("private/changes/zone"), false);
      missing = false;
      await page.click("#refresh");
    } else {
      await page.fill("#invite", "https://souschefkitchen.app/join#Test_code-123");
      await page.click("#inspect");
      await page.waitForSelector("#join");
      assert.equal(accepted, false);
      await page.click("#join");
    }
    await page.waitForSelector("#photo");
    assert.match(await page.innerText("#results"), /Test soup/);
    assert.equal(writes, 0);
    await page.context().setOffline(true);
    await page.click("#queue");
    await page.click("#send");
    await page.getByText("Offline.", { exact: false }).first().waitFor();
    assert.equal(writes, 0);
    await page.context().setOffline(false);
    await page.click("#send");
    await page
      .getByText(/Shopping item verified/)
      .first()
      .waitFor();
    await page.getByText(/Shopping \(1\)/).waitFor();
    assert.equal(writes, 1);
    records.at(-1).fields.checked.value = 1;
    await page.click("#refresh");
    await page.getByText(/✓ Android test/).waitFor();
    assert.equal(await page.evaluate(() => document.documentElement.scrollWidth > innerWidth), false);
    await page.click("#queue");
    revoked = true;
    await page.click("#send");
    await page
      .locator("#status")
      .filter({ hasText: /ZONE_NOT_FOUND/ })
      .first()
      .waitFor();
    assert.equal(writes, 1);
    assert.equal(await page.innerText("#results"), "");
    assert.equal(await page.innerText("#pending"), "");
    assert.equal(await page.isVisible("#photo"), false);
    if (owner) assert.equal(requests.some((r) => r.startsWith("public/records/")), false);
    assert.deepEqual(errors, []);
  } catch (error) {
    t.diagnostic(JSON.stringify({ requests, errors, status: await page.textContent("#status") }));
    throw error;
  }
});
