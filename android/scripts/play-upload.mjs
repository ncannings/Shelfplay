#!/usr/bin/env node
/**
 * Uploads a signed bundle to a Google Play testing track with no person in the loop.
 *
 *   node play-upload.mjs --package stream.shelfplay.app --aab app-release.aab  *        --service-account path/to/play-upload.json [--track internal]
 *
 * Authenticates as a Google service account (a JSON key invited into Play Console), opens an edit,
 * uploads the bundle, puts that versionCode on the track as a completed release and commits the edit.
 *
 * It never releases to production: only the tracks in TESTING_TRACKS are accepted. Production is
 * released by a person in Play Console. Play also refuses API releases until the app's first
 * release on the track has been made by hand.
 *
 * The private key is used only to sign one JWT; it is never printed or logged. No dependencies.
 * Adapted from the Stringer repo's provider-app/scripts/play-upload.mjs (572c9473).
 */
import { createSign } from "node:crypto";
import { readFileSync } from "node:fs";
import { pathToFileURL } from "node:url";

export const TESTING_TRACKS = ["internal", "alpha", "beta"];
const SCOPE = "https://www.googleapis.com/auth/androidpublisher";
const API = "https://androidpublisher.googleapis.com/androidpublisher/v3/applications";
const UPLOAD = "https://androidpublisher.googleapis.com/upload/androidpublisher/v3/applications";

const b64url = (b) => Buffer.from(b).toString("base64").replace(/=+$/, "").replace(/\+/g, "-").replace(/\//g, "_");

/** The signed assertion Google's token endpoint exchanges for an access token. */
export function serviceAccountJwt(sa, nowSeconds) {
  if (!sa || sa.type !== "service_account" || !sa.client_email || !sa.private_key) {
    throw new Error("the service account file is not a Google service-account key (type, client_email, private_key)");
  }
  const tokenUri = sa.token_uri || "https://oauth2.googleapis.com/token";
  const header = b64url(JSON.stringify({ alg: "RS256", typ: "JWT" }));
  const claims = b64url(JSON.stringify({ iss: sa.client_email, scope: SCOPE, aud: tokenUri, iat: nowSeconds, exp: nowSeconds + 3600 }));
  const signer = createSign("RSA-SHA256");
  signer.update(`${header}.${claims}`);
  return `${header}.${claims}.${b64url(signer.sign(sa.private_key))}`;
}

async function expectOk(res, what) {
  if (res.ok) return res.json();
  let body = "";
  try { body = (await res.text()).slice(0, 600); } catch { /* nothing to add */ }
  throw new Error(`${what} failed: HTTP ${res.status} ${body}`);
}

/**
 * The whole upload. `fetchImpl` and `now` are handed in so the order of calls,
 * and the refusal to commit after a failed step, can be tested without Google.
 * Returns the versionCode Play accepted.
 */
export async function uploadToTrack({ sa, packageName, bundle, track = "internal", releaseName, fetchImpl = fetch, now = () => Math.floor(Date.now() / 1000) }) {
  if (!TESTING_TRACKS.includes(track)) {
    throw new Error(`refusing track "${track}": this tool uploads to testing tracks only (${TESTING_TRACKS.join(", ")}). Production is released by a person in Play Console.`);
  }
  if (!/^[a-zA-Z][\w]*(\.[a-zA-Z][\w]*)+$/.test(packageName || "")) throw new Error(`not a package name: ${packageName}`);
  const tokenUri = sa.token_uri || "https://oauth2.googleapis.com/token";
  const tok = await expectOk(await fetchImpl(tokenUri, {
    method: "POST",
    headers: { "content-type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({ grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer", assertion: serviceAccountJwt(sa, now()) }).toString(),
  }), "getting an access token");
  const auth = { authorization: `Bearer ${tok.access_token}` };
  const app = `${API}/${encodeURIComponent(packageName)}`;

  const edit = await expectOk(await fetchImpl(`${app}/edits`, { method: "POST", headers: { ...auth, "content-type": "application/json" }, body: "{}" }), "opening an edit");
  const e = encodeURIComponent(edit.id);
  try {
    const up = await expectOk(await fetchImpl(`${UPLOAD}/${encodeURIComponent(packageName)}/edits/${e}/bundles?uploadType=media`, {
      method: "POST",
      headers: { ...auth, "content-type": "application/octet-stream" },
      body: bundle,
    }), "uploading the bundle");
    const versionCode = up.versionCode;
    if (!Number.isInteger(versionCode)) throw new Error("Play accepted the bundle but named no versionCode");
    const release = { versionCodes: [String(versionCode)], status: "completed" };
    if (releaseName) release.name = releaseName;
    await expectOk(await fetchImpl(`${app}/edits/${e}/tracks/${encodeURIComponent(track)}`, {
      method: "PUT",
      headers: { ...auth, "content-type": "application/json" },
      body: JSON.stringify({ track, releases: [release] }),
    }), `putting versionCode ${versionCode} on the ${track} track`);
    await expectOk(await fetchImpl(`${app}/edits/${e}:commit`, { method: "POST", headers: auth }), "committing the edit");
    return versionCode;
  } catch (err) {
    // An uncommitted edit changes nothing in Play; deleting it just tidies up.
    try { await fetchImpl(`${app}/edits/${e}`, { method: "DELETE", headers: auth }); } catch { /* best effort */ }
    throw err;
  }
}

function arg(argv, name) {
  const i = argv.indexOf(`--${name}`);
  return i >= 0 ? argv[i + 1] : undefined;
}

async function main(argv) {
  const packageName = arg(argv, "package");
  const aab = arg(argv, "aab");
  const saPath = arg(argv, "service-account");
  const track = arg(argv, "track") || "internal";
  const releaseName = arg(argv, "release-name");
  if (!packageName || !aab || !saPath) {
    console.error("usage: play-upload.mjs --package <id> --aab <file> --service-account <key.json> [--track internal|alpha|beta] [--release-name <name>]");
    process.exit(2);
  }
  let sa;
  try { sa = JSON.parse(readFileSync(saPath, "utf8")); } catch { console.error(`cannot read the service account file ${saPath}`); process.exit(2); }
  const bundle = readFileSync(aab);
  console.log(`uploading ${aab} (${Math.round(bundle.length / 1048576)} MB) to ${packageName}, track ${track}`);
  const vc = await uploadToTrack({ sa, packageName, bundle, track, releaseName });
  console.log(`PLAY ACCEPTED versionCode ${vc} on the ${track} track of ${packageName}`);
}

if (import.meta.url === pathToFileURL(process.argv[1] || "").href) {
  main(process.argv.slice(2)).catch((e) => { console.error(`play-upload: ${e.message}`); process.exit(1); });
}
