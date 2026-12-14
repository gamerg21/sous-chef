import { manage, deliver } from "./manage.mjs";
import { site } from "./site.mjs";
import { openPort } from "./port.mjs";
import { containerIdentifier, resolveInvitation, inviteCode } from "./probe.mjs";
import { exchange } from "./native.mjs";

const el = (id) => document.getElementById(id);
const status = (text) => {
  el("status").textContent = text;
};
let channel, container, invitation, account;
let working = false,
  transferring = false,
  acceptanceRequested = false,
  done = false;

function clearInvitation() {
  invitation = undefined;
  el("link").value = "";
  el("kitchen").textContent = "Joining a household?";
  el("verified").hidden = true;
}

async function stop(text, reason) {
  if (done) return;
  if (
    reason &&
    acceptanceRequested &&
    !transferring &&
    !["ACCOUNT_CHANGED", "INVALID_INVITATION", "AUTHENTICATION_REQUIRED"].includes(reason)
  ) {
    reason = "JOIN_UNCONFIRMED";
    text =
      "Couldn’t confirm whether you joined. Reopen the invitation and choose “I already joined” to check access.";
  }
  done = true;
  clearTimeout(timeout);
  clearInvitation();
  el("management").replaceChildren();
  for (const id of ["setup", "actions", "cancel", "apple-sign-in-button"]) el(id).hidden = true;
  status(text);
  // This is a foreground shortcut only. No result, invite, token or
  // kitchen identifier travels in the URL. Chrome needs an explicit tap.
  if (channel) {
    el("back").href = `intent://household/return#Intent;scheme=souschef;package=${site.appId};end`;
    el("return").hidden = false;
  }
  if (reason && channel && transferring) {
    // A completed exchange can report a failed sync. Its final reply has
    // already closed the conversation and must not trigger a second frame.
    if (["CANCELLED", "AUTHENTICATION_REQUIRED", "TIMEOUT"].includes(reason)) channel.interrupt();
  } else if (reason && channel) {
    try {
      await channel.post({ sequence: 0, error: reason });
    } catch {
      /* The app may have closed. */
    }
  }
  channel?.close();
}

const timeout = setTimeout(
  () => stop("This connection expired. Start again from Household.", "TIMEOUT"),
  280000,
);

let pairing = false;

async function pair(event) {
  if (
    done ||
    channel ||
    pairing ||
    window.top !== window ||
    location.origin !== site.origin ||
    location.pathname !== "/" ||
    location.search ||
    location.hash
  )
    return;
  const opening = openPort(event, site, () => {
    void stop("Connection closed on your phone. Return to Sous Chef to check your kitchen.");
  });
  if (!opening) return;
  pairing = true;
  const session = await opening;
  pairing = false;
  if (!session) return;
  if (done) return session.close();
  channel = session;
  window.removeEventListener("message", pair);
  el("setup").hidden = el("cancel").hidden = false;
  const development = site.environment === "development";
  el("scope").textContent = development ? "Development" : "Household";
  if (channel.mode === "invite") {
    el("title").textContent = "Household invitation";
    el("explain").textContent = "Use the invited Apple Account. You’ll review the invitation before joining.";
    status(
      development ? "Only an Android test kitchen can open." : "Only accept an invitation you recognize.",
    );
    return;
  }
  if (channel.mode === "remove") {
    el("title").textContent = development ? "Remove test kitchen?" : "Remove kitchen from iCloud?";
    el("explain").textContent = "Sign in with the Apple Account that owns this kitchen.";
    status("You’ll confirm before the kitchen is removed.");
    return;
  }
  if (channel.mode === "create") {
    el("title").textContent = development ? "Create a test kitchen" : "Create your iCloud kitchen";
    el("explain").textContent = "Sign in as the owner. Your local items stay on your phone.";
    status("You’ll confirm before anything is created.");
    return;
  }
  if (channel.mode === "restore") {
    el("title").textContent = "Restore from this phone";
    el("explain").textContent = "Sign in with the Apple Account that owned the saved kitchen.";
    status(development ? "Only the separate test kitchen can open." : "Review missing items in Sous Chef.");
    return;
  }
  if (channel.mode === "personal") {
    el("title").textContent = "Preview your personal kitchen";
    el("explain").textContent =
      "Sign in with the Apple Account that joined the household. This connection can only read your kitchen.";
    status(
      development ? "Only your separate Android test kitchen can be read." : "Review the copy in Sous Chef.",
    );
    return;
  }
  if (channel.mode === "manage") {
    el("title").textContent = "Manage household";
    el("explain").textContent = "Sign in as the kitchen owner. Review each change before it takes effect.";
    status(
      development
        ? "Only the separate Android test kitchen can change here."
        : "Your kitchen stays in iCloud.",
    );
    return;
  }
  if (channel.mode === "leave") {
    el("title").textContent = "Leave this household?";
    el("explain").textContent =
      "Sign in with the Apple Account that joined this kitchen. You’ll confirm before leaving.";
    status(
      development
        ? "This only applies to the Android test kitchen."
        : "This ends your membership across devices.",
    );
    return;
  }
  status(
    development
      ? "Only the separate Android test kitchen can sync here."
      : "Continue with the Apple Account you use for this kitchen.",
  );
}
window.addEventListener("message", pair);
window.addEventListener("pagehide", () => {
  if (!done) void stop("Connection closed. Start again from Household.", "CANCELLED");
});
el("cancel").onclick = () => stop("Connection cancelled. Return to Sous Chef.", "CANCELLED");
el("link").oninput = () => {
  if (invitation?.reviewLocal !== undefined) return;
  invitation = undefined;
  el("kitchen").textContent = "Joining a household?";
  el("verified").hidden = true;
};

function action(id, handler) {
  el(id).onclick = async () => {
    if (working || !channel || done) return;
    working = true;
    el(id).disabled = true;
    try {
      await handler();
    } catch (error) {
      if (done) return;
      if (
        id === "recover" &&
        invitation &&
        !transferring &&
        ![
          "ACCOUNT_CHANGED",
          "OWN_HOUSEHOLD",
          "INVITATION_CHANGED",
          "INVALID_INVITE",
          "NOT_DEVELOPMENT_KITCHEN",
        ].includes(error?.message)
      ) {
        // A connectivity failure during the read-only check should leave
        // the user able to check again, never able to accept twice.
        offerCheck();
      } else if (id === "verify" && error?.message !== "ACCOUNT_CHANGED") {
        clearInvitation();
        status("Couldn’t verify this invitation. Check the account, link and kitchen, then try again.");
      } else {
        const code = ["ACCOUNT_CHANGED", "OWN_HOUSEHOLD", "INVALID_INVITATION"].includes(error?.message)
          ? error.message
          : error?.message === "INVITATION_CHANGED"
            ? "INVALID_INVITATION"
            : "REQUEST_FAILED";
        await stop(
          channel.mode === "leave"
            ? "Couldn’t verify the result. Return to Sous Chef and check Household."
            : "Sync didn’t finish. Return to Household in Sous Chef for details.",
          code,
        );
      }
    } finally {
      working = false;
      el(id).disabled = false;
    }
  };
}

async function verifyAccount() {
  const identity = await container.fetchCurrentUserIdentity();
  if (done || !identity?.userRecordName || identity.userRecordName !== account)
    throw new Error("ACCOUNT_CHANGED");
}

action("connect", async () => {
  status("Connecting to Apple…");
  const persist = el("remember").checked;
  el("setup").hidden = true;
  await new Promise((resolve, reject) => {
    const script = document.createElement("script");
    script.src = "https://cdn.apple-cloudkit.com/ck/2/cloudkit.js";
    script.onload = resolve;
    script.onerror = reject;
    document.head.append(script);
  });
  if (done) return;
  const ck = window.CloudKit;
  ck.configure({
    containers: [
      {
        containerIdentifier,
        environment: site.environment,
        apiTokenAuth: { apiToken: site.apiToken, persist },
      },
    ],
  });
  container = ck.getDefaultContainer();
  const identity = await container.setUpAuth();
  if (done) return;
  if (!identity) {
    status("Sign in with Apple to continue.");
    await container.whenUserSignsIn();
  }
  if (done) return;
  account = (await container.fetchCurrentUserIdentity())?.userRecordName;
  if (done) return;
  if (!account) throw new Error("MISSING_IDENTITY");
  container.whenUserSignsOut().then(() => {
    el("delivery").replaceChildren();
    if (!done) stop("Signed out. Return to Sous Chef.", "AUTHENTICATION_REQUIRED");
  });
  if (channel.mode === "manage") {
    transferring = true;
    status("Checking your kitchen…");
    try {
      const { kind, link } = await manage(channel, site, container, account, status, () => !done);
      if (done) return;
      const inviting = kind === "invite" || kind === "resend";
      await stop(
        inviting
          ? link
            ? "Invitation ready. Share it only with the invited person."
            : "Invitation saved. Reopen Household to check for a private link."
          : "Household updated. Return to Sous Chef.",
      );
      if (link) deliver(link, status);
    } catch (error) {
      await stop(
        error.message === "CANCELLED"
          ? "Cancelled. Return to Sous Chef."
          : error.message === "SHARE_CHANGED"
            ? "The household changed. Review it again in Sous Chef."
            : error.message === "ALREADY_INVITED"
              ? "Already invited. Reopen Household to resend."
              : "Couldn’t confirm the result. Return to Sous Chef and sync before retrying.",
      );
    }
    return;
  }
  el("actions").hidden = false;
  if (channel.mode === "invite") {
    el("sync").hidden = true;
    el("paste").hidden = true;
    status("Checking your invitation with Apple…");
    const reply = await channel.post({
      sequence: 0,
      invitation: true,
      environment: site.environment,
      zone: site.zone,
      account,
    });
    if (done) return;
    const code = reply?.invitation;
    if (typeof code !== "string" || !/^[A-Za-z0-9_-]{8,128}$/.test(code))
      throw new Error("INVALID_INVITATION");
    try {
      await review(code);
    } catch (error) {
      if (["ACCOUNT_CHANGED", "OWN_HOUSEHOLD"].includes(error?.message)) throw error;
      throw new Error("INVALID_INVITATION");
    }
    if (!done) {
      el("title").textContent = "Join kitchen";
      el("cancel").after(el("apple-sign-out-button"));
      el("invitation").hidden = false;
    }
    return;
  }
  el("invitation").hidden = channel.mode !== "connect";
  if (channel.mode === "guest" || channel.mode === "leave") {
    el("return-option").hidden = false;
    if (channel.mode === "guest")
      el("return-label").textContent =
        "Reopen my personal iCloud kitchen on this phone if shared access has ended";
  }
  if (channel.mode === "leave") {
    el("sync").hidden = true;
    el("leave").hidden = false;
    status(
      "You’ll lose access to this kitchen on all devices. Other members keep their access. Reopening your own kitchen won’t upload changes.",
    );
    return;
  }
  if (channel.mode === "remove") {
    el("sync").hidden = true;
    el("removal").hidden = false;
    el("understand").checked = false;
    el("understand").onchange = () => {
      el("remove").disabled = !el("understand").checked;
    };
    status(
      (site.environment === "development"
        ? "This permanently removes only the separate Android test kitchen from iCloud."
        : "This permanently removes your current kitchen and photos from iCloud across devices.") +
        " Your phone keeps an offline copy.",
    );
    return;
  }
  if (channel.mode === "create") {
    const test = site.environment === "development";
    el("sync").textContent = test ? "Create test kitchen" : "Create empty kitchen";
    status(
      test
        ? "Create a separate Android test kitchen with a single test item. Existing kitchens stay unchanged."
        : "Start a kitchen for this Apple Account across your devices. If one exists, setup will stop.",
    );
    return;
  }
  if (channel.mode === "restore") {
    el("sync").textContent = "Open existing kitchen";
    status("This connection only reads your iCloud kitchen. Your offline copy stays on your phone.");
    return;
  }
  if (channel.mode === "personal") {
    el("sync").textContent = "Preview my iCloud kitchen";
    status("Send a snapshot to this phone for review. Nothing will be shared with the household yet.");
    return;
  }
  if (channel.mode !== "connect") el("sync").textContent = "Sync kitchen";
  status(
    channel.mode === "connect"
      ? "Open your own kitchen or check a private invitation."
      : "Sync your changes and check for household updates.",
  );
});

async function transfer(target, reviewLocal) {
  await verifyAccount();
  el("actions").hidden = el("cancel").hidden = true;
  clearInvitation();
  clearTimeout(timeout);
  const leaving = channel.mode === "leave";
  const personal = channel.mode === "personal" || channel.mode === "restore";
  const creating = channel.mode === "create";
  const action = creating
    ? "Creating your kitchen"
    : personal
      ? "Preparing preview"
      : leaving
        ? "Leaving the household"
        : "Syncing with this phone";
  status(
    (channel.mode === "remove" ? "Checking your kitchen before removal" : action) + ". Keep this tab open.",
  );
  const reopen = (leaving || channel.mode === "guest") && el("reopen").checked;
  async function post(message) {
    transferring = true;
    try {
      return await channel.post(message);
    } catch (error) {
      if (error.message !== "BATCH_TOO_LARGE") throw error;
      return channel.post({ sequence: message.sequence, error: "BATCH_TOO_LARGE" });
    }
  }
  const exit = await exchange(
    container,
    target,
    (message) => {
      if (message.sequence !== 0) return post(message);
      if (reopen) return post({ ...message, reopen: true });
      if (typeof reviewLocal === "boolean" && message.shared && !message.resume)
        return post({ ...message, reviewLocal });
      return post(message);
    },
    site.environment,
    account,
    leaving,
    personal,
    creating ? () => !done : undefined,
    ["owner", "remove"].includes(channel.mode) ? { mode: channel.mode, active: () => !done } : undefined,
    () => !done,
  );
  if (exit?.review) {
    const label = { purchase: "a purchase", amount: "an amount", recipe: "recipe changes" }[exit.review];
    await stop(`Sync paused. Review ${label} in Sous Chef, then sync again. Your edits are on this phone.`);
    return;
  }
  if (exit === "ended") {
    await stop("Shared kitchen access ended. Your local kitchen is open in Sous Chef.");
    return;
  }
  if (exit && reopen) {
    const reason = exit === "left" ? "You left the household." : "Shared kitchen access ended.";
    status(reason + " Reopening your personal kitchen. Keep this tab open.");
    let started = false;
    try {
      await exchange(
        container,
        null,
        (message) => {
          started = true;
          return post(message);
        },
        site.environment,
        account,
        false,
        true,
      );
      await stop(reason + " Your personal kitchen is open in Sous Chef.");
    } catch (error) {
      if (!started && !done) {
        // Fail the second handshake immediately, without undoing the exit.
        const code = error.message === "ACCOUNT_CHANGED" ? "ACCOUNT_CHANGED" : "REQUEST_FAILED";
        await post({ sequence: 0, error: code }).catch(() => {});
      }
      await stop(reason + " Couldn’t reopen your personal kitchen. Return to Sous Chef.");
    }
    return;
  }
  if (exit === "offline") {
    await stop("Kitchen removed from iCloud. Your offline copy is in Sous Chef.");
    return;
  }
  const result = creating
    ? "Kitchen created"
    : personal
      ? "Preview ready"
      : leaving
        ? "You left the household"
        : "Kitchen synced";
  await stop(result + ". Return to Sous Chef.");
}

action("sync", () => {
  if (invitation?.reviewLocal !== undefined) return;
  if (!["connect", "guest", "owner", "personal", "create", "restore"].includes(channel.mode))
    throw new Error("INVALID_SESSION");
  return transfer(channel.mode === "guest" ? "resume" : null);
});
action("remove", () => {
  if (channel.mode !== "remove" || !el("understand").checked) throw new Error("INVALID_SESSION");
  return transfer(null);
});
action("leave", () => {
  if (channel.mode !== "leave") throw new Error("INVALID_SESSION");
  return transfer("resume");
});

async function inspect(code) {
  await verifyAccount();
  const resolved = await resolveInvitation(container, code, site.environment, site.zone);
  if (resolved.zone.ownerRecordName === account) throw new Error("OWN_HOUSEHOLD");
  return resolved;
}

action("verify", async () => {
  if (channel.mode !== "connect") throw new Error("INVALID_INVITATION");
  if (invitation?.reviewLocal !== undefined) return;
  const code = inviteCode(el("link").value);
  clearInvitation();
  status("Checking the invitation with Apple…");
  await review(code);
});

async function review(code) {
  const { zone, title } = await inspect(code);
  await verifyAccount();
  if (done || el("link").value) return;
  el("fresh").checked = true;
  invitation = { code, zone, title };
  el("kitchen").textContent = title || "Sous Chef kitchen";
  el("verified").hidden = false;
  status("Invitation verified. Only accept a link from someone you know.");
}

// A lost acceptance reply does not tell us whether the user is a member.
// Look up only the reviewed owner's zone. A failed check must never
// trigger acceptance, a scan of other kitchens, or a change to local data.
async function hasAccess(zone) {
  const result = await container.sharedCloudDatabase.fetchRecordZones([zone]);
  const found = result.zones?.[0];
  return (
    !result.hasErrors &&
    !result.errors?.length &&
    !result.serverErrorCode &&
    !result.ckErrorCode &&
    Array.isArray(result.zones) &&
    result.zones.length === 1 &&
    !found?.serverErrorCode &&
    !found?.ckErrorCode &&
    !found?.deleted &&
    found?.zoneID?.zoneName === zone.zoneName &&
    found.zoneID.ownerRecordName === zone.ownerRecordName
  );
}

function offerCheck(
  message = "Couldn’t verify access. Check again in a moment or ask the owner to confirm your membership.",
) {
  if (done) return;
  status(message);
  el("title").textContent = "Check access";
  el("join").hidden = el("open").hidden = el("choices").hidden = true;
  el("choice").textContent = invitation.reviewLocal
    ? "You can review what to copy from this phone after syncing."
    : "Your local items will stay separate.";
  el("choice").hidden = el("recover").hidden = false;
  window.scrollTo(0, 0);
}

async function join(accept) {
  if (!invitation || !["connect", "invite"].includes(channel.mode)) throw new Error("INVALID_INVITATION");
  const saved = invitation;
  if (accept && saved.reviewLocal !== undefined) return;
  if (!accept) status("Checking household access…");
  saved.reviewLocal ??= el("bring").checked;
  el("bring").disabled = el("fresh").disabled = true;
  el("paste").hidden = el("sync").hidden = true;
  const fresh = await inspect(saved.code);
  if (
    saved !== invitation ||
    saved.zone.ownerRecordName !== fresh.zone.ownerRecordName ||
    saved.title !== fresh.title
  )
    throw new Error("INVITATION_CHANGED");
  await verifyAccount();
  if (saved !== invitation) throw new Error("INVITATION_CHANGED");
  if (accept) {
    acceptanceRequested = true;
    status("Joining the household…");
    try {
      const result = await container.acceptShares([saved.code]);
      if (
        result.hasErrors ||
        result.errors?.length ||
        result.serverErrorCode ||
        result.ckErrorCode ||
        result.results?.length !== 1 ||
        !result.results[0] ||
        result.results[0].serverErrorCode ||
        result.results[0].ckErrorCode
      )
        throw new Error("ACCEPT_FAILED");
    } catch {
      return offerCheck(
        "Apple didn’t confirm whether you joined. Checking access won’t accept the invitation again.",
      );
    }
  } else {
    const accessible = await hasAccess(fresh.zone).catch(() => false);
    await verifyAccount();
    if (saved !== invitation) throw new Error("INVITATION_CHANGED");
    if (!accessible) return offerCheck();
  }
  if (done) return;
  el("title").textContent = "Join kitchen";
  return transfer(fresh.zone, saved.reviewLocal);
}
action("join", () => join(true));
action("open", () => join(false));
action("recover", () => join(false));
