import assert from "node:assert/strict";
import { test } from "node:test";
import { exchange, nativeEndpoint, nativeSync } from "./native.mjs";
import { marker } from "./probe.mjs";

const zoneID = { zoneName: "SousChefAndroidTest", ownerRecordName: "owner" };
const id = "557A6215-15B5-4A91-9A52-10513D80D702";
const item = {
  recordType: "ShoppingItem",
  recordName: id,
  recordChangeTag: "1",
  fields: { checked: { value: 1, type: "INT64" } },
};
const fixture = {
  recordType: "PantryItem",
  fields: {
    name: { value: marker },
    other: { type: "ASSET", value: { downloadURL: "secret" } },
  },
};

test("pairing endpoints are restricted to a nonce on the phone", () => {
  assert.equal(
    nativeEndpoint("#native=45321/" + id.toLowerCase()),
    "http://127.0.0.1:45321/" + id.toLowerCase(),
  );
  for (const target of ["https://example.com", "12/abc", "70000/" + id, "44321/" + id + "?x"])
    assert.equal(nativeEndpoint("#native=" + target), null);
});

function container(records, writes) {
  return {
    fetchCurrentUserIdentity: async () => ({ userRecordName: "guest" }),
    sharedCloudDatabase: {
      fetchRecordZoneChanges: async () => ({
        zones: [{ zoneID, records, moreComing: false }],
      }),
      newRecordsBatch: (options) => {
        assert.deepEqual(options, { zoneID, atomic: true });
        return {
          update: (row) => writes.push(row),
          commit: async () => ({ records: writes }),
        };
      },
    },
  };
}

const fetchZone = {
  path: "shared/changes/zone",
  body: { zones: [{ zoneID }] },
};
const modify = {
  path: "shared/records/modify",
  body: {
    zoneID,
    atomic: true,
    operations: [{ operationType: "update", record: item }],
  },
};

test("browser bridge forwards the checked batch and strips photo URLs", async () => {
  const writes = [];
  const commands = [{ path: "public/users/caller" }, fetchZone, modify, { done: true, success: true }];
  const messages = [];
  await nativeSync(container([fixture], writes), "fixture", zoneID, async (_, data) => {
    messages.push(data);
    return { ...commands[data.sequence], sequence: data.sequence + 1 };
  });
  assert.equal(messages[0].owner, "owner");
  assert.equal(messages[1].response.userRecordName, "guest");
  assert.equal(messages[2].response.zones[0].records[0].fields.other, undefined);
  assert.deepEqual(messages[3].response.records[0].fields, item.fields);
  assert.deepEqual(writes, [item]);
});

test("missing marker, wrong scope, force updates and partial snapshots block writes", async () => {
  for (const [records, commands] of [
    [[], [fetchZone, modify]],
    [[fixture], [fetchZone, { ...modify, path: "private/records/modify" }]],
    [
      [fixture],
      [
        fetchZone,
        {
          ...modify,
          body: {
            ...modify.body,
            operations: [{ operationType: "forceUpdate", record: item }],
          },
        },
      ],
    ],
    [[fixture], [modify]],
  ]) {
    const writes = [];
    await assert.rejects(
      nativeSync(container(records, writes), "fixture", zoneID, async (_, data) => {
        if (data.sequence === commands.length) {
          assert.equal(data.error, "INVALID_REQUEST");
          return { done: true, success: false };
        }
        return { ...commands[data.sequence], sequence: data.sequence + 1 };
      }),
      /CHECK_PHONE/,
    );
    assert.deepEqual(writes, []);
  }
});

test("a returning guest checks the saved zone without resolving a revoked invitation", async () => {
  const api = container([], []);
  api.sharedCloudDatabase.fetchRecordZoneChanges = async () => ({
    zones: [{ zoneID, serverErrorCode: "ZONE_NOT_FOUND" }],
  });
  await assert.rejects(
    nativeSync(api, "fixture", "resume", async (_, data) => {
      if (!data.sequence) {
        assert.equal(data.resume, true);
        assert.equal(data.owner, undefined);
        return { ...fetchZone, sequence: 1 };
      }
      assert.equal(data.error, "ZONE_NOT_FOUND");
      return { done: true, success: false };
    }),
    /CHECK_PHONE/,
  );
});

test("the photo bridge rejects untrusted URLs, missing uploads, wrong hashes and oversized images", async () => {
  const invalid = {
    ...fixture,
    fields: {
      ...fixture.fields,
      photo: { type: "ASSET", value: { downloadURL: "https://evil.example/image.jpg" } },
    },
  };
  const missing = structuredClone(modify);
  missing.body.operations[0].record = {
    ...item,
    recordType: "Recipe",
    fields: { photo: { type: "ASSET", value: "0".repeat(64) } },
  };
  const stage = (data) => ({ path: "shared/photos/stage", body: { digest: "0".repeat(64), data } });
  for (const [rows, commands, reason] of [
    [[invalid], [fetchZone], "INVALID_PHOTO_URL"],
    [[fixture], [fetchZone, missing], "PHOTO_UNAVAILABLE"],
    [[fixture], [fetchZone, stage(btoa("image"))], "PHOTO_MISMATCH"],
    [[fixture], [fetchZone, stage("a".repeat(2_000_001))], "PHOTO_TOO_LARGE"],
    [[fixture], [stage("")], "INVALID_REQUEST"],
  ]) {
    const writes = [];
    await assert.rejects(
      nativeSync(container(rows, writes), "fixture", zoneID, async (_, data) => {
        if (data.sequence === commands.length) {
          assert.equal(data.error, reason);
          return { done: true, success: false };
        }
        return { ...commands[data.sequence], sequence: data.sequence + 1 };
      }),
      /CHECK_PHONE/,
    );
    assert.deepEqual(writes, []);
  }
});

test("the browser pins the signed-in account before pairing and rechecks it on submission", async () => {
  const writes = [];
  const api = container([fixture], writes);
  await assert.rejects(
    exchange(api, zoneID, () => assert.fail("Unexpected pairing"), "development", "other"),
    /ACCOUNT_CHANGED/,
  );
  await assert.rejects(
    exchange(api, zoneID, () => assert.fail("Unexpected pairing"), "production", "guest"),
    /INVALID_SESSION/,
  );
  const badZone = structuredClone(modify);
  badZone.body.operations[0].record.zoneID = { ...zoneID, ownerRecordName: "other" };
  for (const [command, code] of [
    [badZone, "UNEXPECTED_ZONE"],
    [modify, "ACCOUNT_CHANGED"],
  ]) {
    await assert.rejects(
      exchange(
        api,
        zoneID,
        async (message) => {
          if (message.sequence === 0) return { ...fetchZone, sequence: 1 };
          if (message.sequence === 1) {
            if (command === modify) api.fetchCurrentUserIdentity = async () => ({ userRecordName: "other" });
            return { ...command, sequence: 2 };
          }
          assert.equal(message.error, code);
          return { done: true, success: false };
        },
        "development",
        "guest",
      ),
      /CHECK_PHONE/,
    );
    assert.deepEqual(writes, []);
  }
});
