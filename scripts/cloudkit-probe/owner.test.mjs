import assert from "node:assert/strict";
import { test } from "node:test";
import { ownerReview, recipient } from "./owner.mjs";
import { marker } from "./probe.mjs";

const site = { environment: "development", zone: "SousChefAndroidTest" };
const zoneID = { zoneName: site.zone };
const recordName = "cloudkit.zoneshare";
const owner = { type: "OWNER", userIdentity: { userRecordName: "owner" } };
const invited = {
  type: "USER",
  permission: "READ_WRITE",
  acceptanceStatus: "INVITED",
  userIdentity: { lookupInfo: { emailAddress: "waiting@example.org" } },
};
const member = {
  type: "PRIVATE_USER",
  permission: "READ_ONLY",
  acceptanceStatus: "ACCEPTED",
  userIdentity: { userRecordName: "reader", nameComponents: { givenName: "Test" } },
};

function fixture() {
  const state = {
    account: "owner",
    active: true,
    writes: [],
    marked: true,
    share: {
      recordName,
      zoneID: { ...zoneID },
      recordType: "cloudkit.share",
      recordChangeTag: "version1",
      shortGUID: { value: "fixture_link" },
      publicPermission: "NONE",
      participants: structuredClone([owner, invited, member]),
    },
  };
  const container = {
    async fetchCurrentUserIdentity() {
      return { userRecordName: state.account };
    },
    privateCloudDatabase: {
      async fetchRecordZoneChanges() {
        return {
          zones: [
            {
              zoneID,
              moreComing: false,
              records: state.marked
                ? [{ recordName: "marker", recordType: "PantryItem", fields: { name: { value: marker } } }]
                : [],
            },
          ],
        };
      },
      async fetchRecords(names, options) {
        assert.deepEqual(names, [recordName]);
        assert.deepEqual(options, { zoneID });
        return { records: [structuredClone(state.share ?? { recordName, serverErrorCode: "UNKNOWN_ITEM" })] };
      },
      newRecordsBatch(options) {
        assert.deepEqual(options, { zoneID, atomic: true });
        let operation;
        return {
          delete(record) {
            operation = ["delete", record];
          },
          update(record) {
            operation = ["update", record];
          },
          async commit() {
            state.writes.push(operation);
            if (state.loss) throw new Error("NETWORK_FAILURE");
            if (operation[0] === "delete") {
              state.share = null;
              return { records: [{ recordName, deleted: true }] };
            }
            state.share.recordChangeTag = "version2";
            if (state.receiptOnly) return { records: [state.share] };
            state.share.participants.push({
              ...invited,
              userIdentity: { lookupInfo: { phoneNumber: "+15551234567" } },
            });
            return { records: [state.share] };
          },
        };
      },
    },
  };
  state.review = () => ownerReview(container, site, "owner", () => state.active);
  return state;
}

test("email and phone invites normalize exactly one recipient", () => {
  assert.deepEqual(recipient(" A@example.org "), { emailAddress: "a@example.org" });
  assert.deepEqual(recipient("+1 (555) 123-4567"), { phoneNumber: "+15551234567" });
  for (const invalid of ["", "a@example.org,b@example.org", "123", "https://example.org", "+1 234+5678"])
    assert.throws(() => recipient(invalid), /INVALID_ADDRESS/);
});

test("an owner action checks caller, permissions, marker and membership again at confirmation", async () => {
  for (const change of [
    (s) => (s.account = "other"),
    (s) => (s.active = false),
    (s) => (s.marked = false),
    (s) => (s.share.publicPermission = "READ_ONLY"),
    (s) => (s.share.recordName = "other"),
    (s) => (s.share.recordChangeTag = "version2"),
    (s) => (s.share.zoneID.ownerRecordName = "stranger"),
    (s) => (s.share.zoneID.zoneName = "Kitchen"),
    (s) => (s.share.participants[0].userIdentity.userRecordName = "stranger"),
    (s) => (s.share.participants[1].acceptanceStatus = "ACCEPTED"),
    (s) => (s.share.participants[2].permission = "READ_WRITE"),
    (s) => s.share.participants.pop(),
    (s) => (s.share = null),
  ]) {
    const state = fixture();
    const review = await state.review();
    change(state);
    await assert.rejects(review.apply("cancel", 0));
    assert.equal(state.writes.length, 0);
  }
});

test("unidentifiable people, incorrect actions and duplicate invitations never write", async () => {
  for (const args of [
    ["cancel", 1],
    ["remove", 0],
    ["resend", 1],
    ["remove", 3],
    ["invite", null, "Waiting@example.org"],
    ["deleteZone"],
  ]) {
    const state = fixture();
    await assert.rejects((await state.review()).apply(...args));
    assert.equal(state.writes.length, 0);
  }
  const state = fixture();
  state.share.participants.push({
    ...member,
    userIdentity: { ...member.userIdentity, userRecordName: "second" },
  });
  const review = await state.review();
  assert.equal(review.others[1].identifiable, false);
  await assert.rejects(review.apply("remove", 1), /AMBIGUOUS_PERSON/);
  assert.deepEqual(state.writes, []);
});

test("only the last participant ends the share and a lost reply cannot be replayed", async () => {
  for (const loss of [false, true]) {
    const state = fixture();
    state.share.participants.pop();
    state.loss = loss;
    const review = await state.review();
    if (loss) await assert.rejects(review.apply("cancel", 0), /NETWORK_FAILURE/);
    else
      assert.deepEqual((await review.apply("cancel", 0)).people, [{ owner: true, invited: false, me: true }]);
    await assert.rejects(review.apply("cancel", 0), /INVALID_SESSION/);
    assert.deepEqual(state.writes, [
      ["delete", { recordName, recordType: "cloudkit.share", recordChangeTag: "version1" }],
    ]);
  }
});

test("a phone invite preserves permissions and only releases a link after a matching fresh read", async () => {
  for (const receiptOnly of [false, true]) {
    const state = fixture();
    state.receiptOnly = receiptOnly;
    const review = await state.review();
    const reply = review.apply("invite", undefined, "+1 (555) 123-4567");
    if (receiptOnly) await assert.rejects(reply, /OWNER_UNCONFIRMED/);
    else assert.equal((await reply).link, "https://souschefkitchen.app/join#fixture_link");
    assert.equal(state.writes.length, 1);
    const [op, record] = state.writes[0];
    assert.equal(op, "update");
    assert.equal(record.publicPermission, "NONE");
    assert.equal(record.recordChangeTag, "version1");
    assert.deepEqual(
      record.participants.map((p) => p.permission),
      ["READ_WRITE", "READ_ONLY", "READ_WRITE"],
    );
    assert.deepEqual(record.participants[2].userIdentity, { lookupInfo: { phoneNumber: "+15551234567" } });
  }
});
