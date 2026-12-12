// Runs the actual CloudKit JS SDK, with both the Apple service and the
// native phone endpoint intercepted. No account or test household required.
import { createHash } from "node:crypto";
import { createRequire } from "node:module";
import assert from "node:assert/strict";
import { test } from "node:test";
import { containerIdentifier, marker } from "./probe.mjs";
const { chromium, devices } = createRequire(import.meta.url)("playwright");

test("a paired browser passes the complete Apple SDK snapshot and tagged operations to Android", async (t) => {
  const browser = await chromium.launch();
  t.after(() => browser.close());
  const page = await browser.newPage(devices["Pixel 7"]);
  page.setDefaultTimeout(8000);
  const errors = [];
  const calls = [];
  const messages = [];
  const origin = "https://localhost:8794";
  const popup = "https://sign-in.invalid/fixture";
  const headers = {
    "access-control-allow-origin": origin,
    "access-control-allow-credentials": "true",
  };
  const zoneID = {
    zoneName: "SousChefAndroidTest",
    ownerRecordName: "test-owner",
  };
  const share = {
    zoneID,
    containerIdentifier,
    environment: "development",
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
  const image = Buffer.from("test-image");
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
  let uploaded = false;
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
  const commands = [
    { path: "public/users/caller", body: {} },
    {
      path: "shared/changes/zone",
      body: {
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
    { done: true, success: true },
  ];
  page.on("pageerror", (e) => errors.push(e.message));
  await page.context().route("**/*", async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    if (
      url.origin === origin &&
      ["/", "/style.css", "/app.mjs", "/native.mjs", "/probe.mjs"].includes(url.pathname)
    ) {
      return route.fulfill({
        path: new URL("." + (url.pathname === "/" ? "/index.html" : url.pathname), import.meta.url).pathname,
        contentType:
          url.pathname === "/" ? "text/html" : url.pathname.endsWith(".css") ? "text/css" : "text/javascript",
      });
    }
    if (url.href === popup)
      return route.fulfill({
        contentType: "text/html",
        body: '<script>opener.postMessage({ckSession:"fixture"},"https://localhost:8794");window.close()</script>',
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
      return route.fulfill({ headers, body: image, contentType: "image/jpeg" });
    if (url.href === "https://test.icloud-content.com/upload") {
      uploaded = request.postDataBuffer().includes(image);
      return route.fulfill({
        headers,
        json: { singleFile: { fileChecksum: "receipt" } },
      });
    }
    const prefix = "/database/1/" + containerIdentifier + "/development/";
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
        return route.fulfill({
          headers,
          json: { userRecordName: "test-guest" },
        });
      case "public/records/resolve":
      case "public/records/accept":
        return route.fulfill({ headers, json: { results: [share] } });
      case "shared/changes/zone":
        return route.fulfill({
          headers,
          json: {
            zones: [
              {
                zoneID,
                moreComing: false,
                records: [
                  {
                    recordName: "0575BCD7-B4DA-4603-8171-E92D1F4D66C4",
                    recordType: "PantryItem",
                    recordChangeTag: "v3",
                    fields: {
                      name: { value: marker, type: "STRING" },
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
      case "shared/records/modify":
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
    await page.goto(origin + "/#native=" + pair);
    await page.fill("#token", "fixture");
    await page.click("#start");
    await page.click("#apple-sign-in-button .apple-auth-button");
    await page.fill("#invite", "https://souschefkitchen.app/join#test_fixture");
    await page.click("#inspect");
    await page.click("#join");
    await page
      .getByText(/Sync finished/)
      .first()
      .waitFor();
    assert.deepEqual(errors, []);
    assert.equal(messages[0].account, "test-guest");
    assert.equal(messages[1].response.userRecordName, "test-guest");
    assert.equal(messages[2].response.zones[0].records[0].fields.photo.value, digest);
    assert.equal(messages[2].response.zones[0].moreComing, false);
    assert.equal(messages[6].response.records[0].recordChangeTag, "v4");
    assert.equal(messages[6].response.records[1].deleted, true);
    assert.equal(messages[3].response.data, image.toString("base64"));
    assert.equal(messages[4].response.digest, digest);
    assert.equal(messages[6].response.records[2].fields.photo.value, digest);
    assert.ok(!JSON.stringify(messages).includes("downloadURL"));
    assert.ok(uploaded);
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
        calls,
        messages,
        errors,
        status: await page.textContent("#status"),
      }),
    );
    throw error;
  }
});
