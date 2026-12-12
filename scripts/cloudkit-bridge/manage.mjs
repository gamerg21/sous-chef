import { ownerReview, recipient } from "./owner.mjs";

const el = (id) => document.getElementById(id);
function button(text, action, style = "secondary") {
  const node = document.createElement("button");
  node.textContent = text;
  node.className = style;
  node.onclick = action;
  return node;
}
function paragraph(text) {
  const node = document.createElement("p");
  node.textContent = text;
  return node;
}

// Request just the phone numbers and email addresses that the owner
// chooses to share for one person. No discovery requests while editing.
function addPicker(root, input, status) {
  if (!navigator.contacts?.select) return;
  const options = document.createElement("div");
  const pick = button("Choose from contacts", async () => {
    options.replaceChildren();
    try {
      const [person] = await navigator.contacts.select(["tel", "email"], { multiple: false });
      if (!person || !input.isConnected) return;
      const choices = new Set();
      for (const value of [...(person.tel || []), ...(person.email || [])]) {
        try {
          choices.add(Object.values(recipient(value))[0]);
        } catch {
          // Ignore an extension or a contact label without an address.
        }
      }
      if (!choices.size) {
        status("Choose a phone number or email address, or enter one below.");
        return;
      }
      for (const value of choices) {
        options.append(
          button(value, () => {
            input.value = value;
            options.replaceChildren();
            input.focus();
          }),
        );
      }
    } catch (error) {
      if (error.name !== "AbortError" && input.isConnected)
        status("Enter the phone number or email address below.");
    }
  });
  root.prepend(pick, options);
}

function choose(review, status) {
  const root = el("management");
  root.hidden = false;
  return new Promise((resolve) => {
    const cancel = el("cancel");
    cancel.onclick = () => resolve(null);
    function confirm(kind, label, description, index, address) {
      status(description);
      root.replaceChildren(
        button(
          label,
          () => resolve({ kind, index, address }),
          ["stop", "remove", "cancel"].includes(kind) ? "danger" : "",
        ),
        button("Go back", render),
      );
      root.firstChild.focus();
    }
    function render() {
      status("Everyone you invite can edit your kitchen. Only the invited Apple Account can join.");
      const input = document.createElement("input");
      input.autocomplete = "off";
      input.spellcheck = false;
      input.maxLength = 160;
      input.id = "recipient";
      const label = document.createElement("label");
      label.htmlFor = input.id;
      label.textContent = "Apple Account email or phone number";
      root.replaceChildren(
        label,
        input,
        button(
          "Review invitation",
          () => {
            let address;
            try {
              address = Object.values(recipient(input.value))[0];
            } catch {
              status(
                "Enter one email address or phone number. Include the country code for international numbers.",
              );
              input.focus();
              return;
            }
            if (review.others.some((p) => p.address?.toLowerCase() === address)) {
              status("This invitation is waiting. Choose Resend below.");
              return;
            }
            confirm(
              "invite",
              "Invite this person",
              "Give " +
                address +
                " access to your pantry, recipes, shopping list, plan and history? You can share the private link afterward.",
              undefined,
              address,
            );
          },
          "",
        ),
      );
      addPicker(root, input, status);
      const people = review.others;
      people.forEach((person, index) => {
        const name =
          [person.name, person.address].filter(Boolean).join(" · ") ||
          (person.invited ? "Invited person" : "Household member");
        const section = document.createElement("section");
        section.append(paragraph(name + (person.invited ? " · Waiting to join" : " · Member")));
        if (!person.identifiable) {
          section.append(
            paragraph(
              "iCloud didn’t provide a distinct name or address. Check this person in Sous Chef on an Apple device.",
            ),
          );
          root.append(section);
          return;
        }
        const last = people.length === 1 ? " This ends sharing. You keep your kitchen." : "";
        if (person.invited)
          section.append(
            button("Resend", () =>
              confirm("resend", "Get private link", "Prepare the invitation link for " + name + "?", index),
            ),
          );
        const action = person.invited ? "Cancel invitation" : "Remove member";
        section.append(
          button(action, () =>
            confirm(
              person.invited ? "cancel" : "remove",
              action,
              (person.invited
                ? "Cancel the invitation for " + name + "?"
                : "Remove " + name + "? This person will lose access immediately.") + last,
              index,
            ),
          ),
        );
        root.append(section);
      });
      if (people.length)
        root.append(
          button(
            "Stop sharing",
            () =>
              confirm(
                "stop",
                "Stop sharing with everyone",
                "Everyone else will lose access, including people waiting to join. Your own kitchen stays in iCloud and on this phone.",
              ),
            "danger",
          ),
        );
    }
    render();
  });
}

function expectCommand(message, sequence, path, site, kind) {
  const body = message?.body;
  if (
    message?.sequence !== sequence ||
    message.path !== "private/household/" + path ||
    body?.zoneID?.zoneName !== site.zone ||
    Object.keys(body.zoneID).length !== 1 ||
    Object.keys(body).length !== sequence ||
    body.action !== kind
  )
    throw new Error("INVALID_SESSION");
}

// Only a verified owner tab can run a single reviewed action. Require a
// second round trip after confirmation in case Android cancelled meanwhile.
export async function manage(channel, site, container, account, status, active) {
  let sequence = 0;
  try {
    const request = await channel.post({
      sequence,
      environment: site.environment,
      account,
      owner: account,
      zone: site.zone,
      shared: false,
      resume: false,
      managing: true,
    });
    if (request.done) throw new Error("INVALID_SESSION");
    sequence = 1;
    expectCommand(request, sequence, "review", site);
    const review = await ownerReview(container, site, account, active);
    if (!active()) throw new Error("CANCELLED");
    const action = await choose(review, status);
    el("management").replaceChildren();
    el("cancel").hidden = true;
    if (!action || !active()) throw new Error("CANCELLED");
    const { kind, index, address } = action;
    const bound = { account, zoneID: { zoneName: site.zone }, action: kind };
    status("Checking the household with Apple…");
    const confirm = await channel.post({ sequence, response: bound });
    if (confirm.done) {
      sequence = 0;
      throw new Error("CANCELLED");
    }
    sequence = 2;
    expectCommand(confirm, sequence, "confirm", site, kind);
    const { people, link } = await review.apply(kind, index, address);
    const receipt = await channel.post({ sequence, response: { ...bound, people, confirmed: true } });
    sequence = 0;
    if (!receipt.done || !receipt.success) throw new Error("OWNER_UNCONFIRMED");
    return { kind, link };
  } catch (error) {
    if (active() && sequence) {
      const reason = error.message || error.serverErrorCode;
      const code = [
        "CANCELLED",
        "ACCOUNT_CHANGED",
        "SHARE_CHANGED",
        "TEST_MARKER_REQUIRED",
        "ALREADY_INVITED",
      ].includes(reason)
        ? reason
        : "OWNER_UNCONFIRMED";
      await channel.post({ sequence, error: code }).catch(() => {});
    }
    throw error;
  } finally {
    el("management").replaceChildren();
    el("management").hidden = true;
    el("cancel").onclick = null;
  }
}

// Keep links in this page. Delivery always needs a separate user gesture.
export function deliver(link, status) {
  const root = el("delivery");
  root.hidden = false;
  const clear = () => {
    root.replaceChildren();
    root.hidden = true;
  };
  window.addEventListener("pagehide", clear, { once: true });
  setTimeout(clear, 120000);
  if (navigator.share)
    root.append(
      button(
        "Share invitation",
        async () => {
          try {
            await navigator.share({ title: "Sous Chef", text: "Join my kitchen in Sous Chef", url: link });
          } catch (error) {
            if (error.name !== "AbortError") status("Couldn’t open sharing. Try copying the invitation.");
          }
        },
        "",
      ),
    );
  root.append(
    button("Copy private link", async () => {
      try {
        await navigator.clipboard.writeText(link);
        status("Private link copied. Send it to the invited person.");
      } catch {
        status("Couldn’t copy the link. Reopen Household to resend.");
      }
    }),
  );
}
