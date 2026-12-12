import { test } from "node:test";
import assert from "node:assert/strict";
import {
  containerIdentifier,
  inspect,
  inviteCode,
  join,
  marker,
  ownerTestZone,
  resolveOwnerZone,
  newItem,
  readKitchen,
  sendItem,
} from "./probe.mjs";

const zoneID = { zoneName: "Kitchen", ownerRecordName: "test-owner" };
const valid = {
  zoneID,
  containerIdentifier,
  environment: "development",
  databaseScope: "SHARED",
  share: { recordName: "cloudkit.zoneshare" },
};
const testMarker = { recordName: "marker", recordType: "PantryItem", fields: { name: { value: marker } } };
const read = (records) => async () => ({ zones: [{ zoneID, records }] });

test("matches only the two invitation formats used by iOS", () => {
  const code = "abc_DEF-123";
  for (const prefix of [
    "https://souschefkitchen.app/join#",
    "https://souschefkitchen.app/join/#",
    "https://www.icloud.com/share/",
  ]) {
    assert.equal(inviteCode(prefix + code), code);
  }
  for (const link of [
    "http://souschefkitchen.app/join#abc_DEF-123",
    "https://www.icloud.com.evil/share/abc_DEF-123",
    "https://souschefkitchen.app/join?x#abc_DEF-123",
    "https://souschefkitchen.app/join#short",
    "https://www.icloud.com/share/abc_DEF-123/extra",
  ]) {
    assert.throws(() => inviteCode(link), /INVALID_INVITE/);
  }
});

test("fails closed before accepting production, private, unrelated or changed shares", async () => {
  let accepts = 0;
  for (const change of [
    { environment: "production" },
    { databaseScope: "PRIVATE" },
    { containerIdentifier: "another" },
    { share: { recordName: "root" } },
    { zoneID: { zoneName: "Kitchen" } },
    { zoneID: { ...zoneID, zoneName: "Other" } },
    { zoneID: { ...zoneID, ownerRecordName: "other" } },
  ]) {
    const container = {
      fetchRecordInfos: async () => ({ results: [{ ...valid, ...change }] }),
      acceptShares: async () => accepts++,
    };
    await assert.rejects(join(container, "code", zoneID), /NOT_DEVELOPMENT_KITCHEN|INVITATION_CHANGED/);
  }
  assert.equal(accepts, 0);
  await assert.rejects(
    inspect({ fetchRecordInfos: async () => ({ results: [valid, valid] }) }, "code"),
    /NOT_DEVELOPMENT_KITCHEN/,
  );
});

test("zone changes page forward and apply deletions and newer versions", async () => {
  const db = {
    fetchRecordZoneChanges: async ([request]) => {
      assert.deepEqual(request.zoneID, zoneID);
      const records = request.syncToken
        ? [
            { recordName: "item", deleted: true },
            { ...testMarker, recordChangeTag: "new" },
          ]
        : [testMarker, { ...testMarker, recordName: "item" }];
      return { zones: [{ zoneID, records, syncToken: "next", moreComing: !request.syncToken }] };
    },
  };
  assert.deepEqual(await readKitchen(db, zoneID), [{ ...testMarker, recordChangeTag: "new" }]);
});

test("no partial or wrong-owner snapshot is used", async () => {
  for (const response of [
    { zones: [{ zoneID, records: [testMarker], moreComing: true }] },
    { zones: [{ zoneID: { ...zoneID, ownerRecordName: "another" }, records: [testMarker] }] },
    { zones: [], errors: [{ serverErrorCode: "ZONE_NOT_FOUND" }] },
    { zones: [{ zoneID, records: [testMarker, { serverErrorCode: "ACCESS_DENIED" }] }] },
  ]) {
    await assert.rejects(readKitchen({ fetchRecordZoneChanges: async () => response }, zoneID));
  }
});

test("a queued write requires the marker to still be in the pantry", async () => {
  const db = { fetchRecordZoneChanges: read([{ ...testMarker, recordType: "ShoppingItem" }]) };
  await assert.rejects(sendItem(db, zoneID, newItem()), /TEST_MARKER_REQUIRED/);
});

test("retry after a lost response reads back the same UUID without recreating or unchecking it", async () => {
  const item = newItem();
  const records = [testMarker];
  let creates = 0;
  const db = {
    fetchRecordZoneChanges: read(records),
    newRecordsBatch: () => ({
      create: (record) => ({
        commit: async () => {
          creates++;
          records.push({ ...record, fields: { ...record.fields, checked: { value: 1 } } });
          throw new Error("NETWORK_ERROR");
        },
      }),
    }),
    fetchRecords: async () => ({ records: [records[1]] }),
  };
  await assert.rejects(sendItem(db, zoneID, item), /NETWORK_ERROR/);
  await sendItem(db, zoneID, item);
  assert.equal(creates, 1);
  assert.equal(records[1].fields.checked.value, 1);
  records[1].fields.name = { value: "different record" };
  await assert.rejects(sendItem(db, zoneID, item), /READBACK_FAILED/);
});

test("isolated test and regular kitchen invitations cannot cross between modes", async () => {
  const isolatedZone = { ...zoneID, zoneName: "SousChefAndroidTest" };
  let current = isolatedZone;
  let accepted = 0;
  const container = {
    fetchRecordInfos: async () => ({ results: [{ ...valid, zoneID: current }] }),
    acceptShares: async () => {
      accepted++;
      return {};
    },
  };
  await assert.rejects(inspect(container, "code"), /NOT_DEVELOPMENT_KITCHEN/);
  const zone = await inspect(container, "code", true);
  assert.deepEqual(zone, isolatedZone);
  current = zoneID;
  await assert.rejects(inspect(container, "code", true), /NOT_DEVELOPMENT_KITCHEN/);
  await assert.rejects(join(container, "code", zone, true), /NOT_DEVELOPMENT_KITCHEN/);
  assert.equal(accepted, 0);
  current = isolatedZone;
  await join(container, "code", zone, true);
  assert.equal(accepted, 1);
});

test("the private owner check requests only the isolated zone and rejects other results", async () => {
  assert.deepEqual(ownerTestZone, { zoneName: "SousChefAndroidTest" });
  assert.ok(Object.isFrozen(ownerTestZone));
  const db = {
    fetchRecordZoneChanges: async ([request]) => {
      assert.deepEqual(request.zoneID, ownerTestZone);
      return { zones: [{ zoneID, records: [testMarker] }] };
    },
  };
  await assert.rejects(readKitchen(db, ownerTestZone), /UNEXPECTED_ZONE/);
});

test("owner lookup stays in the test zone and checks the signed-in owner", async () => {
  const explicit = { ...ownerTestZone, ownerRecordName: "me" };
  const lookup = (zoneID) => ({
    fetchRecordZones: async () => ({ zones: [{ zoneID }] }),
  });
  assert.deepEqual(await resolveOwnerZone(lookup(explicit), "me"), explicit);
  await assert.rejects(resolveOwnerZone(lookup(zoneID), "me"), /UNEXPECTED_ZONE/);
  await assert.rejects(resolveOwnerZone(lookup(explicit), "other"), /UNEXPECTED_OWNER/);
  await assert.rejects(resolveOwnerZone(lookup(explicit)), /MISSING_OWNER_IDENTITY/);
  const requests = [];
  const db = {
    fetchRecordZones: async ([zone]) => {
      requests.push(zone);
      if (requests.length === 1) throw { serverErrorCode: "ZONE_NOT_FOUND" };
      return { zones: [{ zoneID: ownerTestZone }] };
    },
  };
  assert.equal(await resolveOwnerZone(db, "me"), ownerTestZone);
  assert.deepEqual(requests, [explicit, ownerTestZone]);
});
