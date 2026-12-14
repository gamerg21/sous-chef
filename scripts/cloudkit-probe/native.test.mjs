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

test("closing during identity verification prevents a queued write or leave", async () => {
  for (const leaving of [false, true]) {
    const writes = [];
    const api = container([fixture, item], writes);
    let active = true;
    let interrupt = false;
    let checks = 0;
    api.fetchCurrentUserIdentity = async () => {
      if (interrupt && (!leaving || ++checks === 2)) active = false;
      return { userRecordName: "guest" };
    };
    api.sharedCloudDatabase.fetchRecords = async () => ({
      records: [{ recordName: "cloudkit.zoneshare", recordType: "cloudkit.share", recordChangeTag: "v1" }],
    });
    const leave = { path: "shared/household/leave", body: { zoneID } };
    const commands = leaving ? [leave] : [fetchZone, modify];
    const replies = [];
    const post = async (reply) => {
      replies.push(reply);
      const command = commands[reply.sequence];
      if (!command) return { done: true, success: false };
      interrupt = command !== fetchZone;
      return { sequence: reply.sequence + 1, ...command };
    };
    await assert.rejects(
      exchange(api, leaving ? "resume" : zoneID, post, "development", "guest", leaving,
        false, undefined, undefined, () => active),
      /CHECK_PHONE/,
    );
    assert.equal(active, false);
    assert.equal(replies.at(-1).error, "CANCELLED");
    assert.deepEqual(writes, []);
  }
});

test("reviews require a verified complete snapshot and never represent a successful sync", async () => {
  const run = (receipt, records = [fixture], commands = [fetchZone]) => {
    const api = container(records, []);
    return exchange(api, zoneID, async ({ sequence }) =>
      commands[sequence] ? { ...commands[sequence], sequence: sequence + 1 } : receipt,
    "development", "guest");
  };
  const done = { done: true, success: false, review: "amount" };
  for (const review of ["purchase", "amount", "recipe"])
    assert.deepEqual(await run({ ...done, review }), { review });
  for (const patch of [{ success: true }, { review: "unknown" }, { reopen: true }, { done: 1 }, { account: "guest" }])
    await assert.rejects(run({ ...done, ...patch }), /CHECK_PHONE/);
  await assert.rejects(run(done, []), /CHECK_PHONE/);
  await assert.rejects(run(done, [fixture], []), /CHECK_PHONE/);
  await assert.rejects(run(done, [fixture], [fetchZone, { path: "invalid", body: {} }]), /CHECK_PHONE/);
});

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

test("only a confirmed conflict permits one fresh read of the same household", async () => {
  const stale = { serverErrorCode: "CONFLICT" };
  const denied = { serverErrorCode: "PERMISSION_FAILURE" };
  const withToken = structuredClone(fetchZone);
  withToken.body.zones[0].syncToken = "old";
  const other = structuredClone(fetchZone);
  other.body.zones[0].zoneID.ownerRecordName = "other";
  for (const [scenario, result, expected] of [
    ["twice", { errors: [stale] }, "WRITE_CONFLICT"],
    ["mixed", { errors: [stale], records: [item] }, "UNCONFIRMED_WRITE"],
    ["inline", { records: [item, stale] }, "UNCONFIRMED_WRITE"],
    ["thrown mixed", Object.assign(new Error(), stale, { records: [item] }), "UNCONFIRMED_WRITE"],
    ["unknown", { errors: [stale, { serverErrorCode: "NETWORK_UNAVAILABLE" }] }, "UNCONFIRMED_WRITE"],
    ["denied", { errors: [stale, denied] }, "WRITE_DENIED"],
    ["offline", new Error("NETWORK_UNAVAILABLE"), "NETWORK_UNAVAILABLE"],
    ["marker", { errors: [{ ckErrorCode: "SERVER_RECORD_CHANGED" }] }, "WRITE_CONFLICT"],
    ["account", { errors: [stale] }, "WRITE_CONFLICT"],
  ]) {
    const api = container([fixture], []);
    const db = api.sharedCloudDatabase;
    let reads = 0;
    let writes = 0;
    db.fetchRecordZoneChanges = async () => {
      reads++;
      const records = scenario === "marker" && reads === 2 ? [] : [fixture];
      return { zones: [{ zoneID, records, moreComing: false }] };
    };
    db.newRecordsBatch = () => ({
      update() {},
      commit: async () => {
        writes++;
        if (result instanceof Error) throw result;
        return result;
      },
    });
    const retry = expected === "WRITE_CONFLICT";
    const commands = [fetchZone, modify, ...(retry ? [modify, other, withToken] : []), fetchZone];
    if (scenario === "twice" || scenario === "marker") commands.push(modify, fetchZone);
    const replies = [];
    await assert.rejects(
      exchange(
        api,
        "resume",
        async (message) => {
          if (message.sequence === 2 && scenario === "account")
            api.fetchCurrentUserIdentity = async () => ({ userRecordName: "other" });
          replies.push(message.error);
          const cmd = commands[message.sequence];
          return cmd ? { ...cmd, sequence: message.sequence + 1 } : { done: true, success: false };
        },
        "development",
        "guest",
      ),
      /CHECK_PHONE/,
    );
    assert.equal(replies[2], expected, scenario);
    if (retry)
      assert.deepEqual(replies.slice(3, 6), ["INVALID_REQUEST", "UNEXPECTED_ZONE", "INVALID_REQUEST"]);
    if (scenario === "twice") assert.equal(replies[7], "WRITE_CONFLICT");
    if (scenario === "marker") assert.equal(replies[7], "INVALID_REQUEST");
    assert.equal(replies.at(-1), scenario === "account" ? "ACCOUNT_CHANGED" : "INVALID_REQUEST", scenario);
    assert.equal(writes, scenario === "twice" ? 2 : 1, scenario);
    assert.equal(reads, retry && scenario !== "account" ? 2 : 1, scenario);
  }
});

test("retrying a conflict checks each page and the current account before releasing data", async () => {
  for (const switchAccount of [false, true]) {
    const api = container([], []);
    const db = api.sharedCloudDatabase;
    let reads = 0;
    let writes = 0;
    db.fetchRecordZoneChanges = async ([request]) => {
      reads++;
      assert.equal(request.syncToken, reads === 3 ? "next" : undefined);
      if (switchAccount && reads === 3)
        api.fetchCurrentUserIdentity = async () => ({ userRecordName: "other" });
      return {
        zones: [
          {
            zoneID,
            records: reads === 2 ? [item] : [fixture],
            moreComing: reads === 2,
            syncToken: reads === 2 ? "next" : "final",
          },
        ],
      };
    };
    db.newRecordsBatch = () => ({
      update() {},
      commit: async () => {
        if (!writes++) throw { serverErrorCode: "CONFLICT" };
        return { records: [item] };
      },
    });
    const page = structuredClone(fetchZone);
    page.body.zones[0].syncToken = "next";
    const commands = [fetchZone, modify, fetchZone, modify, fetchZone, page, modify];
    const replies = [];
    const run = exchange(
      api,
      "resume",
      async (message) => {
        replies.push(message);
        const cmd = commands[message.sequence];
        return cmd ? { ...cmd, sequence: message.sequence + 1 } : { done: true, success: !switchAccount };
      },
      "development",
      "guest",
    );
    if (switchAccount) await assert.rejects(run, /CHECK_PHONE/);
    else await run;
    assert.equal(replies[2].error, "WRITE_CONFLICT");
    assert.equal(replies[3].response.zones[0].syncToken, "next");
    assert.equal(replies[4].error, "INVALID_REQUEST");
    assert.equal(replies[5].error, "INVALID_REQUEST");
    if (switchAccount) {
      assert.deepEqual(replies[6], { sequence: 6, error: "ACCOUNT_CHANGED" });
      assert.equal(replies[7].error, "INVALID_REQUEST");
    } else {
      assert.equal(replies[6].response.zones[0].moreComing, false);
      assert.equal(replies[7].response.records[0].recordName, id);
    }
    assert.equal(reads, 3);
    assert.equal(writes, switchAccount ? 1 : 2);
  }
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
  api.sharedCloudDatabase.fetchRecordZones = async (ids) => {
    assert.deepEqual(ids, [zoneID]);
    return { errors: [{ zoneID, serverErrorCode: "ZONE_NOT_FOUND" }] };
  };
  const exit = await nativeSync(api, "fixture", "resume", async (_, data) => {
    if (!data.sequence) {
      assert.equal(data.resume, true);
      assert.equal(data.owner, undefined);
      return { ...fetchZone, sequence: 1 };
    }
    if (data.sequence === 1) {
      assert.deepEqual(data.response, { membershipEnded: true, account: "guest", zoneID });
      return { path: "public/users/caller", body: {}, sequence: 2 };
    }
    assert.deepEqual(data.response, { userRecordName: "guest" });
    return { done: true, success: true };
  });
  assert.equal(exit, "ended");
});

test("ambiguous missing zones and identity errors never become removal receipts", async () => {
  for (const scenario of ["switched", "identity", "other", "active", "missing", "mixed", "offline", "join"]) {
    const failure = { serverErrorCode: "ZONE_NOT_FOUND" };
    const api = container([], []);
    const db = api.sharedCloudDatabase;
    let checks = 0;
    db.fetchRecordZoneChanges = async () => {
      if (scenario === "identity")
        api.fetchCurrentUserIdentity = async () => {
          throw failure;
        };
      throw failure;
    };
    db.fetchRecordZones = async () => {
      checks++;
      if (scenario === "offline") throw new Error("NETWORK_UNAVAILABLE");
      if (scenario === "other")
        return { errors: [{ ...failure, zoneID: { ...zoneID, ownerRecordName: "other" } }] };
      if (scenario === "switched") api.fetchCurrentUserIdentity = async () => ({ userRecordName: "other" });
      if (scenario === "active") return { zones: [{ zoneID }] };
      if (scenario === "mixed") return { errors: [{ zoneID, ...failure }], zones: [{ zoneID }] };
      if (scenario === "missing") return { errors: [failure] };
      return { errors: [{ zoneID, ...failure }] };
    };
    await assert.rejects(
      nativeSync(api, "fixture", scenario === "join" ? zoneID : "resume", async (_, data) => {
        if (!data.sequence) return { ...fetchZone, sequence: 1 };
        assert.equal(data.response, undefined, scenario);
        assert.ok(data.error, scenario);
        if (scenario === "switched") assert.equal(data.error, "ACCOUNT_CHANGED");
        if (scenario === "other") assert.equal(data.error, "UNEXPECTED_ZONE");
        return { done: true, success: false };
      }),
      /CHECK_PHONE/,
    );
    assert.equal(checks, ["identity", "join"].includes(scenario) ? 0 : 1, scenario);
  }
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
    [[{ serverErrorCode: "ZONE_NOT_FOUND" }], [fetchZone], "INCOMPLETE_SNAPSHOT"],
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

test("leaving requires a separate guest session, current marker, exact share and fresh identity", async () => {
  const leave = { path: "shared/household/leave", body: { zoneID } };
  const share = {
    recordName: "cloudkit.zoneshare",
    recordType: "cloudkit.share",
    recordChangeTag: "v2",
    zoneID,
  };
  for (const [scenario, reason] of [
    ["sync", "INVALID_REQUEST"],
    ["modify", "INVALID_REQUEST"],
    ["other-zone", "UNEXPECTED_ZONE"],
    ["owner", "UNEXPECTED_ZONE"],
    ["marker", "TEST_MARKER_REQUIRED"],
    ["wrong-share", "UNEXPECTED_SHARE"],
    ["wrong-tag", "UNEXPECTED_SHARE"],
    ["wrong-record-zone", "UNEXPECTED_ZONE"],
    ["switched", "ACCOUNT_CHANGED"],
    ["missing-receipt", "LEAVE_UNCONFIRMED"],
    ["replay", "INVALID_REQUEST"],
  ]) {
    const api = container(scenario === "marker" ? [] : [fixture], []);
    const db = api.sharedCloudDatabase;
    let writes = 0;
    db.fetchRecords = async () => {
      if (scenario === "switched") api.fetchCurrentUserIdentity = async () => ({ userRecordName: "other" });
      const record = structuredClone(share);
      if (scenario === "wrong-share") record.recordName = id;
      if (scenario === "wrong-tag") delete record.recordChangeTag;
      if (scenario === "wrong-record-zone") record.zoneID.ownerRecordName = "anotherOwner";
      return { records: [record] };
    };
    db.newRecordsBatch = () => ({
      delete: (r) => assert.equal(r.recordName, share.recordName),
      commit: async () => {
        writes++;
        return { records: [{ recordName: share.recordName, deleted: scenario !== "missing-receipt" }] };
      },
    });
    const command = structuredClone(scenario === "modify" ? modify : leave);
    if (scenario === "other-zone") command.body.zoneID.zoneName = "Kitchen";
    if (scenario === "owner") command.body.zoneID.ownerRecordName = "guest";
    let failure;
    await assert.rejects(
      exchange(
        api,
        "resume",
        async (message) => {
          if (!message.sequence || (scenario === "replay" && message.sequence === 1)) {
            return { ...command, sequence: message.sequence + 1 };
          }
          failure = message.error;
          return { done: true, success: false };
        },
        "development",
        "guest",
        scenario !== "sync",
      ),
      /CHECK_PHONE/,
    );
    assert.equal(failure, reason, scenario);
    assert.equal(writes, ["missing-receipt", "replay"].includes(scenario) ? 1 : 0, scenario);
  }
  for (const target of [null, zoneID]) {
    await assert.rejects(
      exchange(container([], []), target, () => assert.fail(), "development", "guest", true),
      /INVALID_SESSION/,
    );
  }
});

test("only a confirmed loss of the selected shared zone ends membership", async () => {
  const denied = { serverErrorCode: "PERMISSION_FAILURE" };
  for (const [scenario, reason] of [
    ["active", "PERMISSION_FAILURE"],
    ["unknown", "PERMISSION_FAILURE"],
    ["offline", "NETWORK_UNAVAILABLE"],
    ["switched", "ACCOUNT_CHANGED"],
    ["different", "UNEXPECTED_ZONE"],
    ["removed", undefined],
    ["deleted", undefined],
    ["missing", "ZONE_NOT_FOUND"],
    ["write", "WRITE_DENIED"],
  ]) {
    const api = container([fixture], []);
    const db = api.sharedCloudDatabase;
    if (scenario === "write") {
      db.newRecordsBatch = () => ({
        update() {},
        commit: async () => {
          throw denied;
        },
      });
    } else {
      db.fetchRecordZoneChanges = async () => ({ zones: [{ zoneID, ...denied }] });
    }
    let checked = 0;
    db.fetchRecordZones = async (ids) => {
      checked++;
      assert.deepEqual(ids, [zoneID]);
      if (scenario === "offline") throw new Error("NETWORK_UNAVAILABLE");
      if (scenario === "active") return { zones: [{ zoneID }] };
      if (scenario === "unknown") throw denied;
      if (scenario === "different")
        return { zones: [{ zoneID: { ...zoneID, ownerRecordName: "other" }, ...denied }] };
      if (scenario === "missing") throw { serverErrorCode: "ZONE_NOT_FOUND" };
      if (scenario === "deleted") return { errors: [{ zoneID, serverErrorCode: "USER_DELETED_ZONE" }] };
      if (scenario === "switched") api.fetchCurrentUserIdentity = async () => ({ userRecordName: "other" });
      return { zones: [{ zoneID, ...denied }] };
    };
    let failure;
    await assert.rejects(
      exchange(
        api,
        "resume",
        async (message) => {
          if (!message.sequence) return { ...fetchZone, sequence: 1 };
          if (!message.error && scenario === "write") return { ...modify, sequence: 2 };
          if (!reason)
            assert.deepEqual(message.response, { membershipEnded: true, account: "guest", zoneID });
          failure = message.error;
          return { done: true, success: false };
        },
        "development",
        "guest",
      ),
      /CHECK_PHONE/,
    );
    assert.equal(checked, scenario === "write" ? 0 : 1);
    assert.equal(failure, reason, scenario);
  }
});

async function householdSnapshot({ guest = true, marked = true, fetch, changed = false, paginated = false }) {
  const account = guest ? "guest" : "owner";
  const api = container([], []);
  const db = api.sharedCloudDatabase;
  if (!guest) {
    api.privateCloudDatabase = db;
    delete api.sharedCloudDatabase;
  }
  const zone = guest ? zoneID : { zoneName: zoneID.zoneName };
  let lookups = 0;
  api.fetchCurrentUserIdentity = async () => ({
    userRecordName: changed && lookups ? "other" : account,
  });
  const pages = paginated ? [true, false] : [false];
  db.fetchRecordZoneChanges = async () => ({
    zones: [
      { zoneID: zone, records: marked ? [fixture] : [item], moreComing: pages.shift(), syncToken: "next" },
    ],
  });
  db.fetchRecords = async (names, options) => {
    lookups++;
    assert.deepEqual(options, { zoneID: zone });
    assert.deepEqual(names, ["cloudkit.zoneshare"]);
    return fetch(zone);
  };
  const command = {
    path: (guest ? "shared" : "private") + "/changes/zone",
    body: { zones: [{ zoneID: zone }], includePeople: true },
  };
  const messages = [];
  const run = exchange(
    api,
    guest ? "resume" : null,
    async (message) => {
      messages.push(message);
      if (message.sequence === 0) return { ...command, sequence: 1 };
      if (paginated && message.sequence === 1) {
        const next = structuredClone(command);
        next.body.zones[0].syncToken = message.response.zones[0].syncToken;
        return { ...next, sequence: 2 };
      }
      return { done: true, success: true };
    },
    "development",
    account,
  );
  if (changed) await assert.rejects(run, /CHECK_PHONE/);
  else await run;
  return { messages, lookups, people: messages.at(-1).response?.zones[0].people };
}

const sharePeople = (zone, participants) => ({
  records: [
    {
      recordName: "cloudkit.zoneshare",
      recordType: "cloudkit.share",
      zoneID: zone,
      participants,
      shareURL: "discard-this-share-url",
      recordChangeTag: "discard-this-tag",
    },
  ],
});

const participants = [
  {
    type: "OWNER",
    userIdentity: { userRecordName: "owner", nameComponents: { givenName: "Sam", familyName: "Rivera" } },
  },
  {
    type: "PRIVATE_USER",
    acceptanceStatus: "ACCEPTED",
    userRecordName: "guest",
    lookupInfo: { emailAddress: "accepted@example.org" },
    nameComponents: { givenName: "Alex" },
  },
  {
    type: "PRIVATE_USER",
    acceptanceStatus: "PENDING",
    userIdentity: {
      userRecordName: "discard-this-id",
      nameComponents: { givenName: "Bea" },
      lookupInfo: { phoneNumber: "+15550108" },
    },
  },
  { type: "PRIVATE_USER", acceptanceStatus: "REMOVED", nameComponents: { givenName: "discard-this-user" } },
];

test("share names arrive on the final verified page and only the owner sees pending contact details", async () => {
  for (const guest of [true, false]) {
    const { messages, lookups, people } = await householdSnapshot({
      guest,
      paginated: true,
      fetch: (zone) => sharePeople(zone, participants),
    });
    assert.equal(lookups, 1);
    assert.equal(messages[1].response.zones[0].people, undefined);
    assert.deepEqual(people, [
      { name: "Sam Rivera", owner: true, invited: false, me: !guest },
      { name: "Alex", owner: false, invited: false, me: guest },
      { name: "Bea", owner: false, invited: true, me: false, ...(!guest && { address: "+15550108" }) },
    ]);
    assert.doesNotMatch(JSON.stringify(messages), /discard-this|accepted@example/);
  }
});

test("a missing or malformed share cannot remove or replace kitchen data", async () => {
  for (const fetch of [
    () => {
      throw { serverErrorCode: "ZONE_NOT_FOUND" };
    },
    () => {
      throw { serverErrorCode: "PERMISSION_FAILURE" };
    },
    (zone) => sharePeople(zone, [participants[0], participants[0]]),
    (zone) => sharePeople(zone, [{ ...participants[0], userIdentity: { userRecordName: "other" } }]),
    (zone) => sharePeople(zone, Array(101).fill(participants[0])),
    (zone) => sharePeople(zone, [{ ...participants[0], type: "UNKNOWN" }]),
  ]) {
    const { messages, people } = await householdSnapshot({ fetch });
    assert.equal(people, undefined);
    assert.equal(messages[1].response.zones[0].records[0].fields.name.value, marker);
  }
  const privateOwner = await householdSnapshot({
    guest: false,
    fetch: () => {
      throw { serverErrorCode: "UNKNOWN_ITEM", recordName: "cloudkit.zoneshare" };
    },
  });
  assert.deepEqual(privateOwner.people, [{ owner: true, me: true, invited: false }]);
});

test("an account change, missing test marker or misrouted share never returns a member list", async () => {
  const fetch = (zone) => sharePeople(zone, participants);
  assert.equal((await householdSnapshot({ marked: false, fetch })).lookups, 0);
  const changed = await householdSnapshot({ changed: true, fetch });
  assert.equal(changed.messages.at(-1).error, "ACCOUNT_CHANGED");
  const wrong = await householdSnapshot({ fetch: (zone) => fetch({ ...zone, ownerRecordName: "other" }) });
  assert.equal(wrong.messages.at(-1).error, "UNEXPECTED_ZONE");
});

test("personal preview rejects another scope or a changed identity before forwarding private records", async () => {
  let account = "member";
  const zoneID = { zoneName: "Kitchen" };
  const api = {
    fetchCurrentUserIdentity: async () => ({ userRecordName: account }),
    privateCloudDatabase: {
      fetchRecordZoneChanges: async () => {
        account = "other";
        return { zones: [{ zoneID, records: [item], moreComing: false }] };
      },
    },
  };
  for (const zone of ["resume", zoneID]) {
    await assert.rejects(
      exchange(api, zone, () => assert.fail("unexpected session"), "production", account, false, true),
      /INVALID_SESSION/,
    );
  }
  const messages = [];
  const send = async (message) => {
    messages.push(message);
    if (message.sequence === 0)
      return { sequence: 1, path: "private/changes/zone", body: { zones: [{ zoneID }] } };
    return { done: true, success: false };
  };
  await assert.rejects(exchange(api, null, send, "production", account, false, true), /CHECK_PHONE/);
  assert.equal(messages[0].personal, true);
  assert.deepEqual(messages[1], { sequence: 1, error: "ACCOUNT_CHANGED" });
  assert.equal(JSON.stringify(messages).includes(item.recordName), false);
});

test("owner setup refuses unscoped failures, altered targets, cancellation and uncertain receipts", async () => {
  const target = { zoneName: "SousChefAndroidTest" };
  for (const [scenario, reason] of Object.entries({
    malformed: "INVALID_REQUEST",
    unscoped: "UNEXPECTED_ZONE",
    wrong: "UNEXPECTED_ZONE",
    cancel: "CANCELLED",
    permission: "PERMISSION_FAILURE",
    lost: "SETUP_UNCONFIRMED",
    foreign: "UNEXPECTED_ZONE",
    partial: "SETUP_UNCONFIRMED",
  })) {
    let lookups = 0;
    let saves = 0;
    const fake = {
      fetchCurrentUserIdentity: async () => ({ userRecordName: "me" }),
      privateCloudDatabase: {
        fetchRecordZones: async () => {
          lookups++;
          const code = scenario === "permission" ? "PERMISSION_FAILURE" : "ZONE_NOT_FOUND";
          const zoneID =
            scenario === "wrong" ? { zoneName: "Kitchen" } : scenario === "unscoped" ? undefined : target;
          return { errors: [{ serverErrorCode: code, zoneID }], zones: [] };
        },
        saveRecordZones: async () => {
          saves++;
          if (scenario === "lost") return { zones: [] };
          const zoneID = scenario === "foreign" ? { ...target, ownerRecordName: "other" } : target;
          return { zones: [{ zoneID }] };
        },
        fetchRecordZoneChanges: async () => ({ zones: [{ zoneID: target, records: [], moreComing: true }] }),
      },
    };
    const responses = [];
    const setup = { path: "private/household/create", body: { zoneID: target } };
    if (scenario === "malformed") setup.body.items = [item];
    const post = async (message) => {
      responses.push(message);
      return message.sequence === 2
        ? { done: true, success: false }
        : { ...setup, sequence: message.sequence + 1 };
    };
    await assert.rejects(
      exchange(fake, null, post, "development", "me", false, false, () => scenario !== "cancel" || !lookups),
      /CHECK_PHONE/,
    );
    assert.equal(responses[1].error, reason, scenario);
    assert.equal(responses[2].error, "INVALID_REQUEST", scenario);
    assert.equal(lookups, scenario === "malformed" ? 0 : 1);
    assert.equal(saves, ["lost", "foreign", "partial"].includes(scenario) ? 1 : 0);
  }
});

test("only two matching scoped owner reads can detach a missing private zone", async () => {
  const target = { zoneName: "SousChefAndroidTest" };
  for (const issue of ["unscoped", "foreign", "denied", "exists", "account", "unbound", "missing"]) {
    let looked = false;
    const fake = {
      fetchCurrentUserIdentity: async () => ({
        userRecordName: looked && issue === "account" ? "other" : "me",
      }),
      privateCloudDatabase: {
        fetchRecordZoneChanges: async () => {
          throw { serverErrorCode: "ZONE_NOT_FOUND", zoneID: issue === "unscoped" ? undefined : target };
        },
        fetchRecordZones: async () => {
          looked = true;
          if (issue === "exists") return { zones: [{ zoneID: target }] };
          const zoneID = issue === "foreign" ? { ...target, ownerRecordName: "another" } : target;
          const serverErrorCode = issue === "denied" ? "PERMISSION_FAILURE" : "ZONE_NOT_FOUND";
          return { zones: [], errors: [{ zoneID, serverErrorCode }] };
        },
      },
    };
    let reply;
    const post = async (message) => {
      if (message.sequence === 0)
        return { sequence: 1, path: "private/changes/zone", body: { zones: [{ zoneID: target }] } };
      reply = message;
      return { done: true, success: issue === "missing" };
    };
    const mode = issue === "unbound" ? undefined : { mode: "owner", active: () => true };
    const run = exchange(fake, null, post, "development", "me", false, false, undefined, mode);
    if (issue === "missing") {
      assert.equal(await run, "offline");
      assert.deepEqual(reply.response, { absent: true, zoneID: target, account: "me" });
    } else {
      await assert.rejects(run, /CHECK_PHONE/);
      assert.equal(reply.response, undefined);
      assert.ok(reply.error);
    }
    assert.equal(looked, !["unscoped", "unbound"].includes(issue));
  }
});

test("removal refuses invalid markers, extra targets, sign-out, replays and incomplete readback", async () => {
  const target = { zoneName: "SousChefAndroidTest" };
  for (const issue of [
    "marker",
    "other",
    "unknown",
    "cancel",
    "missing-token",
    "foreign-receipt",
    "still-there",
  ]) {
    let deleted = 0;
    let active = true;
    const fake = {
      fetchCurrentUserIdentity: async () => ({ userRecordName: "me" }),
      privateCloudDatabase: {
        fetchRecordZoneChanges: async ([request]) => {
          if (request.syncToken && issue === "cancel") active = false;
          const records =
            request.syncToken || issue === "marker"
              ? []
              : [{ ...fixture, recordName: id, recordType: issue === "unknown" ? "NewType" : "PantryItem" }];
          return {
            zones: [
              {
                zoneID: target,
                records,
                moreComing: false,
                syncToken: issue === "missing-token" ? null : "next",
              },
            ],
          };
        },
        deleteRecordZones: async (zones) => {
          assert.deepEqual(zones, [target]);
          deleted++;
          return {
            zones: [
              { zoneID: issue === "foreign-receipt" ? { zoneName: "Kitchen" } : target, deleted: true },
            ],
          };
        },
        fetchRecordZones: async () => ({ zones: [{ zoneID: target }] }),
      },
    };
    const replies = [];
    const post = async (message) => {
      replies.push(message);
      if (!message.sequence)
        return { sequence: 1, path: "private/changes/zone", body: { zones: [{ zoneID: target }] } };
      if (message.sequence === 3) return { done: true, success: false };
      return {
        sequence: message.sequence + 1,
        path: "private/household/remove",
        body: issue === "other" ? { zoneID: target, otherZone: "Kitchen" } : { zoneID: target },
      };
    };
    await assert.rejects(
      exchange(fake, null, post, "development", "me", false, false, undefined, {
        mode: "remove",
        active: () => active,
      }),
      /CHECK_PHONE/,
    );
    assert.equal(deleted, ["foreign-receipt", "still-there"].includes(issue) ? 1 : 0, issue);
    assert.ok(replies[2].error);
    assert.equal(replies[3].error, "INVALID_REQUEST");
  }
});

test("a changed account cannot release a page or reuse the transfer after switching back", async () => {
  for (const guest of [true, false]) {
    for (const at of ["between", "during", "final", "commit"]) {
      const api = container([], []);
      const db = api.sharedCloudDatabase;
      if (!guest) api.privateCloudDatabase = db;
      const zone = guest ? zoneID : { zoneName: zoneID.zoneName };
      const scope = guest ? "shared" : "private";
      let account = "guest",
        reads = 0,
        commits = 0;
      api.fetchCurrentUserIdentity = async () => ({ userRecordName: account });
      db.fetchRecordZoneChanges = async () => {
        const first = ++reads === 1;
        if ((at === "during" && first) || (at === "final" && !first)) account = "other";
        return {
          zones: [
            { zoneID: zone, records: [fixture, item], moreComing: first, syncToken: first ? "p2" : "end" },
          ],
        };
      };
      db.newRecordsBatch = () => ({
        update() {},
        commit: async () => {
          commits++;
          if (at === "commit") account = "other";
          return { records: [item] };
        },
      });
      const page = (syncToken) => ({
        path: scope + "/changes/zone",
        body: { zones: [{ zoneID: zone, syncToken }] },
      });
      const write = { path: scope + "/records/modify", body: { ...modify.body, zoneID: zone } };
      const commands = [page(), page("p2"), write, write];
      const replies = [];
      await assert.rejects(
        exchange(
          api,
          guest ? zoneID : null,
          async (message) => {
            replies.push(message);
            if (at === "between" && message.sequence === 1) account = "other";
            if (message.error) account = "guest";
            const cmd = commands[message.sequence];
            return cmd ? { ...cmd, sequence: message.sequence + 1 } : { done: true, success: false };
          },
          "development",
          "guest",
        ),
        /CHECK_PHONE/,
      );
      const blocked = at === "during" ? 1 : at === "commit" ? 3 : 2;
      assert.deepEqual(replies[blocked], { sequence: blocked, error: "ACCOUNT_CHANGED" }, at);
      for (const answer of replies.slice(blocked)) assert.equal(answer.response, undefined, at);
      assert.equal(reads, at === "during" || at === "between" ? 1 : 2);
      assert.equal(commits, at === "commit" ? 1 : 0);
    }
  }
});

test("initial reads reject skipped, missing or repeated continuation tokens", async () => {
  for (const issue of ["skipped", "missing", "repeated"]) {
    const api = container([], []);
    let reads = 0;
    api.sharedCloudDatabase.fetchRecordZoneChanges = async () => {
      reads++;
      return {
        zones: [
          {
            zoneID,
            records: [fixture],
            moreComing: true,
            syncToken: issue === "missing" ? undefined : "p2",
          },
        ],
      };
    };
    const page = structuredClone(fetchZone);
    page.body.zones[0].syncToken = issue === "skipped" ? "different" : "p2";
    const replies = [];
    const commands = [fetchZone, page];
    await assert.rejects(
      exchange(
        api,
        zoneID,
        async (message) => {
          replies.push(message);
          const cmd = commands[message.sequence];
          return cmd ? { ...cmd, sequence: message.sequence + 1 } : { done: true, success: false };
        },
        "development",
        "guest",
      ),
      /CHECK_PHONE/,
    );
    assert.equal(
      replies[issue === "missing" ? 1 : 2].error,
      issue === "skipped" ? "INVALID_REQUEST" : "INCOMPLETE_SNAPSHOT",
      issue,
    );
    assert.equal(reads, issue === "repeated" ? 2 : 1);
  }
});

test("deferred photos stay bound to one surviving version and signed-in caller", async (t) => {
  const ref = { recordName: id, recordChangeTag: "1", recordType: "Recipe" };
  const url = "https://fixture.icloud-content.com/private/image";
  const image = { ...ref, fields: { photo: { type: "ASSET", value: { downloadURL: url } } } };
  const download = { path: "shared/photos/read", body: ref };
  const page = { ...fetchZone, body: { ...fetchZone.body, deferPhotos: true } };
  let reads = 0;
  let user;
  t.mock.method(globalThis, "fetch", async (location) => {
    assert.equal(String(location), url);
    reads++;
    if (user === "switch") user = "other";
    return new Response(new Uint8Array([1, 2, 3]));
  });
  for (const mode of ["cached", "read", "deleted", "switch", "invalid-url"]) {
    const api = container([fixture, image], []);
    const commands = [page];
    const replies = [];
    reads = 0;
    user = mode === "switch" ? "switch" : "guest";
    api.fetchCurrentUserIdentity = async () => ({
      userRecordName: user === "other" ? "other" : "guest",
    });
    if (mode === "invalid-url") {
      const invalid = structuredClone(image);
      invalid.fields.photo.value.downloadURL = "https://untrusted.example/image";
      api.sharedCloudDatabase = container([fixture, invalid], []).sharedCloudDatabase;
    } else if (mode === "deleted") {
      let first = true;
      api.sharedCloudDatabase.fetchRecordZoneChanges = async () => {
        const records = first ? [fixture, image] : [{ ...ref, deleted: true }];
        const moreComing = first;
        first = false;
        return { zones: [{ zoneID, records, moreComing, syncToken: "next" }] };
      };
      commands.push(
        download,
        { ...page, body: { deferPhotos: true, zones: [{ zoneID, syncToken: "next" }] } },
        download,
      );
    } else if (mode === "read") {
      commands.push(
        { ...download, body: { ...ref, recordChangeTag: "wrong" } },
        { ...download, body: { ...ref, recordType: "PantryItem" } },
        download,
        download,
      );
    } else if (mode === "switch") commands.push(download);
    const run = exchange(
      api,
      zoneID,
      async (message) => {
        replies.push(message);
        if (!commands.length) return { done: true, success: true };
        return { ...commands.shift(), sequence: message.sequence + 1 };
      },
      "development",
      "guest",
    );
    if (mode === "switch") await assert.rejects(run, /CHECK_PHONE/);
    else await run;
    assert.ok(!JSON.stringify(replies).includes(url));
    assert.equal(reads, Number(mode === "read" || mode === "switch"), mode);
    if (mode === "invalid-url") {
      assert.equal(replies[1].error, "INVALID_PHOTO_URL");
      continue;
    }
    const row = replies[1].response.zones[0].records[1];
    assert.equal(row.deferredPhoto, true);
    assert.deepEqual(row.fields, {});
    if (mode === "read") {
      assert.equal(replies[2].error, "PHOTO_UNAVAILABLE");
      assert.equal(replies[3].error, "PHOTO_UNAVAILABLE");
      assert.deepEqual(replies[4].response, {
        ...ref,
        digest: "039058c6f2c0cb492c533b0a4d14ef77cc0f78abccced5287d84a1a2011cfb81",
        data: "AQID",
      });
      assert.equal(replies[5].error, "PHOTO_UNAVAILABLE");
    } else if (mode === "deleted") {
      assert.equal(replies[2].error, "INVALID_REQUEST");
      assert.equal(replies[4].error, "PHOTO_UNAVAILABLE");
    } else if (mode === "switch") assert.deepEqual(replies[2], { sequence: 2, error: "ACCOUNT_CHANGED" });
  }
});

test("photo requests stop at an identity switch, including after an asynchronous read", async () => {
  for (const action of ["stage", "read", "during-read"]) {
    const api = container([fixture], []);
    let calls = 0;
    const replies = [];
    const photo = {
      path: "shared/photos/" + (action === "stage" ? "stage" : "read"),
      body: { digest: "0".repeat(64), data: btoa("image") },
    };
    const original = globalThis.fetch;
    try {
      globalThis.fetch = async () => new Response(new Uint8Array([1, 2, 3]));
      api.sharedCloudDatabase.fetchRecordZoneChanges = async () => ({
        zones: [
          {
            zoneID,
            records: [
              fixture,
              {
                ...item,
                recordType: "Recipe",
                fields: {
                  photo: {
                    type: "ASSET",
                    value: { downloadURL: "https://fixture.icloud-content.com/image" },
                  },
                },
              },
            ],
            moreComing: false,
          },
        ],
      });
      await assert.rejects(
        exchange(
          api,
          zoneID,
          async (message) => {
            replies.push(message);
            if (!message.sequence) return { ...fetchZone, sequence: 1 };
            if (message.sequence === 1) {
              photo.body.digest = message.response.zones[0].records[1].fields.photo.value;
              api.fetchCurrentUserIdentity = async () => ({
                userRecordName: ++calls === 1 && action === "during-read" ? "guest" : "other",
              });
              return { ...photo, sequence: 2 };
            }
            return { done: true, success: true };
          },
          "development",
          "guest",
        ),
        /CHECK_PHONE/,
      );
      assert.deepEqual(replies[2], { sequence: 2, error: "ACCOUNT_CHANGED" });
      assert.equal(calls, action === "during-read" ? 2 : 1);
    } finally {
      globalThis.fetch = original;
    }
  }
});

test("an identity lookup failure after a successful commit cannot be replayed as a conflict", async () => {
  const api = container([fixture], []);
  let commits = 0;
  api.sharedCloudDatabase.newRecordsBatch = () => ({
    update() {},
    commit: async () => {
      commits++;
      api.fetchCurrentUserIdentity = async () => {
        throw { serverErrorCode: "CONFLICT" };
      };
      return { records: [item] };
    },
  });
  const commands = [fetchZone, modify, modify];
  const replies = [];
  await assert.rejects(
    exchange(
      api,
      zoneID,
      async (message) => {
        replies.push(message);
        const cmd = commands[message.sequence];
        return cmd ? { ...cmd, sequence: message.sequence + 1 } : { done: true, success: true };
      },
      "development",
      "guest",
    ),
    /CHECK_PHONE/,
  );
  assert.deepEqual(replies[2], { sequence: 2, error: "UNCONFIRMED_WRITE" });
  assert.deepEqual(replies[3], { sequence: 3, error: "INVALID_REQUEST" });
  assert.equal(commits, 1);
});
