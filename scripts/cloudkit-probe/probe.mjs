export const containerIdentifier = "iCloud.com.georgevina.souschef";
export const marker = "Sous Chef Android Test";
// The private database already scopes this zone to the signed-in owner.
export const ownerTestZone = Object.freeze({ zoneName: "SousChefAndroidTest" });
const types = ["ShoppingItem", "Recipe", "PantryItem"];
const keys = ["name", "title", "checked", "photo", "sourceRaw"];

export function inviteCode(link) {
  const match =
    /^https:\/\/(?:souschefkitchen\.app\/join\/?#|www\.icloud\.com\/share\/)([A-Za-z0-9_-]{8,128})$/.exec(
      link.trim(),
    );
  if (!match) throw new Error("INVALID_INVITE");
  return match[1];
}

function check(response) {
  if (response.hasErrors || response.errors?.length) throw response.errors[0];
  if (response.serverErrorCode) throw response;
  return response;
}

// Resolve before accepting. Never infer the owner from a list of shared kitchens.
export async function inspect(container, code, isolated = false) {
  return inspectKitchen(container, code, "development", isolated ? ownerTestZone.zoneName : "Kitchen");
}

export async function inspectKitchen(container, code, environment, zoneName) {
  return (await resolveInvitation(container, code, environment, zoneName)).zone;
}

export async function resolveInvitation(container, code, environment, zoneName) {
  if (
    !["development", "production"].includes(environment) ||
    !(zoneName === "Kitchen" || (environment === "development" && zoneName === ownerTestZone.zoneName))
  )
    throw new Error("INVALID_ENVIRONMENT");
  const results = check(await container.fetchRecordInfos([code])).results;
  const info = results[0];
  const zone = info?.zoneID;
  if (
    results.length !== 1 ||
    info.containerIdentifier !== containerIdentifier ||
    info.environment !== environment ||
    info.databaseScope !== "SHARED" ||
    info.share?.recordName !== "cloudkit.zoneshare" ||
    zone?.zoneName !== zoneName ||
    !zone.ownerRecordName ||
    zone.ownerRecordName === "_defaultOwner"
  ) {
    throw new Error(environment === "development" ? "NOT_DEVELOPMENT_KITCHEN" : "INVALID_INVITE");
  }
  // Only show a title supplied by the resolved share, never an incoming
  // message or URL. Keep the label separate from the database zone ID.
  const field = info.share.fields?.["cloudkit.title"];
  const title =
    field?.type === "STRING" && typeof field.value === "string"
      ? field.value
          .replace(/[\u0000-\u001f\u007f\u202a-\u202e\u2066-\u2069]/gu, " ")
          .trim()
          .slice(0, 120)
      : "";
  return { zone: { zoneName: zone.zoneName, ownerRecordName: zone.ownerRecordName }, title };
}

function sameZone(a, b) {
  return a?.zoneName === b.zoneName && (b === ownerTestZone || a.ownerRecordName === b.ownerRecordName);
}

// Look up only the named private test zone. Do not enumerate the user's other zones.
export async function resolveOwnerZone(db, userRecordName) {
  if (!userRecordName) throw new Error("MISSING_OWNER_IDENTITY");
  const explicit = Object.freeze({
    ...ownerTestZone,
    ownerRecordName: userRecordName,
  });
  let response;
  try {
    response = check(await db.fetchRecordZones([explicit]));
  } catch (error) {
    if ((error.serverErrorCode || error.ckErrorCode) !== "ZONE_NOT_FOUND") throw error;
    response = check(await db.fetchRecordZones([ownerTestZone]));
  }
  const result = response.zones?.[0]?.zoneID;
  if (response.zones?.length !== 1 || result?.zoneName !== ownerTestZone.zoneName) {
    throw new Error("UNEXPECTED_ZONE");
  }
  if (!result.ownerRecordName || result.ownerRecordName === "_defaultOwner") return ownerTestZone;
  if (result.ownerRecordName !== userRecordName) throw new Error("UNEXPECTED_OWNER");
  return explicit;
}

export async function join(container, code, zone, isolated = false) {
  const fresh = await inspect(container, code, isolated);
  if (!sameZone(fresh, zone)) throw new Error("INVITATION_CHANGED");
  check(await container.acceptShares([code]));
  // The caller must also read the exact shared zone before enabling edits.
}

export async function readKitchen(db, zoneID) {
  const records = new Map();
  let syncToken;
  // Fresh snapshot each time. Keep the probe bounded, never present a partial result.
  for (let page = 0; page < 20; page++) {
    const request = { zoneID, desiredRecordTypes: types, desiredKeys: keys, resultsLimit: 100 };
    if (syncToken) request.syncToken = syncToken;
    const { zones } = check(await db.fetchRecordZoneChanges([request]));
    const result = zones[0];
    if (zones.length !== 1 || !sameZone(result?.zoneID, zoneID) || !Array.isArray(result.records)) {
      throw new Error("UNEXPECTED_ZONE");
    }
    for (const record of result.records) {
      check(record);
      if (record.deleted) records.delete(record.recordName);
      else if (types.includes(record.recordType)) records.set(record.recordName, record);
    }
    if (!result.moreComing) return [...records.values()];
    if (!result.syncToken || result.syncToken === syncToken) throw new Error("MISSING_CURSOR");
    syncToken = result.syncToken;
  }
  throw new Error("TEST_KITCHEN_TOO_LARGE");
}

export function canWrite(records) {
  return records.some((r) => r.recordType === "PantryItem" && r.fields?.name?.value === marker);
}

export function newItem() {
  const recordName = crypto.randomUUID().toUpperCase();
  const now = Date.now();
  return {
    recordType: "ShoppingItem",
    recordName,
    fields: {
      name: { value: "Android test " + recordName.slice(0, 8), type: "STRING" },
      checked: { value: 0, type: "INT64" },
      sourceRaw: { value: "manual", type: "STRING" },
      createdAt: { value: now, type: "TIMESTAMP" },
      updatedAt: { value: now, type: "TIMESTAMP" },
    },
  };
}

// Retry the same UUID after an ambiguous network failure. Never overwrite an
// existing row, even if the owner already checked it off on the iPhone.
export async function sendItem(db, zoneID, item) {
  const records = await readKitchen(db, zoneID);
  if (!canWrite(records)) throw new Error("TEST_MARKER_REQUIRED");
  if (!records.some((r) => r.recordName === item.recordName)) {
    const result = check(await db.newRecordsBatch({ zoneID }).create(item).commit());
    if (result.records[0]?.recordName !== item.recordName) throw new Error("CREATE_UNCONFIRMED");
  }
  const { records: saved } = check(await db.fetchRecords([item.recordName], { zoneID, desiredKeys: keys }));
  if (
    saved.length !== 1 ||
    saved[0].recordName !== item.recordName ||
    saved[0].recordType !== "ShoppingItem" ||
    saved[0].fields?.name?.value !== item.fields.name.value ||
    saved[0].fields?.sourceRaw?.value !== "manual"
  ) {
    throw new Error("READBACK_FAILED");
  }
}
