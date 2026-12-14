// Build an isolated static website outside the repository. It has no API
// routes, user database, access logs containing invitations or server keys.
import { mkdir, copyFile, writeFile, realpath } from "node:fs/promises";
import { resolve, relative, sep } from "node:path";
import { fileURLToPath } from "node:url";

const [environment, destination] = process.argv.slice(2);
if (!["development", "production"].includes(environment) || !destination) {
  throw new Error(
    "Usage: node scripts/cloudkit-bridge/build.mjs development|production /new/output/directory",
  );
}
const dev = environment === "development";
const origin = dev ? "https://icloud-dev.souschefkitchen.app" : "https://icloud.souschefkitchen.app";
const zone = dev ? "SousChefAndroidTest" : "Kitchen";
const appId = "com.georgevina.souschef" + (dev ? ".debug" : "");
const fingerprint = process.env.ANDROID_SIGNING_SHA256?.toUpperCase();
const apiToken = process.env.CLOUDKIT_WEB_API_TOKEN;
if (!fingerprint || !/^(?:[0-9A-F]{2}:){31}[0-9A-F]{2}$/.test(fingerprint))
  throw new Error("Expected Android signing SHA-256 fingerprint.");
if (!apiToken || !/^[a-zA-Z0-9_.=-]{16,512}$/.test(apiToken))
  throw new Error("Expected origin-restricted CloudKit web API token.");
const root = await realpath(fileURLToPath(new URL("../../", import.meta.url)));
const target = resolve(destination);
await mkdir(target, { mode: 0o700 });
if (!relative(root, await realpath(target)).startsWith(".." + sep))
  throw new Error("Output must be outside the checkout.");
await mkdir(resolve(target, ".well-known"));
for (const name of ["index.html", "app.mjs", "style.css", "port.mjs", "manage.mjs"]) {
  await copyFile(new URL(name, import.meta.url), resolve(target, name));
}
for (const name of ["native.mjs", "probe.mjs", "owner.mjs"]) {
  await copyFile(new URL("../cloudkit-probe/" + name, import.meta.url), resolve(target, name));
}
await writeFile(
  resolve(target, "site.mjs"),
  "export const site = Object.freeze(" + JSON.stringify({ environment, origin, zone, apiToken, appId }) + ");\n",
);
await writeFile(
  resolve(target, ".well-known/assetlinks.json"),
  JSON.stringify(
    [
      {
        relation: ["delegate_permission/common.use_as_origin"],
        target: {
          namespace: "android_app",
          package_name: appId,
          sha256_cert_fingerprints: [fingerprint],
        },
      },
    ],
    null,
    2,
  ) + "\n",
);
const headers = [
  ["Cache-Control", "no-store"],
  ["X-Content-Type-Options", "nosniff"],
  ["Referrer-Policy", "no-referrer"],
  ["Cross-Origin-Opener-Policy", "same-origin-allow-popups"],
  [
    "Content-Security-Policy",
    "default-src 'none'; base-uri 'none'; object-src 'none'; frame-ancestors 'none'; form-action 'none'; script-src 'self' https://cdn.apple-cloudkit.com; style-src 'self' 'unsafe-inline'; connect-src https://*.apple-cloudkit.com https://*.icloud.com https://*.icloud-content.com; img-src data: https://*.apple-cloudkit.com https://*.icloud.com https://*.icloud-content.com",
  ],
];
await writeFile(
  resolve(target, "_headers"),
  ["/*", ...headers.map(([key, value]) => "  " + key + ": " + value), ""].join("\n"),
);
// Vercel ignores _headers. Mirror the same headers, keep module and
// Digital Asset Links types explicit, and avoid redirects that would
// break Android's origin verification.
await writeFile(
  resolve(target, "vercel.json"),
  JSON.stringify(
    {
      cleanUrls: false,
      trailingSlash: false,
      headers: [
        { source: "/(.*)", headers: headers.map(([key, value]) => ({ key, value })) },
        {
          source: "/(.*)\\.mjs",
          headers: [{ key: "Content-Type", value: "text/javascript; charset=utf-8" }],
        },
        {
          source: "/.well-known/assetlinks.json",
          headers: [{ key: "Content-Type", value: "application/json" }],
        },
      ],
    },
    null,
    2,
  ) + "\n",
);
console.log("Prepared static files for " + origin);
