// Run from repository root: node tests/family-sync.test.cjs
// Runs the real worker library routes and the real web merge code against an in-memory KV.
const fs = require("fs");
const assert = require("node:assert/strict");
const vm = require("node:vm");

const routes = fs.readFileSync("worker-routes.js", "utf8");
const worker = new Function("request", "env", "ctx", "url", "path", "corsHeaders",
  "return (async () => {" + routes + "\nreturn new Response('Not found', { status: 404 }); })();");
const kv = new Map();
const env = { SHELFPLAY_KV: { get: async k => kv.get(k) ?? null, put: async (k, v) => { kv.set(k, v); } } };
const call = (path, init) => {
  const request = new Request("https://shelf.test" + path, init);
  const url = new URL(request.url);
  return worker(request, env, {}, url, url.pathname, {});
};

const html = fs.readFileSync("index.html", "utf8");
const between = (from, to) => {
  const a = html.indexOf(from), b = html.indexOf(to, a);
  assert.ok(a >= 0 && b > a, from);
  return html.slice(a, b);
};
function device(library) {
  const store = new Map([["lib", JSON.stringify(library)]]);
  const ctx = vm.createContext({
    console: { log() {}, warn() {} }, AbortSignal, encodeURIComponent, URL,
    fetch: call, config: { familyCode: "TESTCODE" }, LIBRARY_KEY: "lib", LIBRARY_MAX: 500,
    localStorage: { getItem: k => store.get(k) ?? null, setItem: (k, v) => store.set(k, v) },
  });
  vm.runInContext(
    between("const SPOTIFY_FULL_LOGO =", "let lastScannedBarcode") +
    between("function getLibrary()", "// ─── ") +
    between("async function syncLibraryToCloud()", "async function saveAlbumToSpotify") +
    "\nthis.api = { getLibrary, addToLibrary, displayAlbum, syncLibraryToCloud, loadCloudLibrary };", ctx);
  return ctx.api;
}

const uri = "spotify:album:ABCDEFGHIJKLMNOPQRSTUV";
const art = "https://i.scdn.co/image/synthetic";
const legacy = { id: uri, uri, name: "Old mixed title", artist: "Old", image: "https://example.test/x.jpg", barcode: "123", scannedAt: "2026-01-01T00:00:00Z" };
const fresh = { uri, name: "Synthetic Album", artist: "A, B", year: "2026", image: art, imageLarge: art, barcode: "123", catalogueSource: "spotify", artworkSource: "spotify" };

(async () => {
  // Two family members hold the same legacy record: withheld, not falsely attributed.
  const alice = device([legacy]), bob = device([legacy]);
  await alice.syncLibraryToCloud();
  assert.equal(await bob.loadCloudLibrary(), 0);
  assert.equal(bob.displayAlbum(bob.getLibrary()[0]).image, null);

  // Alice rescans. The cloud copy, Bob's existing copy and a new device all get the confirmed record.
  alice.addToLibrary(fresh, "barcode");
  assert.equal(alice.getLibrary().length, 1);
  await alice.syncLibraryToCloud();
  await bob.loadCloudLibrary();
  const carol = device([]);
  assert.equal(await carol.loadCloudLibrary(), 1);
  for (const member of [alice, bob, carol]) {
    const [record] = member.getLibrary();
    const shown = member.displayAlbum(record);
    assert.equal(member.getLibrary().length, 1);
    assert.equal(record.catalogueSource, "spotify");
    assert.deepEqual([shown.name, shown.artist, shown.image], ["Synthetic Album", "A, B", art]);
    assert.equal(shown.attribution, "https://open.spotify.com/album/ABCDEFGHIJKLMNOPQRSTUV");
  }

  // A member still on version 1.0 (which drops the source fields) can't undo it.
  await device([legacy]).syncLibraryToCloud();
  const cloud = await (await call("/api/library/load?family_code=TESTCODE")).json();
  assert.equal(cloud.length, 1);
  assert.equal(cloud[0].catalogueSource, "spotify");
  assert.equal(cloud[0].name, "Synthetic Album");

  // Malformed shared records can't replace a legacy record, in the cloud or on a device.
  for (const bad of [{ name: { x: 1 } }, { totalTracks: "<b>" }, { image: "javascript:alert(1)" }, { image: "https://evil.test/scdn.co/x" }, { catalogueSource: "mystery" }]) {
    kv.clear();
    await device([legacy]).syncLibraryToCloud();
    await device([{ ...fresh, id: uri, ...bad }]).syncLibraryToCloud();
    assert.equal(JSON.parse(kv.get("family:TESTCODE"))[0].name, legacy.name, JSON.stringify(bad));
    kv.set("family:TESTCODE", JSON.stringify([{ ...fresh, id: uri, ...bad }]));
    const dave = device([legacy]);
    await dave.loadCloudLibrary();
    assert.equal(dave.getLibrary()[0].name, legacy.name, JSON.stringify(bad));
  }

  // Track numbers from shared records are never written out as HTML.
  const els = { trackListContent: {} };
  const view = vm.createContext({ document: { getElementById: i => els[i] } });
  vm.runInContext(between("const SPOTIFY_FULL_LOGO =", "let lastScannedBarcode") + html.match(/^function escHtml.*$/m)[0] + "\n" +
    between("function renderMatchedTracks(", "\nfunction closeDetail") + "\nrenderMatchedTracks([{ title: '<i>t</i>', position: '<img src=x onerror=alert(1)>', found: true }]);", view);
  assert.ok(!/<img src=x|<i>/.test(els.trackListContent.innerHTML));
  console.log("Family sync tests passed (in-memory KV, no network).");
})().catch(e => { console.error(e); process.exit(1); });
