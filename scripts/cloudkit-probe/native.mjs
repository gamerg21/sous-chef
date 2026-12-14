import { marker, ownerTestZone, readKitchen } from "./probe.mjs";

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

const maxBytes = 1_500_000;
async function digest(bytes) {
  const hash = await crypto.subtle.digest("SHA-256", bytes);
  return Array.from(new Uint8Array(hash), (b) => b.toString(16).padStart(2, "0")).join("");
}

// Keep signed URLs inside the paired page. Bound both the wire size and
// memory use even if the host omits Content-Length or sends chunked data.
async function readImage(url) {
  const res = await fetch(url, {
    credentials: "omit",
    cache: "no-store",
    redirect: "error",
    referrerPolicy: "no-referrer",
    signal: AbortSignal.timeout(20000),
  });
  if (!res.ok || !res.body) throw new Error("PHOTO_UNAVAILABLE");
  const reader = res.body.getReader();
  const parts = [];
  let size = 0;
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      size += value.length;
      if (size > maxBytes) throw new Error("PHOTO_TOO_LARGE");
      parts.push(value);
    }
  } finally {
    await reader.cancel();
  }
  if (!size) throw new Error("PHOTO_UNAVAILABLE");
  return new Uint8Array(await new Blob(parts).arrayBuffer());
}

function photoBridge() {
  const urls = new Map(),
    cache = new Map(),
    staged = new Map(),
    deferred = new Map();
  let total = 0;
  function location(asset) {
    if (typeof asset.downloadURL !== "string") throw new Error("PHOTO_UNAVAILABLE");
    const url = new URL(asset.downloadURL.replace("${f}", "photo.jpg"));
    if (
      url.protocol !== "https:" ||
      url.port ||
      url.username ||
      url.password ||
      ![".icloud-content.com", ".icloud.com", ".apple-cloudkit.com"].some((s) => url.hostname.endsWith(s))
    )
      throw new Error("INVALID_PHOTO_URL");
    return url;
  }
  function encode(bytes) {
    let binary = "";
    for (let i = 0; i < bytes.length; i += 16384)
      binary += String.fromCharCode(...bytes.subarray(i, i + 16384));
    return { data: btoa(binary) };
  }
  return {
    forget(name) {
      deferred.delete(name);
    },
    defer({ recordName, recordType, recordChangeTag }, asset) {
      if (!recordName || typeof recordChangeTag !== "string" || !recordChangeTag.trim())
        throw new Error("INVALID_RESPONSE");
      deferred.set(recordName, { recordType, recordChangeTag, url: location(asset) });
    },
    async resolve({ recordName, recordType, recordChangeTag }) {
      const entry = deferred.get(recordName);
      if (!entry || entry.recordType !== recordType || entry.recordChangeTag !== recordChangeTag)
        throw new Error("PHOTO_UNAVAILABLE");
      const bytes = await readImage(entry.url);
      deferred.delete(recordName);
      return { recordName, recordType, recordChangeTag, digest: await digest(bytes), ...encode(bytes) };
    },
    async project(asset) {
      const url = location(asset);
      const bytes = await readImage(url);
      const key = await digest(bytes);
      urls.set(key, url);
      cache.set(key, bytes);
      if (cache.size > 8) cache.delete(cache.keys().next().value);
      return { type: "ASSET", value: key };
    },
    async read(key) {
      if (!urls.has(key)) throw new Error("PHOTO_UNAVAILABLE");
      const bytes = cache.get(key) ?? (await readImage(urls.get(key)));
      if ((await digest(bytes)) !== key) throw new Error("PHOTO_MISMATCH");
      return encode(bytes);
    },
    async stage(key, data) {
      if (typeof data !== "string" || data.length > 2_000_000) throw new Error("PHOTO_TOO_LARGE");
      const bytes = Uint8Array.from(atob(data), (c) => c.charCodeAt(0));
      if (!bytes.length || (await digest(bytes)) !== key) throw new Error("PHOTO_MISMATCH");
      total += bytes.length;
      if (total > 24_000_000) throw new Error("BATCH_TOO_LARGE");
      staged.set(key, new Blob([bytes], { type: "image/jpeg" }));
      return { digest: key };
    },
    finishBatch() {
      staged.clear();
      total = 0;
    },
    prepare(record) {
      const field = record.fields?.photo;
      if (!field) return;
      if (!["PantryItem", "Recipe"].includes(record.recordType) || field.type !== "ASSET")
        throw new Error("INVALID_REQUEST");
      if (field.value === null) return;
      if (!staged.has(field.value)) throw new Error("PHOTO_UNAVAILABLE");
      field.value = staged.get(field.value);
    },
  };
}

async function project(record, photos, deferPhotos) {
  check(record);
  const { recordName, recordType, recordChangeTag, deleted, zoneID } = record;
  const fields = {};
  let deferredPhoto = false;
  // A later change or tombstone supersedes any earlier page, including
  // its private asset URL. Write receipts still require a fresh digest.
  photos.forget(recordName);
  for (const [key, field] of Object.entries(record.fields ?? {})) {
    if (key === "photo" && ["Recipe", "PantryItem"].includes(recordType) && field.value != null) {
      if (field.type !== "ASSET") throw new Error("INVALID_RESPONSE");
      if (deferPhotos && !deleted) {
        photos.defer(record, field.value);
        deferredPhoto = true;
      } else if (!deleted) fields.photo = await photos.project(field.value);
    } else if (key !== "photo" && field.type !== "ASSET" && field.type !== "ASSET_LIST")
      fields[key] = { type: field.type, value: field.value };
  }
  return {
    recordName,
    recordType,
    recordChangeTag,
    deleted,
    zoneID,
    fields,
    ...(deferredPhoto && { deferredPhoto }),
  };
}

// Share records contain lookup information, opaque identifiers and a share
// URL. Pass only display values for the current household, never the record.
export function visiblePeople(participants, owner, account) {
  if (!Array.isArray(participants) || !participants.length || participants.length > 100) return;
  function label(value) {
    if (typeof value !== "string") return "";
    return value
      .replace(/[\u0000-\u001f\u007f\u202a-\u202e\u2066-\u2069]/gu, " ")
      .trim()
      .slice(0, 160);
  }
  const people = [];
  for (const row of participants) {
    if (row.acceptanceStatus === "REMOVED") continue;
    const isOwner = row.type === "OWNER";
    if (!isOwner && !["PRIVATE_USER", "USER", "ADMINISTRATOR", "PUBLIC_USER"].includes(row.type)) return;
    if (!isOwner && !["ACCEPTED", "PENDING", "INVITED"].includes(row.acceptanceStatus)) return;
    const identity = row.userIdentity ?? row;
    const id = identity.userRecordName;
    if (id && id !== "_defaultOwner" && (id === owner) !== isOwner) return;
    const me = isOwner ? owner === account : id === account;
    const invited = !isOwner && ["PENDING", "INVITED"].includes(row.acceptanceStatus);
    if (me && invited) return;
    const components = identity.nameComponents;
    const name = [label(components?.givenName), label(components?.familyName)].filter(Boolean).join(" ");
    const lookup = identity.lookupInfo;
    const address =
      invited && account === owner && (label(lookup?.emailAddress) || label(lookup?.phoneNumber));
    people.push({
      owner: isOwner,
      me,
      invited,
      ...(name && { name }),
      ...(address && address !== name && { address }),
    });
  }
  if (people.filter((p) => p.owner).length !== 1 || people.filter((p) => p.me).length > 1) return;
  return people;
}

export async function nativeSync(container, endpoint, zone, post = postLocal) {
  return exchange(container, zone, (message) => post(endpoint, message), "development");
}

// The Custom Tab uses a verified message port, never a URL from the page.
// The USB probe above always retains the development zone and marker.
export async function exchange(
  container,
  zone,
  post,
  environment,
  expectedAccount,
  leaving = false,
  personal = false,
  setupActive,
  ownerSession,
  active = () => true,
) {
  if (!["production", "development"].includes(environment)) throw new Error("INVALID_ENVIRONMENT");
  const production = environment === "production";
  const zoneName = production ? "Kitchen" : ownerTestZone.zoneName;
  const identity = await container.fetchCurrentUserIdentity();
  const account = identity.userRecordName;
  if (expectedAccount && account !== expectedAccount) throw new Error("ACCOUNT_CHANGED");
  const creating = typeof setupActive === "function";
  if (creating && (zone !== null || leaving || personal || !expectedAccount))
    throw new Error("INVALID_SESSION");
  const removing = ownerSession?.mode === "remove";
  if (
    ownerSession &&
    (!["owner", "remove"].includes(ownerSession.mode) ||
      !expectedAccount ||
      zone !== null ||
      creating ||
      leaving ||
      personal ||
      typeof ownerSession.active !== "function")
  )
    throw new Error("INVALID_SESSION");
  const resume = zone === "resume";
  const shared = !!zone;
  if (personal && (zone !== null || leaving || !expectedAccount)) throw new Error("INVALID_SESSION");
  if (leaving && (!resume || !expectedAccount)) throw new Error("INVALID_SESSION");
  if (
    !account ||
    (shared &&
      !resume &&
      (zone.zoneName !== zoneName ||
        !zone.ownerRecordName ||
        zone.ownerRecordName === "_defaultOwner" ||
        zone.ownerRecordName === account))
  )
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
      id?.zoneName !== zoneName ||
      (shared
        ? !owner || id.ownerRecordName !== owner
        : ![undefined, "_defaultOwner", owner].includes(id.ownerRecordName))
    )
      throw new Error("UNEXPECTED_ZONE");
  }
  let photos = photoBridge();
  let conflicts = 0;
  let nextToken;
  const cursors = new Set();
  let interrupted = false;
  async function projectAll(rows, deferPhotos = false) {
    const projected = [];
    for (const row of rows) {
      if (row.zoneID) verify(row.zoneID);
      projected.push(await project(row, photos, deferPhotos));
    }
    return projected;
  }
  let marked = production;
  let complete = false;
  function requireActive() {
    if (!active()) throw new Error("CANCELLED");
  }
  async function checkCaller() {
    requireActive();
    const user = await container.fetchCurrentUserIdentity();
    requireActive();
    if (user?.userRecordName !== account) throw new Error("ACCOUNT_CHANGED");
    return { userRecordName: account };
  }
  let setupRequested = false;
  let created = false;
  async function setupCheck() {
    await checkCaller();
    if (!setupActive()) throw new Error("CANCELLED");
  }
  async function createPersonal(body) {
    if (
      setupRequested ||
      Object.keys(body).length !== 1 ||
      body.zoneID?.zoneName !== zoneName ||
      Object.keys(body.zoneID).length !== 1
    )
      throw new Error("INVALID_REQUEST");
    setupRequested = true;
    const zoneID = { zoneName };
    await setupCheck();
    const lookup = await db.fetchRecordZones([zoneID]);
    // Only an explicit, scoped missing-zone response permits a create.
    // A timeout, permission error or deleted zone is never sufficient.
    if (lookup.zones?.length) {
      check(lookup);
      verify(lookup.zones[0].zoneID);
      throw new Error("KITCHEN_EXISTS");
    }
    const missing = lookup.errors?.[0];
    if (lookup.errors?.length !== 1 || missing.serverErrorCode !== "ZONE_NOT_FOUND") {
      check(lookup);
      throw new Error("SETUP_UNCONFIRMED");
    }
    verify(missing.zoneID);
    await setupCheck();
    const saved = check(await db.saveRecordZones([{ zoneID }]));
    if (saved.zones?.length !== 1) throw new Error("SETUP_UNCONFIRMED");
    verify(check(saved.zones[0]).zoneID);
    await setupCheck();
    if (!production) {
      // Never add a marker to an existing, unverified or nonempty kitchen.
      const page = await readPage({ zoneID });
      if (page.moreComing !== false || page.records?.length !== 0) throw new Error("SETUP_UNCONFIRMED");
      const now = Date.now();
      const item = {
        recordName: crypto.randomUUID().toUpperCase(),
        recordType: "PantryItem",
        fields: {
          name: { type: "STRING", value: marker },
          quantity: { type: "DOUBLE", value: 1 },
          unit: { type: "STRING", value: "each" },
          locationRaw: { type: "STRING", value: "pantry" },
          createdAt: { type: "TIMESTAMP", value: now },
          updatedAt: { type: "TIMESTAMP", value: now },
        },
      };
      await setupCheck();
      const result = check(await db.newRecordsBatch({ zoneID, atomic: true }).create(item).commit());
      if (result.records?.length !== 1 || check(result.records[0]).recordName !== item.recordName)
        throw new Error("SETUP_UNCONFIRMED");
      await setupCheck();
    }
    created = true;
    return { created, account, zoneID };
  }
  // A participant exits by deleting only the zone-wide share from their
  // shared database. The owner’s private database is never a valid target.
  let attempted = false;
  let left = false;
  let removed = false;
  async function leave(body) {
    if (attempted || !shared || !resume || Object.keys(body).length !== 1) throw new Error("INVALID_REQUEST");
    attempted = true;
    verify(body.zoneID);
    if (typeof owner !== "string" || !owner.trim()) throw new Error("UNEXPECTED_ZONE");
    const zoneID = { zoneName, ownerRecordName: owner };
    await checkCaller();
    if (!production) {
      const rows = await readKitchen(db, zoneID);
      if (
        !rows.some((r) => {
          if (r.zoneID) verify(r.zoneID);
          return r.recordType === "PantryItem" && r.fields?.name?.value === marker;
        })
      )
        throw new Error("TEST_MARKER_REQUIRED");
    }
    const recordName = "cloudkit.zoneshare";
    const recordType = "cloudkit.share";
    const found = check(await db.fetchRecords([recordName], { zoneID }));
    if (found.records?.length !== 1) throw new Error("UNEXPECTED_SHARE");
    const record = check(found.records[0]);
    if (record.zoneID) verify(record.zoneID);
    const { recordChangeTag } = record;
    if (
      record.recordName !== recordName ||
      record.recordType !== recordType ||
      typeof recordChangeTag !== "string" ||
      !recordChangeTag ||
      record.deleted
    )
      throw new Error("UNEXPECTED_SHARE");
    await checkCaller();
    const batch = db.newRecordsBatch({ zoneID, atomic: true });
    batch.delete({ recordName, recordType, recordChangeTag });
    requireActive();
    const result = check(await batch.commit());
    if (result.records?.length !== 1) throw new Error("LEAVE_UNCONFIRMED");
    const receipt = check(result.records[0]);
    if (receipt.zoneID) verify(receipt.zoneID);
    if (receipt.recordName !== recordName || receipt.deleted !== true) throw new Error("LEAVE_UNCONFIRMED");
    left = true;
    return { left, zoneID, account };
  }

  // Fetch the zone share once after a complete, marked snapshot. A missing
  // share or roster permission never implies a revoked kitchen.
  async function readPeople(zoneID) {
    const recordName = "cloudkit.zoneshare";
    let people;
    try {
      const result = check(await db.fetchRecords([recordName], { zoneID }));
      if (result.records?.length === 1) {
        const share = check(result.records[0]);
        if (share.zoneID) verify(share.zoneID);
        if (share.recordName === recordName && share.recordType === "cloudkit.share" && !share.deleted)
          people = visiblePeople(share.participants, owner, account);
      }
    } catch (error) {
      const code = error.serverErrorCode || error.ckErrorCode || error.message;
      if (code === "UNEXPECTED_ZONE" || code === "ACCOUNT_CHANGED") throw error;
      if (!shared && code === "UNKNOWN_ITEM" && error.recordName === recordName)
        people = [{ owner: true, me: true, invited: false }];
    }
    try {
      await checkCaller();
    } catch (error) {
      // Do not translate a caller error into evidence of a removed zone.
      if (error.message === "ACCOUNT_CHANGED") throw error;
      throw new Error("IDENTITY_UNAVAILABLE");
    }
    return people;
  }

  async function readPage(request) {
    try {
      const result = await db.fetchRecordZoneChanges([request]);
      const page = result.zones?.[0];
      if (page?.zoneID) verify(page.zoneID);
      check(result);
      if (result.zones?.length !== 1) throw new Error("UNEXPECTED_ZONE");
      check(page);
      verify(page.zoneID);
      return page;
    } catch (error) {
      const code = error.serverErrorCode || error.ckErrorCode;
      const checkAccess = [
        "ZONE_NOT_FOUND",
        "USER_DELETED_ZONE",
        "PERMISSION_FAILURE",
        "UNKNOWN_ITEM",
        "NOT_FOUND",
      ];
      if (!resume || !checkAccess.includes(code)) throw error;
      if (error.zoneID) verify(error.zoneID);
      // A changes request can fail for reasons unrelated to membership.
      // Only an independent lookup of this exact shared zone can confirm
      // removal. In particular, never accept an unscoped SDK error.
      await checkCaller();
      const zoneID = { zoneName, ownerRecordName: owner };
      const lookup = await db.fetchRecordZones([zoneID]);
      const zones = lookup.zones ?? [];
      const errors = lookup.errors ?? [];
      if (
        !Array.isArray(zones) ||
        !Array.isArray(errors) ||
        zones.length + errors.length !== 1 ||
        lookup.serverErrorCode ||
        lookup.ckErrorCode
      )
        throw new Error("ACCESS_UNCONFIRMED");
      const result = errors[0] ?? zones[0];
      if (!result?.zoneID) throw new Error("ACCESS_UNCONFIRMED");
      verify(result.zoneID);
      const reason = result.serverErrorCode || result.ckErrorCode;
      if (!["ZONE_NOT_FOUND", "USER_DELETED_ZONE", "PERMISSION_FAILURE"].includes(reason)) throw error;
      await checkCaller();
      removed = true;
      return null;
    }
  }

  // A failed record or asset request is never evidence of a removed zone.
  // Require a separate scoped lookup by the same, previously connected owner.
  const privateID = { zoneName };
  let absent = false;
  let removalRequested = false;
  let finalToken;
  async function ownerCheck() {
    await checkCaller();
    if (!ownerSession.active()) throw new Error("CANCELLED");
  }
  async function confirmMissing() {
    await ownerCheck();
    const lookup = await db.fetchRecordZones([privateID]);
    const error = lookup.errors?.[0];
    if (
      lookup.zones?.length ||
      lookup.errors?.length !== 1 ||
      !["ZONE_NOT_FOUND", "USER_DELETED_ZONE"].includes(error?.serverErrorCode)
    )
      throw new Error("REMOVAL_UNCONFIRMED");
    verify(error.zoneID);
    await ownerCheck();
    absent = true;
  }
  async function removePersonal(body) {
    if (
      removalRequested ||
      !complete ||
      !marked ||
      !finalToken ||
      Object.keys(body).length !== 1 ||
      body.zoneID?.zoneName !== zoneName ||
      Object.keys(body.zoneID).length !== 1
    )
      throw new Error("INVALID_REQUEST");
    removalRequested = true;
    await ownerCheck();
    const changes = await readPage({ zoneID: privateID, syncToken: finalToken });
    if (changes.moreComing !== false || changes.records?.length !== 0) throw new Error("KITCHEN_CHANGED");
    await ownerCheck();
    const result = check(await db.deleteRecordZones([privateID]));
    if (result.zones?.length !== 1) throw new Error("REMOVAL_UNCONFIRMED");
    const receipt = check(result.zones[0]);
    verify(receipt.zoneID);
    if (receipt.deleted !== true) throw new Error("REMOVAL_UNCONFIRMED");
    await confirmMissing();
    return { removed: true, account, zoneID: privateID };
  }

  async function execute(path, body) {
    if (interrupted) throw new Error("INVALID_REQUEST");
    if (path === "public/users/caller") return checkCaller();
    if (removed || absent) throw new Error("INVALID_REQUEST");
    if (removing) {
      if (path === "private/household/remove") return removePersonal(body);
      if (path !== "private/changes/zone") throw new Error("INVALID_REQUEST");
    }
    if (creating) {
      if (path === "private/household/create") return createPersonal(body);
      if (!created || path !== "private/changes/zone") throw new Error("INVALID_REQUEST");
    }
    if (leaving) {
      if (path !== "shared/household/leave") throw new Error("INVALID_REQUEST");
      return leave(body);
    }
    if (path === scope + "/changes/zone") {
      if (body.zones?.length !== 1 || complete) throw new Error("INVALID_REQUEST");
      const request = body.zones[0];
      verify(request.zoneID);
      if (conflicts > 1 || request.syncToken !== nextToken) throw new Error("INVALID_REQUEST");
      if (removing) await ownerCheck();
      else await checkCaller();
      let page;
      try {
        if (removing) {
          // Inspect the entire zone, including any newly introduced record types.
          page = await readPage({
            zoneID: privateID,
            resultsLimit: 10,
            ...(finalToken && { syncToken: finalToken }),
          });
          if (
            !page.syncToken ||
            typeof page.syncToken !== "string" ||
            page.records.some(
              (r) => !r.deleted && !kinds.has(r.recordType) && r.recordType !== "cloudkit.share",
            )
          )
            throw new Error("KITCHEN_CHANGED");
        } else page = await readPage(request);
      } catch (error) {
        if (
          !ownerSession ||
          !["ZONE_NOT_FOUND", "USER_DELETED_ZONE"].includes(error.serverErrorCode) ||
          !error.zoneID
        )
          throw error;
        verify(error.zoneID);
        await confirmMissing();
        return { absent: true, account, zoneID: privateID };
      }
      if (removed) return { membershipEnded: true, account, zoneID: { zoneName, ownerRecordName: owner } };
      if (typeof page.moreComing !== "boolean" || !Array.isArray(page.records))
        throw new Error("INCOMPLETE_SNAPSHOT");
      if (
        page.moreComing &&
        (typeof page.syncToken !== "string" || !page.syncToken.trim() || cursors.has(page.syncToken))
      )
        throw new Error("INCOMPLETE_SNAPSHOT");
      // Only a failed zone read can end membership. A record or asset
      // error inside a successful page must never discard the local cache.
      const visible = removing
        ? page.records.filter((row) => row.recordType !== "cloudkit.share")
        : page.records;
      const deferPhotos = !removing && !creating && body.deferPhotos === true;
      const records = await projectAll(visible, deferPhotos).catch((error) => {
        if (["ZONE_NOT_FOUND", "USER_DELETED_ZONE"].includes(error.serverErrorCode || error.ckErrorCode))
          throw new Error("INCOMPLETE_SNAPSHOT");
        throw error;
      });
      if (records.some((r) => !r.deleted && r.recordType === "PantryItem" && r.fields.name?.value === marker))
        marked = true;
      // Asset projection and the final roster lookup can both take time.
      // Verify the caller after those awaits, before releasing this page.
      let people;
      if (creating) await setupCheck();
      else if (removing) await ownerCheck();
      else if (!personal && !page.moreComing && marked && body.includePeople === true)
        people = await readPeople(request.zoneID);
      else await checkCaller();
      complete = !page.moreComing;
      if (page.moreComing) cursors.add(page.syncToken);
      nextToken = page.syncToken;
      if (removing) finalToken = page.syncToken;
      return {
        zones: [
          {
            zoneID: page.zoneID,
            moreComing: page.moreComing,
            syncToken: page.syncToken,
            ...(people && { people }),
            records,
          },
        ],
      };
    }
    if (complete && marked && path === scope + "/photos/read") {
      await checkCaller();
      const image = body.recordName === undefined ? await photos.read(body.digest) : await photos.resolve(body);
      await checkCaller();
      return image;
    }
    // A private preview never stages an asset, modifies a record or reads a roster.
    if (personal) throw new Error("INVALID_REQUEST");
    if (complete && marked && path === scope + "/photos/stage") {
      await checkCaller();
      return photos.stage(body.digest, body.data);
    }
    if (path !== scope + "/records/modify" || !complete || !marked || body.atomic !== true)
      throw new Error("INVALID_REQUEST");
    verify(body.zoneID);
    if (!body.operations?.length || body.operations.length > 200) throw new Error("INVALID_REQUEST");
    await checkCaller();
    const batch = db.newRecordsBatch({ zoneID: body.zoneID, atomic: true });
    for (const { operationType, record } of body.operations) {
      if (
        !["create", "update", "delete"].includes(operationType) ||
        !kinds.has(record.recordType) ||
        !/^[a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12}$/i.test(record.recordName) ||
        (operationType !== "create" && !record.recordChangeTag)
      )
        throw new Error("INVALID_REQUEST");
      if (record.zoneID) verify(record.zoneID);
      photos.prepare(record);
      batch[operationType](record);
    }
    // A page can close while the last identity check is in flight.
    // Once submitted, only a fresh snapshot can settle a missing reply.
    requireActive();
    let result;
    try {
      result = await batch.commit();
    } catch (error) {
      if (!error?.serverErrorCode && !error?.ckErrorCode) throw error;
      if (error.records?.length) throw new Error("UNCONFIRMED_WRITE");
      result = { errors: [error] };
    }
    // CloudKit can report an atomic failure on the siblings before the
    // conflicting row. Never grant a retry for a partial or uncertain write.
    const hasCode = (row) => row?.serverErrorCode || row?.ckErrorCode;
    const failures = result.errors?.length ? result.errors : hasCode(result) ? [result] : [];
    // An inline error alongside a saved record must not look like a
    // definitive rejection. The phone needs its journal to reconcile it.
    if (result.records?.length && (failures.length || result.records.some(hasCode)))
      throw new Error("UNCONFIRMED_WRITE");
    if (failures.length) {
      const codes = failures.map((e) => e.serverErrorCode || e.ckErrorCode);
      const changed = (code) => code === "CONFLICT" || code === "SERVER_RECORD_CHANGED";
      if (codes.some(changed) && codes.every((code) => changed(code) || code === "ATOMIC_ERROR")) {
        // A new read must start at the beginning of the same zone. Drop
        // staging, signed photo URLs and the development marker together.
        conflicts++;
        complete = false;
        marked = production;
        nextToken = undefined;
        cursors.clear();
        photos = photoBridge();
        throw new Error("WRITE_CONFLICT");
      }
      if (
        codes.includes("PERMISSION_FAILURE") &&
        codes.every((code) => changed(code) || code === "ATOMIC_ERROR" || code === "PERMISSION_FAILURE")
      )
        throw new Error("WRITE_DENIED");
      if (codes.length > 1) throw new Error("UNCONFIRMED_WRITE");
    }
    check(result);
    photos.finishBatch();
    // Once the batch has returned, a failure inspecting its assets or
    // rechecking identity is not evidence that the write was rejected.
    try {
      const records = await projectAll(result.records);
      await checkCaller();
      return { records };
    } catch (error) {
      if (error.message === "ACCOUNT_CHANGED") throw error;
      throw new Error("UNCONFIRMED_WRITE");
    }
  }
  let next = await post({
    sequence: 0,
    environment,
    zone: zoneName,
    account,
    shared,
    owner,
    resume,
    ...(leaving ? { leaving: true } : {}),
    ...(personal ? { personal: true } : {}),
    ...(creating ? { creating: true } : {}),
    ...(removing ? { removing: true } : {}),
  });
  let sequence = 0;
  let lastError = false;
  while (!next.done) {
    requireActive();
    if (next.sequence !== ++sequence) throw new Error("INVALID_SEQUENCE");
    let answer;
    try {
      answer = { sequence, response: await execute(next.path, next.body) };
    } catch (error) {
      const code = error.serverErrorCode || error.ckErrorCode || error.message;
      if (code === "ACCOUNT_CHANGED" || code === "UNCONFIRMED_WRITE") {
        // Never resume a partial snapshot or staged upload after a switch,
        // even if the original account is selected again in this tab.
        interrupted = true;
        photos = photoBridge();
      }
      answer = {
        sequence,
        error: /^[A-Z_]{3,60}$/.test(code) ? code : "REQUEST_FAILED",
      };
    }
    lastError = !!answer.error;
    next = await post(answer);
  }
  // Only a normal sync can end with a durable decision on the phone.
  // Never report a completed transfer or mask a failed read or write.
  if (Object.hasOwn(next, "review")) {
    if (
      next.done !== true ||
      next.success !== false ||
      Object.keys(next).length !== 3 ||
      !["purchase", "amount", "recipe"].includes(next.review) ||
      !complete || !marked || interrupted || lastError ||
      leaving || personal || creating || removing || removed || absent
    )
      throw new Error("CHECK_PHONE");
    return { review: next.review };
  }
  if (
    !next.success ||
    interrupted ||
    (leaving && !left) ||
    (removing && !absent) ||
    (creating && !created) ||
    ((personal || creating) && (!complete || !marked))
  )
    throw new Error("CHECK_PHONE");
  if (absent) return "offline";
  // The app can acknowledge a verified exit and request another handshake.
  // Never carry a shared zone, asset map or permissions into the next read.
  if (next.reopen === true && next.success === true && (left || removed)) return left ? "left" : "removed";
  if (removed) return "ended";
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
