import assert from "node:assert/strict";
import { test } from "node:test";
import { MessageChannel } from "node:worker_threads";
import { openPort, messages } from "./port.mjs";

test("only the expected site, app environment and protocol can start a session", () => {
  const site = { origin: "https://cloud.example", environment: "development" };
  const config = { protocol: "souschef.cloudkit.1", environment: "development", mode: "guest" };
  const { port1, port2 } = new MessageChannel();
  const event = { origin: site.origin, ports: [port1], data: JSON.stringify(config) };
  for (const bad of [
    { origin: site.origin + ".invalid" },
    { origin: "null" },
    { ports: [] },
    { ports: [port1, port2] },
    { data: "{" },
    { data: config },
    { data: JSON.stringify({ ...config, protocol: "old" }) },
    { data: JSON.stringify({ ...config, environment: "production" }) },
    { data: JSON.stringify({ ...config, mode: "admin" }) },
  ])
    assert.equal(openPort({ ...event, ...bad }, site), null);
  const pair = openPort(event, site);
  assert.equal(pair.mode, "guest");
  pair.close();
  port2.close();
});

test("discard malformed frames, bad receipts, replays and oversized messages", async () => {
  for (const [reply, text, reason] of [
    ["ok:0:2", "a".repeat(26000), /INVALID_FRAME/],
    ["sc1:1:0:1:e30=", "", /INVALID_FRAME/],
    ["sc1:0:1:1:e30=", "", /INVALID_FRAME/],
    ["sc1:0:0:0:e30=", "", /INVALID_FRAME/],
    ["sc1:0:0:1:e3", "", /INVALID_FRAME/],
    ["x".repeat(33000), "", /CHANNEL_CLOSED/],
    ["", "x".repeat(8388608), /BATCH_TOO_LARGE/],
  ]) {
    const { port1, port2 } = new MessageChannel();
    const pair = messages(port1);
    try {
      port2.onmessage = () => port2.postMessage(reply);
      await assert.rejects(pair.post({ text }), reason);
    } finally {
      pair.close();
      port2.close();
    }
  }
});

test("a closing page signals Android once without waiting for the interrupted reply", async () => {
  const { port1, port2 } = new MessageChannel();
  const page = messages(port1);
  const frames = [];
  port2.onmessage = ({ data }) => frames.push(data);
  const closed = new Promise((resolve) => port2.once("close", resolve));
  const request = page.post({ data: "x".repeat(45000) });
  page.interrupt();
  page.interrupt();
  await assert.rejects(request, /CHANNEL_CLOSED/);
  await closed;
  assert.equal(frames.length, 2);
  assert.match(frames[0], /^sc1:0:0:0:/);
  assert.equal(frames[1], "sc1:closed");
  await assert.rejects(page.post({ done: true }), /CHANNEL_CLOSED/);
});

test("a phone cancellation ends an idle or busy page and cannot become a result", async () => {
  for (const busy of [false, true]) {
    const { port1, port2 } = new MessageChannel();
    let calls = 0;
    const stopped = Promise.withResolvers();
    const page = messages(port1, () => { calls++; stopped.resolve(); });
    const pending = busy ? page.post({ sequence: 0 }) : null;
    port2.postMessage("sc1:closed");
    port2.postMessage("sc1:closed");
    port2.postMessage("sc1:0:0:1:e30=");
    if (pending) await assert.rejects(pending, /CHANNEL_CLOSED/);
    await stopped.promise;
    await assert.rejects(page.post({ sequence: 1 }), /CHANNEL_CLOSED/);
    assert.equal(calls, 1);
    port2.close();
  }
});

test("a broken port ends an idle review before it can submit a change", async () => {
  for (const event of ["messageerror", "unsolicited"]) {
    const sent = [];
    let closed = 0;
    let stopped = 0;
    const port = { postMessage: (frame) => sent.push(frame), close: () => closed++ };
    const page = messages(port, () => stopped++);
    if (event === "messageerror") port.onmessageerror();
    else port.onmessage({ data: "sc1:0:0:1:e30=" });
    page.close();
    await assert.rejects(page.post({ action: "confirm" }), /CHANNEL_CLOSED/);
    assert.deepEqual(sent, ["sc1:closed"]);
    assert.equal(stopped, 1);
    assert.equal(closed, 1);
  }
});

test("closing an in-flight operation unblocks the receiver", async () => {
  const { port1, port2 } = new MessageChannel();
  const pair = messages(port1);
  const waiting = pair.post({ sequence: 0 });
  pair.close();
  await assert.rejects(waiting, /CHANNEL_CLOSED/);
  port2.close();
});
