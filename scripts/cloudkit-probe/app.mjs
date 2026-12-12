import {
  containerIdentifier,
  inspect,
  inviteCode,
  join,
  readKitchen,
  canWrite,
  marker,
  newItem,
  sendItem,
} from "./probe.mjs";

const el = (id) => document.getElementById(id);
// Pin the mode for the lifetime of this page, including the second check before joining.
const isolated = location.hash === "#isolated";
if (isolated) document.querySelector("header small").textContent = "Isolated Android test";
let container, code, zone, pending;
let busy = false;
const db = () => container.sharedCloudDatabase;

function report(text, error = false) {
  el("status").textContent = text;
  el("status").classList.toggle("error", error);
  const entry = document.createElement("li");
  entry.textContent = text;
  el("log").prepend(entry);
  if (el("log").children.length > 20) el("log").lastChild.remove();
}

function clearResults() {
  el("results").replaceChildren();
  el("photo").hidden = true;
  el("photo").removeAttribute("src");
  el("photoStatus").textContent = "";
  el("write").hidden = true;
}

function discard() {
  pending = code = zone = undefined;
  el("queue").hidden = false;
  el("send").hidden = true;
  el("pending").textContent = el("invite").value = "";
  el("verified").hidden = el("kitchen").hidden = true;
  clearResults();
}

function action(id, task) {
  el(id).onclick = async () => {
    if (busy) return;
    busy = true;
    const button = el(id);
    button.disabled = true;
    try {
      await task();
    } catch (e) {
      const raw = e.serverErrorCode || e.ckErrorCode || e.message;
      const reason = /^[A-Z_]{3,60}$/.test(raw) ? raw : "REQUEST_FAILED";
      if (
        id !== "start" &&
        [
          "AUTHENTICATION_REQUIRED",
          "AUTHENTICATION_FAILED",
          "NOT_AUTHENTICATED",
          "PERMISSION_FAILURE",
          "ACCESS_DENIED",
          "ZONE_NOT_FOUND",
          "USER_DELETED_ZONE",
        ].includes(reason)
      ) {
        discard();
        el("invitation").hidden = false;
        report("Access denied or expired. Shared data and queue cleared. " + reason, true);
      } else {
        if (!el("kitchen").hidden) clearResults();
        report(
          id + " failed · " + reason + (pending ? " · Item retained. Refresh before retrying." : ""),
          true,
        );
      }
    } finally {
      button.disabled = false;
      busy = false;
    }
  };
}

action("start", async () => {
  const apiToken = el("token").value.trim();
  el("token").value = "";
  if (!apiToken) throw new Error("TOKEN_REQUIRED");
  report("Connecting to Apple…");
  if (!window.CloudKit) {
    await new Promise((resolve, reject) => {
      const script = document.createElement("script");
      script.src = "https://cdn.apple-cloudkit.com/ck/2/cloudkit.js";
      script.onload = resolve;
      script.onerror = () => reject(new Error("SDK_UNAVAILABLE"));
      document.head.append(script);
    });
  }
  const ck = window.CloudKit;
  ck.configure({
    containers: [
      { containerIdentifier, environment: "development", apiTokenAuth: { apiToken, persist: false } },
    ],
  });
  container = ck.getDefaultContainer();
  const identity = await container.setUpAuth();
  el("setup").hidden = true;
  if (!identity) {
    report("Use Apple’s sign-in button to continue.");
    try {
      await container.whenUserSignsIn();
    } catch (error) {
      el("setup").hidden = false;
      throw error;
    }
  }
  container.whenUserSignsOut().then(() => {
    discard();
    location.reload();
  });
  el("invitation").hidden = false;
  report("Signed in. Check a test invitation.");
});

el("invite").oninput = () => {
  el("verified").hidden = true;
};
action("inspect", async () => {
  const link = el("invite").value;
  discard();
  code = inviteCode(link);
  zone = await inspect(container, code, isolated);
  el("verified").hidden = false;
  report("Development share verified.");
});

async function openKitchen(accept) {
  if (accept) await join(container, code, zone, isolated);
  code = undefined;
  el("invitation").hidden = true;
  el("kitchen").hidden = false;
  await refresh();
}
action("join", () => openKitchen(true));
action("resume", () => openKitchen(false));
action("refresh", refresh);

async function refresh() {
  clearResults();
  const records = await readKitchen(db(), zone);
  for (const [type, label] of [
    ["PantryItem", "Pantry"],
    ["Recipe", "Recipes"],
    ["ShoppingItem", "Shopping"],
  ]) {
    const rows = records.filter((r) => r.recordType === type);
    const line = document.createElement("p");
    line.textContent =
      label +
      " (" +
      rows.length +
      ") · " +
      rows
        .slice(0, 8)
        .map((r) => {
          const fields = r.fields;
          return (
            (fields.checked?.value == 1 ? "✓ " : "") +
            (fields.title?.value || fields.name?.value || "Unnamed")
          );
        })
        .join(", ");
    el("results").append(line);
  }
  const asset = records.find((r) => r.fields?.photo?.value?.downloadURL)?.fields.photo.value;
  el("photoStatus").textContent = "No photo found.";
  if (asset) {
    const photo = el("photo");
    el("photoStatus").textContent = "Loading shared photo…";
    photo.onload = () => {
      photo.hidden = false;
      el("photoStatus").textContent = "Photo decoded.";
    };
    photo.onerror = () => {
      el("photoStatus").textContent = "Photo unavailable.";
    };
    photo.src = asset.downloadURL.replace("${f}", "photo.jpg");
  }
  el("write").hidden = !canWrite(records);
  report(canWrite(records) ? "Shared kitchen loaded." : "Read only. Missing pantry marker “" + marker + "”.");
}

action("queue", () => {
  pending = newItem();
  el("pending").textContent = pending.fields.name.value;
  el("queue").hidden = true;
  el("send").hidden = false;
  report("Queued in this tab. Nothing sent yet.");
});

action("send", async () => {
  if (!navigator.onLine) return report("Offline. Item retained in this tab.", true);
  await sendItem(db(), zone, pending);
  pending = undefined;
  el("queue").hidden = false;
  el("send").hidden = true;
  el("pending").textContent = "";
  report("Shopping item verified by ID in the shared zone.");
  await refresh();
});
