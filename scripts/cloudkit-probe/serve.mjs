import { createServer } from "node:http";
import { readFile } from "node:fs/promises";

const files = new Map([
  ["/", ["index.html", "text/html"]],
  ["/app.mjs", ["app.mjs", "text/javascript"]],
  ["/probe.mjs", ["probe.mjs", "text/javascript"]],
  ["/style.css", ["style.css", "text/css"]],
]);

const server = createServer(async (req, res) => {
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
      "connect-src https://api.apple-cloudkit.com",
      "img-src data: https://*.apple-cloudkit.com https://*.icloud.com https://*.icloud-content.com",
    ].join("; "),
  });
  res.end(await readFile(new URL(file[0], import.meta.url)));
});
server.listen(8794, "127.0.0.1", () => console.log("Development probe at http://localhost:8794/"));
