import { visiblePeople } from "./native.mjs";
import { marker, ownerTestZone } from "./probe.mjs";

const recordName = "cloudkit.zoneshare";
const recordType = "cloudkit.share";
const invariant = (ok, code = "UNEXPECTED_SHARE") => {
  if (!ok) throw new Error(code);
};
function checked(value) {
  if (value?.hasErrors || value?.errors?.length) throw value.errors[0];
  if (value?.serverErrorCode) throw value;
  invariant(value);
  return value;
}

export function recipient(text) {
  const address = text.trim();
  invariant(!/[\u0000-\u001f\u007f\u202a-\u202e\u2066-\u2069]/u.test(address), "INVALID_ADDRESS");
  if (/^[^\s@,;<>]+@[^\s@,;<>]+\.[^\s@,;<>]+$/u.test(address) && address.length <= 160)
    return { emailAddress: address.toLowerCase() };
  const phone = address.replace(/[\s().-]/gu, "");
  if (/^\+?[0-9]{7,15}$/u.test(phone)) return { phoneNumber: phone };
  throw new Error("INVALID_ADDRESS");
}

function lookup(person) {
  const info = person.userIdentity?.lookupInfo;
  const address = info?.emailAddress || info?.phoneNumber;
  return address ? Object.values(recipient(address))[0] : null;
}
function identity(person) {
  return person.userIdentity?.userRecordName || lookup(person);
}
function waiting(person) {
  return ["INVITED", "PENDING"].includes(person.acceptanceStatus);
}
function unchanged(a, b) {
  return (
    identity(a) === identity(b) &&
    a.permission === b.permission &&
    a.type === b.type &&
    a.acceptanceStatus === b.acceptanceStatus &&
    lookup(a) === lookup(b)
  );
}
function matches(list, participant) {
  return list.some((p) => unchanged(p, participant));
}
function linkFor(share) {
  const token = share.shortGUID?.value;
  if (typeof token === "string" && /^[a-zA-Z0-9_-]{8,128}$/u.test(token))
    return "https://souschefkitchen.app/join#" + token;
}

// The app names the active owner and zone. All participant choices, share
// record tags and invitation links stay in this signed-in browser session.
export async function ownerReview(container, site, account, active) {
  const development = site.environment === "development";
  invariant(
    (development && site.zone === ownerTestZone.zoneName) ||
      (site.environment === "production" && site.zone === "Kitchen"),
    "INVALID_ENVIRONMENT",
  );
  invariant(account && account !== "_defaultOwner", "MISSING_IDENTITY");
  const db = container.privateCloudDatabase;
  const zoneID = { zoneName: site.zone };
  function verify(id) {
    invariant(
      id?.zoneName === site.zone && [undefined, "_defaultOwner", account].includes(id.ownerRecordName),
      "UNEXPECTED_ZONE",
    );
  }
  async function caller() {
    invariant(active(), "CANCELLED");
    invariant((await container.fetchCurrentUserIdentity()).userRecordName === account, "ACCOUNT_CHANGED");
    invariant(active(), "CANCELLED");
  }
  async function checkMarker() {
    if (!development) return;
    const records = new Set();
    const seen = new Set();
    let syncToken;
    for (let i = 0; i < 20; i++) {
      const result = checked(
        await db.fetchRecordZoneChanges([
          {
            zoneID,
            desiredRecordTypes: ["PantryItem"],
            desiredKeys: ["name"],
            resultsLimit: 100,
            syncToken,
          },
        ]),
      );
      invariant(result.zones?.length === 1);
      const page = checked(result.zones[0]);
      verify(page.zoneID);
      for (const row of page.records) {
        checked(row);
        if (row.zoneID) verify(row.zoneID);
        invariant(row.recordName);
        if (!row.deleted && row.recordType === "PantryItem" && row.fields?.name?.value === marker)
          records.add(row.recordName);
        else records.delete(row.recordName);
      }
      if (page.moreComing === false) {
        invariant(records.size, "TEST_MARKER_REQUIRED");
        return;
      }
      syncToken = page.syncToken;
      invariant(syncToken && !seen.has(syncToken), "INCOMPLETE_SNAPSHOT");
      seen.add(syncToken);
    }
    throw new Error("INCOMPLETE_SNAPSHOT");
  }

  async function read() {
    await caller();
    await checkMarker();
    let share;
    try {
      const result = checked(await db.fetchRecords([recordName], { zoneID }));
      invariant(result.records?.length === 1);
      share = checked(result.records[0]);
    } catch (e) {
      if ((e.serverErrorCode || e.ckErrorCode) !== "UNKNOWN_ITEM" || e.recordName !== recordName) throw e;
      if (e.zoneID) verify(e.zoneID);
      await caller();
      return { members: [], people: [{ owner: true, me: true, invited: false }] };
    }
    if (share.zoneID) verify(share.zoneID);
    invariant(
      share.recordName === recordName &&
        share.recordType === recordType &&
        !share.deleted &&
        share.publicPermission === "NONE" &&
        (!share.currentUserParticipant || share.currentUserParticipant.type === "OWNER") &&
        typeof share.recordChangeTag === "string" &&
        share.recordChangeTag,
    );
    const rows = share.participants.filter((p) => p.acceptanceStatus !== "REMOVED");
    const people = visiblePeople(rows, account, account);
    const owner = rows.find((p) => p.type === "OWNER");
    invariant(people && owner?.userIdentity?.userRecordName === account);
    const members = rows.filter((p) => p !== owner);
    invariant(
      members.every(
        (p) =>
          ["USER", "PRIVATE_USER"].includes(p.type) &&
          ["READ_WRITE", "READ_ONLY"].includes(p.permission) &&
          identity(p) &&
          identity(p) !== account,
      ),
    );
    invariant(new Set(members.map(identity)).size === members.length);
    await caller();
    return { share, members, people };
  }

  const initial = await read();
  const others = initial.people.filter((p) => !p.owner);
  const label = (p) => [p.name, p.address].filter(Boolean).join(" · ").toLowerCase();
  const choices = others.map((person) => ({
    ...person,
    identifiable:
      !!label(person) &&
      others.filter((p) => p.invited === person.invited && label(p) === label(person)).length === 1,
  }));
  let attempted = false;
  async function apply(kind, index, address) {
    invariant(!attempted, "INVALID_SESSION");
    attempted = true;
    const current = await read();
    invariant(
      initial.share?.recordChangeTag === current.share?.recordChangeTag &&
        initial.members.length === current.members.length &&
        initial.members.every((p) => matches(current.members, p)),
      "SHARE_CHANGED",
    );
    const { share, members } = current;
    const target = initial.members[index];
    if (["cancel", "remove", "resend"].includes(kind))
      invariant(Number.isInteger(index) && choices[index]?.identifiable, "AMBIGUOUS_PERSON");
    const tag = share?.recordChangeTag;
    let retained = members;
    let invited;
    switch (kind) {
      case "invite": {
        const lookupInfo = recipient(address);
        invited = Object.values(lookupInfo)[0];
        invariant(
          !share?.participants.some((p) => lookup(p) === invited && p.acceptanceStatus !== "REMOVED"),
          "ALREADY_INVITED",
        );
        invariant(members.length < 99);
        break;
      }
      case "resend":
        invariant(target && waiting(target) && linkFor(share));
        return { people: current.people, link: linkFor(share) };
      case "remove":
      case "cancel":
        invariant(target && waiting(target) === (kind === "cancel"), "SHARE_CHANGED");
        retained = members.filter((p) => !unchanged(p, target));
        invariant(retained.length === members.length - 1);
        break;
      case "stop":
        invariant(share && members.length);
        retained = [];
        break;
      default:
        throw new Error("INVALID_REQUEST");
    }

    // A last-member removal ends the share. Never delete a zone or food record.
    const end = !retained.length && !invited;
    const batch = db.newRecordsBatch({ zoneID, atomic: true });
    if (end) batch.delete({ recordName, recordType, recordChangeTag: tag });
    else {
      const participants = retained.map(({ userIdentity, type, permission }) => ({
        userIdentity: userIdentity.userRecordName
          ? { userRecordName: userIdentity.userRecordName }
          : { lookupInfo: userIdentity.lookupInfo },
        type,
        permission,
      }));
      if (invited)
        participants.push({
          userIdentity: { lookupInfo: recipient(invited) },
          type: "PRIVATE_USER",
          permission: "READ_WRITE",
        });
      const record = { recordName, recordType, publicPermission: "NONE", participants };
      if (share) batch.update({ ...record, recordChangeTag: tag });
      else
        batch.create({
          ...record,
          fields: { "cloudkit.title": { type: "STRING", value: "Sous Chef Kitchen" } },
        });
    }
    await caller();
    const result = checked(await batch.commit());
    invariant(result.records?.length === 1, "OWNER_UNCONFIRMED");
    const receipt = checked(result.records[0]);
    if (receipt.zoneID) verify(receipt.zoneID);
    invariant(
      receipt.recordName === recordName &&
        (end
          ? receipt.deleted === true
          : !receipt.deleted &&
            receipt.recordType === recordType &&
            receipt.recordChangeTag &&
            receipt.recordChangeTag !== tag),
      "OWNER_UNCONFIRMED",
    );
    const confirmed = await read();
    invariant(
      end === !confirmed.share &&
        (end || confirmed.share.recordChangeTag === receipt.recordChangeTag) &&
        confirmed.members.length === retained.length + Number(!!invited) &&
        retained.every((p) => matches(confirmed.members, p)),
      "OWNER_UNCONFIRMED",
    );
    if (invited)
      invariant(
        confirmed.members.some((p) => lookup(p) === invited && waiting(p) && p.permission === "READ_WRITE"),
        "OWNER_UNCONFIRMED",
      );
    return { people: confirmed.people, link: invited ? linkFor(confirmed.share) : undefined };
  }
  return { others: choices, apply };
}
