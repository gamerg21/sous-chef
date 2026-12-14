// Keep these bounds and frame numbers in lockstep with CloudTab.kt.
// A port is owned by a single exchange. Every non-final fragment needs an
// acknowledgement before the next fragment can enter Android's Binder queue.
const frame = 32768;
const limit = 8388608;
const protocol = "souschef.cloudkit.1";
const closedFrame = "sc1:closed";

export function openPort(event, site, onDisconnect) {
  if (
    (event.origin !== site.origin && event.origin !== site.origin + "/") ||
    event.ports?.length !== 1 ||
    typeof event.data !== "string" ||
    event.data.length > 256
  )
    return null;
  let config;
  try {
    config = JSON.parse(event.data);
  } catch {
    return null;
  }
  if (
    config?.protocol !== protocol ||
    config.environment !== site.environment ||
    ![
      "owner",
      "guest",
      "connect",
      "invite",
      "leave",
      "manage",
      "personal",
      "create",
      "remove",
      "restore",
    ].includes(config.mode)
  )
    return null;
  return { mode: config.mode, ...messages(event.ports[0], onDisconnect) };
}

export function messages(port, onDisconnect = () => {}) {
  let incoming = 0,
    outgoing = 0,
    waiting,
    closed = false;
  function close() {
    if (closed) return;
    closed = true;
    port.close();
    waiting?.reject(new Error("CHANNEL_CLOSED"));
    waiting = undefined;
  }
  // No round trip during pagehide. Interrupt a pending fragment or
  // request without manufacturing an Apple response or acknowledging it.
  function interrupt() {
    if (closed) return;
    try {
      port.postMessage(closedFrame);
    } catch {
      // The peer may have disconnected first.
    }
    close();
  }
  function lost() {
    if (closed) return;
    interrupt();
    onDisconnect();
  }
  port.onmessageerror = lost;
  port.onmessage = (event) => {
    if (closed) return;
    if (event.data === closedFrame) {
      close();
      onDisconnect();
      return;
    }
    if (!waiting || typeof event.data !== "string" || event.data.length > frame + 64) return lost();
    const waiter = waiting;
    waiting = undefined;
    waiter.resolve(event.data);
  };
  function next(send) {
    return new Promise((resolve, reject) => {
      if (closed || waiting) return reject(new Error("CHANNEL_CLOSED"));
      const timer = setTimeout(lost, 120000);
      waiting = {
        resolve: (value) => {
          clearTimeout(timer);
          resolve(value);
        },
        reject: (error) => {
          clearTimeout(timer);
          reject(error);
        },
      };
      try {
        port.postMessage(send);
      } catch {
        lost();
      }
    });
  }
  async function post(message) {
    const bytes = new TextEncoder().encode(JSON.stringify(message));
    if (bytes.length > limit) throw new Error("BATCH_TOO_LARGE");
    let input;
    // A 24 KiB chunk becomes exactly 32 KiB of base64 without padding.
    for (let pos = 0, part = 0; pos < bytes.length; pos += 24576, part++) {
      const end = Math.min(bytes.length, pos + 24576);
      const data = btoa(String.fromCharCode(...bytes.subarray(pos, end)));
      const last = end === bytes.length;
      input = await next(`sc1:${outgoing}:${part}:${last ? 1 : 0}:${data}`);
      if (!last && input !== `ok:${outgoing}:${part}`) throw new Error("INVALID_FRAME");
    }
    outgoing++;
    let encoded = "";
    for (let part = 0; ; part++) {
      const prefix = `sc1:${incoming}:${part}:`;
      if (!input.startsWith(prefix)) throw new Error("INVALID_FRAME");
      const flag = input.slice(prefix.length, prefix.length + 2);
      const data = input.slice(prefix.length + 2);
      if (
        !(flag === "1:" || (flag === "0:" && data.length === frame)) ||
        !data.length ||
        data.length > frame ||
        data.length % 4 !== 0
      )
        throw new Error("INVALID_FRAME");
      encoded += data;
      if (encoded.length > Math.ceil(limit / 3) * 4) throw new Error("BATCH_TOO_LARGE");
      if (flag === "1:") break;
      input = await next(`ok:${incoming}:${part}`);
    }
    incoming++;
    const binary = atob(encoded);
    if (binary.length > limit) throw new Error("BATCH_TOO_LARGE");
    const result = Uint8Array.from(binary, (ch) => ch.charCodeAt(0));
    return JSON.parse(new TextDecoder("utf-8", { fatal: true }).decode(result));
  }
  return { post, close, interrupt };
}
