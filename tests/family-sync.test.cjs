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
  // Playlists belong to one member's own Spotify account: never stored for the family, whichever app sends them.
  const mine = { playlistId: "p1", playlistUri: "spotify:playlist:ABCDEFGHIJKLMNOPQRSTUV", playlistUrl: "https://open.spotify.com/playlist/ABCDEFGHIJKLMNOPQRSTUV" };
  const owner = device([{ ...fresh, id: uri, ...mine }]);
  await owner.syncLibraryToCloud();
  assert.equal(JSON.stringify([...kv.values()]).includes("playlist"), false);
  assert.equal(owner.getLibrary()[0].playlistUri, mine.playlistUri, "the owner keeps their own playlist");
  const oldRecord = { ...fresh, id: uri, ...mine };
  kv.set("family:OLDAPP", JSON.stringify([oldRecord]));
  await call("/api/library/save", { method: "POST", body: JSON.stringify({ family_code: "OLDAPP", library_data: [{ ...oldRecord, uri: uri.replace("V", "W") }] }) });
  assert.equal(JSON.parse(kv.get("family:OLDAPP")).length, 2);
  assert.equal(kv.get("family:OLDAPP").includes("playlist"), false);

  // Disconnecting forgets account data but keeps the albums, and clears the family copy.
  const shelfEl = {}; const el = id => (shelfEl[id] ??= {});
  const store = new Map([["lib", JSON.stringify([{ ...fresh, id: uri, ...mine }])]]);
  kv.set("family:TESTCODE", JSON.stringify([{ ...fresh, id: uri, ...mine }]));
  const config = { familyCode: "TESTCODE", spotifyToken: "t", spotifyRefreshToken: "r", spotifyTokenExpiry: 9, spotifyScopes: "s", spotifySaveLibrary: true, devices: [{ id: "d", name: "n" }], defaultDevice: "d" };
  const page = vm.createContext({ console: { log() {}, warn() {} }, AbortSignal, fetch: call, config, LIBRARY_KEY: "lib", LIBRARY_MAX: 500, tokenRefreshTimer: 0, clearTimeout,
    selectedDevice: "d", currentResult: { ...mine }, detailAlbum: null, document: { getElementById: el }, updateDefaultDeviceDropdown() {}, updateSpotifyUI() {}, showToast() {},
    localStorage: { getItem: k => store.get(k) ?? null, setItem: (k, v) => store.set(k, v) } });
  vm.runInContext(between("function spotifyDisconnect()", "function isSpotifyConnected()") + between("function getLibrary()", "// ─── ") +
    between("async function syncLibraryToCloud()", "// Same album on two devices") + "\nspotifyDisconnect();", page);
  await new Promise(r => setTimeout(r, 20));
  const kept = JSON.parse(store.get("lib"));
  assert.equal(kept.length, 1); assert.equal(kept[0].uri, uri);
  assert.equal(store.get("lib").includes("playlist"), false);
  assert.equal(kv.get("family:TESTCODE").includes("playlist"), false);
  assert.deepEqual([config.spotifyToken, config.spotifyRefreshToken, config.spotifySaveLibrary, config.devices.length, config.defaultDevice, page.selectedDevice, page.currentResult.playlistUri], ["", "", false, 0, "", null, undefined]);

  // A token refresh already in progress must not sign the user back in after they disconnect.
  let answer; const auth = { spotifyToken: "old", spotifyRefreshToken: "r" };
  const race = vm.createContext({ config: auth, Date, JSON, fetch: () => new Promise(r => { answer = r; }), localStorage: { setItem() {} }, updateSpotifyUI() {}, scheduleTokenRefresh() {} });
  vm.runInContext(between("async function refreshSpotifyToken()", "async function ensureSpotifyToken()"), race);
  const reply = { json: async () => ({ access_token: "new", refresh_token: "r2", expires_in: 3600 }) };
  let pending = vm.runInContext("refreshSpotifyToken()", race);
  auth.spotifyToken = auth.spotifyRefreshToken = ""; answer(reply);
  assert.equal(await pending, false); assert.equal(auth.spotifyToken, ""); assert.equal(auth.spotifyRefreshToken, "");
  auth.spotifyToken = "old"; auth.spotifyRefreshToken = "r";
  pending = vm.runInContext("refreshSpotifyToken()", race); answer(reply);
  assert.equal(await pending, true); assert.equal(auth.spotifyToken, "new");
  kv.clear();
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

  // Records without a Spotify link (Apple Music only, every Android scan, MusicBrainz only) are shared too.
  const push = (...library_data) => call("/api/library/save", { method: "POST", body: JSON.stringify({ family_code: "TESTCODE", library_data }) }).then(r => r.json());
  const stored = () => JSON.parse(kv.get("family:TESTCODE") || "[]");
  const appleArt = "https://is1-ssl.mzstatic.com/image/thumb/synthetic/600x600bb.jpg";
  const apple = { id: "applemusic:album:1001", name: "Apple Album", artist: "Band", year: "1999", appleMusicId: "1001",
    appleMusicUrl: "https://music.apple.com/gb/album/synthetic/1001", image: appleArt, imageLarge: appleArt, barcode: "0123456789012",
    catalogueSource: "other", source: "barcode", scannedAt: "2026-02-01T00:00:00Z" };
  const disc = { id: "local:nobody:rare disc", name: "Rare Disc", artist: "Nobody", year: "", catalogueSource: "other", source: "search", scannedAt: "2026-02-02T00:00:00Z" };
  kv.clear();
  assert.deepEqual(await push(apple, disc), { ok: true, total: 2, added: 2 });
  assert.deepEqual(await push(apple, disc), { ok: true, total: 2, added: 0 });
  const erin = device([]);
  assert.equal(await erin.loadCloudLibrary(), 2);
  assert.equal(await erin.loadCloudLibrary(), 0);
  const shownApple = erin.displayAlbum(erin.getLibrary().find(r => r.appleMusicId));
  assert.deepEqual([shownApple.name, shownApple.image, shownApple.attribution], ["Apple Album", appleArt, null]);

  // Version 1.0 apps send no source: a record without a Spotify link is still not ambiguous.
  kv.clear();
  const { catalogueSource: _drop, ...apple10 } = apple;
  await push(apple10);
  assert.equal(stored()[0].catalogueSource, "other");

  // The same disc from Android (Apple ID) and the web (Spotify link) is one album, whichever arrives first.
  // UPC-A and EAN-13 forms of one barcode are the same barcode.
  const spotifyCopy = { ...fresh, id: uri, barcode: "123456789012", scannedAt: "2026-02-03T00:00:00Z" };
  for (const order of [[apple, spotifyCopy], [spotifyCopy, apple]]) {
    kv.clear();
    for (const r of order) await push(r);
    assert.equal(stored().length, 1);
    const [r] = stored();
    assert.deepEqual([r.id, r.uri, r.appleMusicId, r.name], [uri, uri, "1001", order[0].name]);
    const member = device([order[1]]);
    await member.loadCloudLibrary();
    assert.equal(member.getLibrary().length, 1);
    assert.deepEqual([member.getLibrary()[0].id, member.getLibrary()[0].name], [uri, order[1].name]);
    assert.notEqual(member.displayAlbum(member.getLibrary()[0]).name, "Saved release (rescan to confirm catalogue)");
  }

  // Two entries that a later record links together collapse into one.
  kv.clear();
  const { barcode: _b, ...appleNoBarcode } = apple;
  await push(appleNoBarcode, spotifyCopy);
  assert.equal(stored().length, 2);
  await push({ ...spotifyCopy, appleMusicId: "1001" });
  assert.equal(stored().length, 1);

  // Different albums stay apart: other editions on Spotify, and self-titled albums with different IDs.
  kv.clear();
  await push(spotifyCopy, { ...spotifyCopy, id: uri.replace("A", "Z"), uri: uri.replace("A", "Z") },
    { ...appleNoBarcode, id: "applemusic:album:1", appleMusicId: "1", name: "Weezer", artist: "Weezer" },
    { ...appleNoBarcode, id: "applemusic:album:2", appleMusicId: "2", name: "Weezer", artist: "Weezer" },
    { ...disc, name: "Weezer", artist: "Weezer", barcode: "5550001" });
  assert.equal(stored().length, 5);
  const frank = device([]);
  assert.equal(await frank.loadCloudLibrary(), 5);

  // Links and artwork are checked before other people's devices see them; unusable records are skipped.
  kv.clear();
  await push({ ...apple, appleMusicUrl: "https://evil.test/", image: "javascript:alert(1)", playlistUri: "spotify:playlist:x", extra: 1 },
    { name: "" }, { name: { x: 1 } }, { name: "No link", catalogueSource: "spotify" }, null, "x");
  assert.equal(stored().length, 1);
  assert.deepEqual([stored()[0].appleMusicUrl, stored()[0].image, stored()[0].playlistUri, stored()[0].extra], [undefined, undefined, undefined, undefined]);
  await push({ ...spotifyCopy, appleMusicUrl: "https://evil.test/" });
  assert.equal(stored()[0].appleMusicUrl, undefined);

  // Track numbers from shared records are never written out as HTML.
  const els = { trackListContent: {} };
  const view = vm.createContext({ document: { getElementById: i => els[i] } });
  vm.runInContext(between("const SPOTIFY_FULL_LOGO =", "let lastScannedBarcode") + html.match(/^function escHtml.*$/m)[0] + "\n" +
    between("function renderMatchedTracks(", "\nfunction closeDetail") + "\nrenderMatchedTracks([{ title: '<i>t</i>', position: '<img src=x onerror=alert(1)>', found: true }]);", view);
  assert.ok(!/<img src=x|<i>/.test(els.trackListContent.innerHTML));
  console.log("Family sync tests passed (in-memory KV, no network).");
})().catch(e => { console.error(e); process.exit(1); });
