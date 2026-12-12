import { marker, ownerTestZone } from "./probe.mjs";

const kinds = new Set(["PantryItem", "ShoppingItem", "Recipe", "PlannedMeal", "PantryOutcome"]);

// One conversation with the app on this phone. The fragment is never sent
// to the workstation. No Apple credentials or photo URLs cross this channel.
export function nativeEndpoint(hash) {
  const match = /^#(?:native|resume)=(\d{4,5})\/([a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12})$/.exec(hash);
  if (!match || +match[1] < 1024 || +match[1] > 65535) return null;
  return "http://127.0.0.1:" + match[1] + "/" + match[2];
}

function check(response) {
  if (response.hasErrors || response.errors?.length) throw response.errors[0];
  if (response.serverErrorCode) throw response;
  return response;
}

function project(record) {
  check(record);
  const { recordName, recordType, recordChangeTag, deleted, zoneID } = record;
  const fields = {};
  for (const [key, field] of Object.entries(record.fields ?? {})) {
    if (key !== "photo" && field.type !== "ASSET" && field.type !== "ASSET_LIST")
      fields[key] = { type: field.type, value: field.value };
  }
  return { recordName, recordType, recordChangeTag, deleted, zoneID, fields };
}

export async function nativeSync(container, endpoint, zone, post = postLocal) {
  const identity = await container.fetchCurrentUserIdentity();
  const account = identity.userRecordName;
  const resume = zone === "resume";
  const shared = !!zone;
  if (!account || (shared && !resume && (zone.zoneName !== ownerTestZone.zoneName || !zone.ownerRecordName)))
    throw new Error("INVALID_SESSION");
  let owner = resume ? undefined : shared ? zone.ownerRecordName : account;
  const scope = shared ? "shared" : "private";
  const db = shared ? container.sharedCloudDatabase : container.privateCloudDatabase;
  function verify(id) {
    if (
      resume &&
      owner === undefined &&
      id?.ownerRecordName &&
      id.ownerRecordName !== "_defaultOwner" &&
      id.ownerRecordName !== account
    )
      owner = id.ownerRecordName;
    if (
      id?.zoneName !== ownerTestZone.zoneName ||
      (shared
        ? !owner || id.ownerRecordName !== owner
        : ![undefined, "_defaultOwner", owner].includes(id.ownerRecordName))
    )
      throw new Error("UNEXPECTED_ZONE");
  }
  let marked = false;
  let complete = false;
  async function execute(path, body) {
    if (path === "public/users/caller") {
      const user = await container.fetchCurrentUserIdentity();
      if (user.userRecordName !== account) throw new Error("ACCOUNT_CHANGED");
      return { userRecordName: account };
    }
    if (path === scope + "/changes/zone") {
      if (body.zones?.length !== 1 || complete) throw new Error("INVALID_REQUEST");
      const request = body.zones[0];
      verify(request.zoneID);
      const result = check(await db.fetchRecordZoneChanges([request]));
      if (result.zones?.length !== 1) throw new Error("UNEXPECTED_ZONE");
      const page = check(result.zones[0]);
      verify(page.zoneID);
      const records = page.records.map(project);
      if (records.some((r) => r.recordType === "PantryItem" && r.fields.name?.value === marker))
        marked = true;
      complete = page.moreComing === false;
      return {
        zones: [
          {
            zoneID: page.zoneID,
            moreComing: page.moreComing,
            syncToken: page.syncToken,
            records,
          },
        ],
      };
    }
    if (path !== scope + "/records/modify" || !complete || !marked || body.atomic !== true)
      throw new Error("INVALID_REQUEST");
    verify(body.zoneID);
    if (!body.operations?.length || body.operations.length > 200) throw new Error("INVALID_REQUEST");
    const batch = db.newRecordsBatch({ zoneID: body.zoneID, atomic: true });
    for (const { operationType, record } of body.operations) {
      if (
        !["create", "update", "delete"].includes(operationType) ||
        !kinds.has(record.recordType) ||
        !/^[a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12}$/i.test(record.recordName) ||
        (operationType !== "create" && !record.recordChangeTag)
      )
        throw new Error("INVALID_REQUEST");
      batch[operationType](record);
    }
    const result = check(await batch.commit());
    return { records: result.records.map(project) };
  }
  let next = await post(endpoint, {
    sequence: 0,
    account,
    shared,
    owner,
    resume,
  });
  let sequence = 0;
  while (!next.done) {
    if (next.sequence !== ++sequence) throw new Error("INVALID_SEQUENCE");
    let answer;
    try {
      answer = { sequence, response: await execute(next.path, next.body) };
    } catch (error) {
      const code = error.serverErrorCode || error.ckErrorCode || error.message;
      answer = {
        sequence,
        error: /^[A-Z_]{3,60}$/.test(code) ? code : "REQUEST_FAILED",
      };
    }
    next = await post(endpoint, answer);
  }
  if (!next.success) throw new Error("CHECK_PHONE");
}

async function postLocal(endpoint, message) {
  const response = await fetch(endpoint, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    credentials: "omit",
    cache: "no-store",
    redirect: "error",
    referrerPolicy: "no-referrer",
    body: JSON.stringify(message),
  });
  if (!response.ok) throw new Error("TRANSFER_FAILED");
  return response.json();
}
