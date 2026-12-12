import { createServer as httpServer } from "node:http";
import { createServer as httpsServer } from "node:https";
import { readFile } from "node:fs/promises";

const files = new Map([
  ["/", ["index.html", "text/html"]],
  ["/native.mjs", ["native.mjs", "text/javascript"]],
  ["/app.mjs", ["app.mjs", "text/javascript"]],
  ["/probe.mjs", ["probe.mjs", "text/javascript"]],
  ["/style.css", ["style.css", "text/css"]],
]);

const [certPath, keyPath] = process.argv.slice(2);
if (process.argv.length !== 2 && (process.argv.length !== 4 || !certPath || !keyPath)) {
  throw new Error("Usage: node scripts/cloudkit-probe/serve.mjs [localhost-cert.pem localhost-key.pem]");
}

const server = certPath
  ? httpsServer({ cert: await readFile(certPath), key: await readFile(keyPath) })
  : httpServer();

server.on("request", async (req, res) => {
  const file = files.get(req.url);
  if (req.method !== "GET" || req.headers.host !== "localhost:8794" || !file) {
    res.writeHead(404).end();
    return;
  }
  res.writeHead(200, {
    "Content-Type": file[1] + "; charset=utf-8",
    "Cache-Control": "no-store",
    "Referrer-Policy": "no-referrer",
    "X-Content-Type-Options": "nosniff",
    "Content-Security-Policy": [
      "default-src 'none'",
      "base-uri 'none'",
      "frame-ancestors 'none'",
      "form-action 'none'",
      "script-src 'self' https://cdn.apple-cloudkit.com",
      "style-src 'self' 'unsafe-inline'",
      "connect-src https://*.apple-cloudkit.com https://*.icloud.com https://*.icloud-content.com http://127.0.0.1:*",
      "img-src data: https://*.apple-cloudkit.com https://*.icloud.com https://*.icloud-content.com",
    ].join("; "),
  });
  res.end(await readFile(new URL(file[0], import.meta.url)));
});
server.listen(8794, "127.0.0.1", () => {
  const scheme = certPath ? "https" : "http";
  console.log(`Development probe at ${scheme}://localhost:8794/`);
  if (!certPath) console.log("HTTP is for simulated tests. Supply a certificate and key for restricted tokens.");
});
