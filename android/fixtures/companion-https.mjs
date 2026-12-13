// Local instrumentation only. The standalone server runs with an empty
// environment and a fresh SQLite directory. Never forward to a live kitchen.
import { spawn } from "node:child_process";
import { mkdtempSync, readFileSync, readdirSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { request } from "node:http";
import { createServer } from "node:https";
import { randomBytes } from "node:crypto";
import { resolve } from "node:path";
import { fileURLToPath } from "node:url";

const root = fileURLToPath(new URL("../../.next/standalone/", import.meta.url));
if (readdirSync(root).some(name => name.startsWith(".env"))) throw Error("Remove .env files from the test build.");
const dir = resolve(process.argv[2]);
const host = "127.0.0.1";
const work = mkdtempSync(resolve(tmpdir(), "sous-chef-https-"));
const service = spawn(process.execPath, ["server.js"], {
  cwd: root,
  env: {
    HOME: work, PATH: process.env.PATH, SOUS_CHEF_DATA_DIR: resolve(work, "data"),
    SOUS_CHEF_ALLOW_SIGNUP: "true", SECRETS_ENCRYPTION_KEY: randomBytes(32).toString("hex"),
    HOSTNAME: host, PORT: "18067", APP_URL: "https://127.0.0.1:18065",
    NODE_ENV: "production", NEXT_TELEMETRY_DISABLED: "1",
  },
  stdio: ["ignore", "pipe", "ignore"],
});
let port;
let secureCookies = 0;
let rejectedPeerRequests = 0;
let rejectedHandshakes = 0;
function proxy(req, res) {
  if (req.headers.host !== "127.0.0.1:18065" || !req.url.startsWith("/api/")) return res.writeHead(403).end();
  const upstream = request({ host, port, path: req.url, headers: req.headers, method: req.method }, response => {
    for (const cookie of response.headers["set-cookie"] ?? []) {
      if (/^sous_chef_session=.+;.*; *Secure/i.test(cookie)) secureCookies++;
    }
    // The ADB reverse tunnel can leave a pooled socket half-open after
    // Node's keep-alive timeout while Android defers a scheduled job.
    res.writeHead(response.statusCode, { ...response.headers, connection: "close" });
    response.pipe(res);
  });
  upstream.on("error", () => res.writeHead(502).end());
  req.pipe(upstream);
}

function listen(name, number, handler) {
  return new Promise((done, reject) => {
    const options = {
      key: readFileSync(resolve(dir, name + ".key")),
      cert: readFileSync(resolve(dir, name + ".pem")),
    };
    const server = createServer(options, handler);
    if (name === "other") server.on("tlsClientError", () => rejectedHandshakes++);
    server.once("error", reject).listen(number, host, done);
  });
}

let verdict;
function stop(code) {
  if (verdict !== undefined) return;
  verdict = code;
  service.kill();
}
service.on("close", () => {
  rmSync(work, { recursive: true, force: true });
  console.log("Secure cookies", secureCookies, "rejected handshakes", rejectedHandshakes,
    "requests to untrusted peer", rejectedPeerRequests);
  process.exit(verdict ?? 1);
});
function verify() {
  stop(rejectedPeerRequests || !secureCookies || !rejectedHandshakes ? 1 : 0);
}
process.on("SIGTERM", verify);
process.on("SIGINT", verify);
service.on("error", () => stop(1));
try {
  // Only proxy to the loopback port reported by this child process.
  let startup = "";
  for await (const chunk of service.stdout.iterator({ destroyOnReturn: false })) {
    startup += chunk.toString();
    const bound = startup.match(/http:\/\/127\.0\.0\.1:(\d+)/);
    if (bound && startup.includes("Ready in")) {
      port = Number(bound[1]);
      break;
    }
  }
  service.stdout.resume();
  if (port !== 18067) throw Error("Missing standalone port");
  await listen("trusted", 18065, proxy);
  await listen("other", 18066, (_req, res) => {
    rejectedPeerRequests++;
    res.writeHead(403).end();
  });
  console.log("Disposable HTTPS fixture ready");
} catch {
  stop(1);
}
