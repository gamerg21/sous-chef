// Test-only loopback relay. The browser and Android exchange unmodified
// start messages, frames and acknowledgements. Only Apple responses are fake.
import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { once, on } from "node:events";
import { createServer } from "node:net";
import { createInterface } from "node:readline";
import { marker } from "./probe.mjs";

async function relay(page, origin, socket, phase, interrupted, review, lostAcceptance) {
  const first = phase === "join";
  const lines = createInterface({ input: socket, crlfDelay: Infinity })[Symbol.asyncIterator]();
  const start = (await lines.next()).value;
  assert.deepEqual(JSON.parse(start), {
    protocol: "souschef.cloudkit.1",
    environment: "development",
    mode: first ? "invite" : "guest",
  });
  await page.goto(origin + "/");
  await page.exposeFunction("deliverToAndroid", (message) => {
    assert.equal(typeof message, "string");
    socket.write(message + "\n");
  });
  await page.evaluate((start) => {
    const channel = new MessageChannel();
    window.phone = channel.port1;
    window.phone.onmessage = (e) => window.deliverToAndroid(e.data);
    window.postMessage("", location.origin, [channel.port2]);
    window.phone.postMessage(start);
  }, start);
  async function pump() {
    for await (const line of lines) {
      if (line === "finished") return;
      await page.evaluate((frame) => window.phone.postMessage(frame), line);
    }
    throw new Error("Android closed early");
  }
  async function signIn() {
    await page.click("#connect");
    await page.click("#apple-sign-in-button .apple-auth-button");
    await page.click(first ? "#join" : "#sync");
    if (lostAcceptance) {
      await page.waitForSelector("#recover");
      assert.equal(await page.isVisible("#join"), false);
      await page.click("#recover");
    }
  }
  await Promise.all([pump(), signIn()]);
  const expected = phase === "phone-cancel" ? "Connection closed on your phone"
    : phase === "close-write" ? "Connection closed. Start again from Household."
    : review ? "Sync paused. Review " + review
    : interrupted ? "Sync didn’t finish" : "Kitchen synced";
  await page.getByText(expected).waitFor();
  const back = page.getByRole("link", { name: "Return to Sous Chef" });
  await back.waitFor();
  assert.equal(await back.getAttribute("href"), "intent://household/return#Intent;scheme=souschef;package=com.georgevina.souschef.debug;end");
  if (review) assert.doesNotMatch(await page.textContent("#status"), /Kitchen synced|Sync didn’t finish/);
}

const text = (value) => ({ type: "STRING", value });
const quantity = (value) => ({ type: "DOUBLE", value });

function steps(fields) {
  assert.equal(fields.stepsJSON.type, "BYTES");
  return JSON.parse(Buffer.from(fields.stepsJSON.value, "base64").toString());
}

function item(recordType, name, fields) {
  return {
    recordType,
    recordName: randomUUID().toUpperCase(),
    recordChangeTag: "v1",
    fields: { name: text(name), createdAt: { type: "TIMESTAMP", value: 1750000000000 }, ...fields },
  };
}

export async function pixelSessions(port, transfer) {
  assert.ok(Number.isInteger(port) && port >= 1024 && port <= 65535);
  const rice = item("PantryItem", "Rice", { quantity: quantity(500), unit: text("g") });
  const oats = item("ShoppingItem", "Oats", { checked: { type: "INT64", value: 0 } });
  const guard = item("PantryItem", marker, {});
  const rows = new Map([rice, oats].map((row) => [row.recordName, row]));
  let jpeg;
  const server = createServer();
  const connections = on(server, "connection", { signal: AbortSignal.timeout(120000) });
  server.listen(port, "127.0.0.1");
  await once(server, "listening");
  console.log("Ready for CloudBridgeDeviceTest");
  try {
    for (const phase of [
      "join",
      "page-switch",
      "interrupt",
      "recover",
      "receipt-switch",
      "confirm",
      "photo-switch",
      "photo-refresh",
      "restore",
      "checkout-review",
      "checkout-race",
      "checkout-keep",
      "amount-switch",
      "amount-review",
      "amount-recheck",
      "amount-confirm",
      "amount-readback",
      "recipe-merge",
      "recipe-switch",
      "recipe-review",
      "recipe-recheck",
      "recipe-confirm",
      "recipe-readback",
      "mixed-switch",
      "mixed-review",
      "mixed-confirm",
      "mixed-readback",
      "cook-switch",
      "cook-review",
      "cook-readback",
      "package-start",
      "package-update",
      "package-readback",
      "package-replace",
      "phone-cancel",
      "close-write",
      "close-confirm",
    ]) {
      const {
        value: [socket],
      } = await connections.next();
      socket.setTimeout(30000, () => socket.destroy());
      const interrupted = phase === "interrupt";
      const changed = phase.endsWith("-switch");
      if (phase === "photo-switch") {
        // Preserve the pixels but change the bytes and server version.
        const recipe = [...rows.values()].find((row) => row.recordType === "Recipe");
        recipe.recordChangeTag = "new-photo";
        jpeg = Buffer.concat([jpeg.subarray(0, 2), Buffer.from([255, 254, 0, 4, 65, 66]), jpeg.subarray(2)]);
      }
      const checkout = phase.startsWith("checkout-");
      const race = phase === "checkout-race";
      const amountReview = phase === "amount-review" || phase === "amount-recheck";
      const recipeReview = phase === "recipe-review" || phase === "recipe-recheck";
      const expectedRest = {
        "recipe-merge": "Rest.",
        "recipe-switch": "Rest 4 minutes.",
        "recipe-confirm": "Rest 5 minutes.",
        "mixed-switch": "Rest 6 minutes.",
        "mixed-confirm": "Rest 7 minutes.",
      }[phase];
      const cookWrite = phase === "cook-switch";
      const cookReview = phase === "cook-review";
      const recipeWrite = expectedRest !== undefined || cookWrite;
      const mixedWrite = recipeWrite && (phase.startsWith("mixed-") || cookWrite);
      const mixedReview = phase === "mixed-review";
      const review = race || phase === "checkout-review" ? "a purchase"
        : amountReview || mixedReview || cookReview ? "an amount" : recipeReview ? "recipe changes" : null;
      if (cookReview || phase === "cook-readback") {
        const stock = rows.get(rice.recordName);
        const recipe = [...rows.values()].find((row) => row.recordType === "Recipe");
        assert.equal(stock.fields.quantity.value, cookReview ? 160 : 130);
        assert.equal(stock.fields.notes.value, "Owner restocked");
        assert.equal(steps(recipe.fields)[1].text, "Rest 7 minutes.");
        assert.ok(recipe.fields.lastCookedAt.value > 0);
        assert.equal(recipe.recordChangeTag, "cook-switch");
        if (cookReview) {
          stock.fields.quantity = quantity(130);
          stock.recordChangeTag = "owner-after-cook";
        }
      }
      if (mixedReview || phase === "mixed-readback") {
        const stock = rows.get(rice.recordName);
        const recipe = [...rows.values()].find((row) => row.recordType === "Recipe");
        const list = steps(recipe.fields);
        assert.equal(stock.fields.quantity.value, mixedReview ? 220 : 210);
        assert.equal(list[1].text, mixedReview ? "Rest 6 minutes." : "Rest 7 minutes.");
        assert.equal(stock.fields.notes.value, "Owner restocked");
        if (mixedReview) {
          stock.recordChangeTag = "owner-rice";
          recipe.recordChangeTag = "owner-recipe";
          stock.fields.quantity = quantity(190);
          list[1].text = "Rest 9 minutes.";
          recipe.fields.stepsJSON.value = Buffer.from(JSON.stringify(list)).toString("base64");
        }
      }
      if (phase.startsWith("recipe-")) {
        const recipe = [...rows.values()].find((row) => row.recordType === "Recipe");
        const list = steps(recipe.fields);
        if (phase === "recipe-merge") {
          assert.deepEqual(list.map((step) => step.text), ["Mix."]);
          list.push({ id: randomUUID().toUpperCase(), text: "Rest." });
        } else if (phase === "recipe-switch") {
          assert.equal(list[1].text, "Rest.");
        } else if (recipeReview) {
          assert.equal(list[1].text, phase === "recipe-review" ? "Rest 4 minutes." : "Rest 10 minutes.");
          list[1].text = phase === "recipe-review" ? "Rest 10 minutes." : "Rest 15 minutes.";
        } else {
          assert.equal(list[1].text, recipeWrite ? "Rest 15 minutes." : "Rest 5 minutes.");
        }
        if (recipeReview || phase === "recipe-merge") {
          recipe.recordChangeTag = "owner-" + phase;
          recipe.fields.stepsJSON.value = Buffer.from(JSON.stringify(list)).toString("base64");
        }
      }
      if (amountReview) {
        const stock = rows.get(rice.recordName);
        assert.equal(stock.fields.quantity.value, phase === "amount-review" ? 275 : 225);
        stock.recordChangeTag = phase;
        stock.fields.quantity = quantity(phase === "amount-review" ? 225 : 175);
        stock.fields.notes = text("Owner restocked");
      }
      if (phase === "amount-readback") assert.equal(rows.get(rice.recordName).fields.quantity.value, 250);
      if (phase === "checkout-review") {
        const request = rows.get(oats.recordName);
        request.recordChangeTag = "three";
        request.fields.quantity = quantity(3);
        request.fields.unit = text("box");
        request.fields.checked.value = 0;
      }
      const stockWrites = { "receipt-switch": 325, confirm: 300, "amount-switch": 275, "amount-confirm": 250, "close-write": 115 };
      const packageUpdate = phase === "package-update";
      if (phase.startsWith("package-")) {
        const stock = rows.get(rice.recordName);
        if (phase !== "package-readback") stock.recordChangeTag = phase;
        if (packageUpdate) {
          stock.fields.notes = text("Reseal bag");
          stock.fields.foodFactsJSON = { type: "BYTES", value: Buffer.from('{"brand":"Old bag"}').toString("base64") };
        } else if (phase === "package-readback") {
          assert.equal(stock.fields.barcode.value, "96385074");
          assert.equal(stock.fields.foodFactsJSON, undefined);
        } else {
          stock.fields.barcode = text("049000028911");
        }
      }
      const stockOnly = Object.hasOwn(stockWrites, phase) || packageUpdate;
      const writing = interrupted || phase === "recover" || stockOnly || race || phase === "checkout-keep" || recipeWrite;
      let pages = 0,
        writes = 0,
        downloads = 0,
        uploads = 0;
      try {
        const lostAcceptance = phase === "join" && process.env.CLOUDKIT_PIXEL_LOST_ACCEPT === "1";
        await transfer({
          first: phase === "join",
          lostAcceptance,
          run: (page, origin) =>
            relay(page, origin, socket, phase, interrupted || changed, review, lostAcceptance),
          closeAfterWrite: phase === "close-write",
          switched: () =>
            (phase === "page-switch" && pages > 0) ||
            ((stockOnly || recipeWrite) && changed && writes > 0) ||
            (phase === "photo-switch" && downloads > 0),
          photo: () => {
            downloads++;
            return jpeg;
          },
          upload(data) {
            uploads++;
            const start = data.indexOf(Buffer.from([255, 216]));
            const end = data.lastIndexOf(Buffer.from([255, 217]));
            assert.ok(start >= 0 && end - start > 32768);
            const bytes = data.subarray(start, end + 2);
            if (jpeg) assert.deepEqual(bytes, jpeg);
            jpeg = bytes;
          },
          snapshot(body, zoneID) {
            const [request] = body.zones;
            assert.deepEqual(request.zoneID, zoneID);
            const first = pages++ % 2 === 0;
            assert.equal(request.syncToken, first ? undefined : "next");
            return {
              zones: [
                {
                  zoneID,
                  moreComing: first,
                  syncToken: first ? "next" : "end",
                  records: first ? [guard] : Array.from(rows.values()),
                },
              ],
            };
          },
          modify(body, zoneID, photo) {
            assert.ok(writing && ++writes === 1 && pages === 2);
            assert.equal(uploads, stockOnly || checkout || recipeWrite ? 0 : 1);
            assert.deepEqual(body.zoneID, zoneID);
            assert.equal(body.atomic, true);
            if (recipeWrite) {
              assert.equal(body.operations.length, mixedWrite ? 2 : 1);
              const { operationType, record } = body.operations.find((op) => op.record.recordType === "Recipe");
              const old = rows.get(record.recordName);
              assert.equal(operationType, "update");
              assert.equal(old.recordType, "Recipe");
              assert.equal(record.recordChangeTag, old.recordChangeTag);
              if (cookWrite) {
                assert.deepEqual(Object.keys(record.fields).sort(), ["lastCookedAt", "updatedAt"]);
                assert.equal(record.fields.lastCookedAt.type, "TIMESTAMP");
                assert.deepEqual(record.fields.updatedAt, record.fields.lastCookedAt);
              } else {
                assert.deepEqual(Object.keys(record.fields), ["stepsJSON"]);
                const [mix, rest] = steps(old.fields);
                assert.deepEqual(steps(record.fields), [
                  { ...mix, text: "Mix gently." },
                  { ...rest, text: expectedRest },
                ]);
              }
              old.fields = { ...old.fields, ...record.fields };
              old.recordChangeTag = phase;
              if (!mixedWrite) return { records: [old] };
              const stock = rows.get(rice.recordName);
              const update = body.operations.find((op) => op.record.recordName === rice.recordName);
              assert.equal(update.operationType, "update");
              assert.equal(update.record.recordChangeTag, stock.recordChangeTag);
              assert.deepEqual(Object.keys(update.record.fields).sort(), ["quantity", "updatedAt"]);
              assert.equal(update.record.fields.quantity.value, cookWrite ? 160 : changed ? 220 : 210);
              assert.doesNotMatch(JSON.stringify(body), /attemptedAmount|attemptedRecipe/);
              stock.fields = { ...stock.fields, ...update.record.fields };
              stock.recordChangeTag = phase;
              return { records: [old, stock] };
            }
            if (checkout) {
              const purchase = body.operations.find((op) => op.operationType === "create").record;
              assert.equal(purchase.recordType, "PantryItem");
              assert.equal(purchase.fields.name.value, "Oats");
              assert.equal(purchase.fields.quantity.value, 1);
              assert.ok(!rows.has(purchase.recordName));
              const request = rows.get(oats.recordName);
              if (race) {
                assert.equal(body.operations.length, 2);
                const removal = body.operations.find((op) => op.operationType === "delete").record;
                assert.equal(removal.recordName, oats.recordName);
                assert.equal(removal.recordChangeTag, "three");
                request.fields.quantity = quantity(4);
                request.recordChangeTag = "four";
                return {
                  records: [
                    { recordName: purchase.recordName, serverErrorCode: "ATOMIC_ERROR" },
                    {
                      recordName: oats.recordName,
                      serverErrorCode: "CONFLICT",
                      serverRecord: { ...request, zoneID },
                    },
                  ],
                };
              }
              assert.equal(body.operations.length, 1);
              assert.equal(request.fields.quantity.value, 4);
              const saved = { ...purchase, recordChangeTag: "stocked" };
              rows.set(saved.recordName, saved);
              return { records: [saved] };
            }
            if (stockOnly) {
              // Both account switches follow a successful write. The first
              // sequence recovers automatically. The second needs review.
              assert.equal(body.operations.length, 1);
              const [{ operationType, record }] = body.operations;
              const before = rows.get(rice.recordName);
              assert.equal(operationType, "update");
              assert.equal(record.recordName, rice.recordName);
              assert.equal(record.recordChangeTag, before.recordChangeTag);
              if (packageUpdate) {
                assert.equal(record.fields.barcode.value, "96385074");
                assert.equal(record.fields.foodFactsJSON.value, null);
                assert.equal(record.fields.quantity, undefined);
              } else {
                assert.equal(record.fields.quantity.value, stockWrites[phase]);
              }
              assert.equal(record.attemptedAmount, undefined);
              assert.equal(record.fields.attemptedAmount, undefined);
              assert.equal(record.fields.notes, undefined);
              const saved = {
                ...record,
                fields: { ...before.fields, ...record.fields },
                recordChangeTag: phase,
              };
              if (packageUpdate) delete saved.fields.foodFactsJSON;
              rows.set(record.recordName, saved);
              return { records: [saved] };
            }
            assert.equal(body.operations.length, 3);
            const saved = body.operations.map(({ operationType, record }) => {
              const old = rows.get(record.recordName);
              assert.equal(operationType, old ? "update" : "create");
              assert.equal(record.recordChangeTag, old?.recordChangeTag);
              const fields = { ...old?.fields, ...record.fields };
              if (old === rice) {
                assert.equal(fields.quantity.value, interrupted ? 400 : 350);
                assert.equal(record.fields.notes, undefined);
              } else if (old === oats) {
                assert.equal(fields.checked.value, 1);
                assert.equal(fields.note?.value, interrupted ? undefined : "Steel cut");
              } else {
                assert.equal(record.recordType, "Recipe");
                assert.equal(fields.title.value, "Café 🍚");
                assert.equal(fields.photo.value.fileChecksum, "receipt");
                fields.photo = photo;
              }
              return { ...record, fields, recordChangeTag: "saved" };
            });
            if (interrupted) {
              // No write receipt. Another cook changes just the rice before
              // the next pull. Oats remain at v1, proving this batch missed.
              rice.recordChangeTag = "owner";
              rice.fields.quantity = quantity(450);
              rice.fields.notes = text("Owner edit");
              return { records: [] };
            }
            for (const row of saved) rows.set(row.recordName, row);
            return { records: saved };
          },
        });
        assert.equal(pages, phase === "phone-cancel" ? 0 : phase === "page-switch" ? 1 : race ? 4 : 2);
        assert.equal(writes, Number(writing));
        assert.equal(uploads, Number(writing && !stockOnly && !checkout && !recipeWrite));
        // Always verify write receipts. No GET for unchanged photos on
        // either subsequent stock update, even across a database reopen.
        const fetch = ["recover", "photo-switch", "photo-refresh", "restore"].includes(phase);
        // A changed recipe tag requires a fresh photo check. Updating only
        // the instructions also verifies the photo returned on the receipt.
        const changedRecipe = recipeReview || mixedReview || cookReview || phase === "recipe-merge";
        assert.equal(downloads, Number(fetch || changedRecipe) + Number(recipeWrite), phase);
        console.log("Verified", phase, "photo downloads", downloads);
        socket.end("complete\n");
      } catch (error) {
        socket.destroy();
        throw error;
      }
    }
  } finally {
    await connections.return();
    server.close();
  }
}
