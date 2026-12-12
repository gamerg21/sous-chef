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

test("closing an in-flight operation unblocks the receiver", async () => {
  const { port1, port2 } = new MessageChannel();
  const pair = messages(port1);
  const waiting = pair.post({ sequence: 0 });
  pair.close();
  await assert.rejects(waiting, /CHANNEL_CLOSED/);
  port2.close();
});
