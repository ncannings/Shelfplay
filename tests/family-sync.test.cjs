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
function device(library, musicService = "spotify") {
  const store = new Map([["lib", JSON.stringify(library)]]);
  const ctx = vm.createContext({
    console: { log() {}, warn() {} }, AbortSignal, encodeURIComponent, URL,
    fetch: call, config: { familyCode: "TESTCODE", musicService }, refillArtwork() {}, LIBRARY_KEY: "lib", LIBRARY_MAX: 500,
    localStorage: { getItem: k => store.get(k) ?? null, setItem: (k, v) => store.set(k, v) },
  });
  vm.runInContext(
    between("const SERVICES =", "function chooseService(") + between("function serviceLink(", "function openInService(") +
    between("const SPOTIFY_FULL_LOGO =", "let lastScannedBarcode") +
    between("function getLibrary()", "// ─── ") +
    between("async function syncLibraryToCloud()", "async function saveAlbumToSpotify") +
    "\nthis.api = { getLibrary, addToLibrary, displayAlbum, syncLibraryToCloud, loadCloudLibrary, keepOnly, switchLibrary, serviceLink, serviceButtonText };", ctx);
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
  await call("/api/library/save", { method: "POST", body: JSON.stringify({ family_code: "OLDAPP", library_data: [{ ...oldRecord, uri: uri.replace("V", "W"), name: "Another Album", barcode: undefined }] }) });
  assert.equal(JSON.parse(kv.get("family:OLDAPP")).length, 2);
  assert.equal(kv.get("family:OLDAPP").includes("playlist"), false);

  // Disconnecting forgets account data but keeps the albums, and clears the family copy.
  const shelfEl = {}; const el = id => (shelfEl[id] ??= {});
  const store = new Map([["lib", JSON.stringify([{ ...fresh, id: uri, ...mine }])]]);
  kv.set("family:TESTCODE", JSON.stringify([{ ...fresh, id: uri, ...mine }]));
  const config = { familyCode: "TESTCODE", musicService: "spotify", spotifyToken: "t", spotifyRefreshToken: "r", spotifyTokenExpiry: 9, spotifyScopes: "s", spotifySaveLibrary: true, devices: [{ id: "d", name: "n" }], defaultDevice: "d" };
  const page = vm.createContext({ console: { log() {}, warn() {} }, AbortSignal, fetch: call, config, LIBRARY_KEY: "lib", LIBRARY_MAX: 500, tokenRefreshTimer: 0, clearTimeout,
    selectedDevice: "d", currentResult: { ...mine }, detailAlbum: null, document: { getElementById: el }, updateDefaultDeviceDropdown() {}, updateSpotifyUI() {}, showToast() {},
    localStorage: { getItem: k => store.get(k) ?? null, setItem: (k, v) => store.set(k, v) } });
  vm.runInContext(between("function spotifyDisconnect()", "function isSpotifyConnected()") + between("function getLibrary()", "// ─── ") +
    between("async function syncLibraryToCloud()", "async function loadCloudLibrary()") + between("const SERVICES =", "function chooseService(") + between("function spotifyContentURL(", "function isAmbiguousSpotify(") + "\nspotifyDisconnect();", page);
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
  const push = (...library_data) => call("/api/library/save", { method: "POST", body: JSON.stringify({ family_code: "TESTCODE", library_data }) }).then(r => r.json());
  const stored = () => JSON.parse(kv.get("family:TESTCODE") || "[]");
  const load = async () => (await call("/api/library/load?family_code=TESTCODE")).text();
  const service = /spotify|scdn|apple|mzstatic|youtube|playlist|trackUris|matchedTracks/i;
  const caa = "https://coverartarchive.org/release/11111111-2222-3333-4444-555555555555/front-250";
  const mbid = "11111111-2222-3333-4444-555555555555";
  const appleArt = "https://is1-ssl.mzstatic.com/image/thumb/synthetic/600x600bb.jpg";
  const discSpotify = { ...fresh, id: uri, barcode: "123456789012", mbid, mbTitle: "Synthetic Album (UK)", totalTracks: 9, scannedAt: "2026-02-03T00:00:00Z",
    matchedTracks: [{ title: "T", spotifyUri: "spotify:track:ABCDEFGHIJKLMNOPQRSTUV" }], trackUris: ["spotify:track:ABCDEFGHIJKLMNOPQRSTUV"], ...mine };
  const discApple = { id: "applemusic:album:1001", name: "Synthetic Album", artist: "A, B", year: "1999", appleMusicId: "1001", appleMusicUrl: "https://music.apple.com/gb/album/synthetic/1001",
    image: appleArt, imageLarge: appleArt, barcode: "0123456789012", catalogueSource: "other", artworkSource: "other", source: "barcode", scannedAt: "2026-02-01T00:00:00Z",
    matchedTracks: [{ title: "T", appleMusicId: "5" }] };

  // The shelf holds no service's links, whichever app sends them, and passes on none that older apps stored.
  for (const record of [discSpotify, discApple]) {
    kv.clear();
    assert.deepEqual(await push(record), { ok: true, total: 1, added: 1 });
    assert.ok(!service.test(kv.get("family:TESTCODE")), kv.get("family:TESTCODE"));
    kv.set("family:TESTCODE", JSON.stringify([record]));
    assert.ok(!service.test(await load()));
    await push();
    assert.ok(!service.test(kv.get("family:TESTCODE")), "the next save cleans the stored copy");
    let sent; const member = device([record], record === discApple ? "appleMusic" : "spotify");
    kv.clear(); const put = env.SHELFPLAY_KV.put; env.SHELFPLAY_KV.put = async (k, v) => { sent = v; return put(k, v); };
    await member.syncLibraryToCloud(); env.SHELFPLAY_KV.put = put;
    assert.ok(!service.test(sent));
  }
  const neutral = device([]).keepOnly(discSpotify, null);
  assert.ok(!service.test(JSON.stringify({ ...neutral })), JSON.stringify(neutral));
  assert.equal(neutral.name, "Synthetic Album (UK)", "the disc's own title, not Spotify's");

  // One disc scanned by a Spotify user and an Apple Music user is one album, and each keeps their own links.
  for (const order of [[discSpotify, discApple], [discApple, discSpotify]]) {
    kv.clear();
    for (const r of order) await push(r);
    assert.equal(stored().length, 1);
    const alice = device([discSpotify]), bob = device([discApple], "appleMusic");
    for (const member of [alice, bob]) { await member.loadCloudLibrary(); assert.equal(member.getLibrary().length, 1); }
    assert.equal(alice.getLibrary()[0].uri, uri); assert.equal(alice.getLibrary()[0].playlistUri, mine.playlistUri);
    assert.equal(alice.displayAlbum(alice.getLibrary()[0]).image, art);
    assert.equal(bob.getLibrary()[0].appleMusicId, "1001"); assert.equal(bob.getLibrary()[0].image, appleArt);
    const carol = device([], "youtubeMusic");
    assert.equal(await carol.loadCloudLibrary(), 1); assert.equal(await carol.loadCloudLibrary(), 0);
    assert.ok(!service.test(JSON.stringify(carol.getLibrary())));
  }

  // Switching service keeps every album and drops everything from the other service.
  const both = { ...discApple, id: uri, uri, trackUris: ["spotify:track:x"], ...mine };
  const sameName = [1, 2].map(n => ({ ...discApple, barcode: null, id: "applemusic:album:" + n, appleMusicId: String(n), name: "Weezer", artist: "Weezer" }));
  const shelf = [discSpotify, both, ...sameName, { ...legacy, barcode: null, uri: uri.replace("A", "Z"), id: uri.replace("A", "Z") }];
  const app = device([]);
  const toApple = app.switchLibrary(shelf.slice(1), "appleMusic");
  assert.equal(toApple.length, 4);
  assert.ok(!/spotify|scdn|playlist|trackUris/i.test(JSON.stringify(toApple)));
  assert.equal(toApple[0].appleMusicId, "1001"); assert.equal(toApple[0].image, appleArt);
  const toSpotify = app.switchLibrary(shelf, "spotify");
  assert.ok(!/apple|mzstatic/i.test(JSON.stringify(toSpotify)), JSON.stringify(toSpotify));
  assert.equal(toSpotify.length, 4, "one disc held twice becomes one"); assert.equal(new Set(toSpotify.map(a => a.id)).size, 4);
  assert.equal(toSpotify[0].uri, uri); assert.equal(toSpotify[0].playlistUri, mine.playlistUri);
  const toYouTube = app.switchLibrary(shelf, "youtubeMusic");
  assert.ok(!service.test(JSON.stringify(toYouTube)));
  assert.equal(toYouTube.length, 4, "one disc held twice becomes one");

  // A lookup that finishes after the user switched can't bring the old service back.
  const late = device([], "appleMusic");
  late.addToLibrary(discSpotify, "barcode");
  assert.ok(!/spotify|scdn/i.test(JSON.stringify(late.getLibrary())));
  assert.equal(late.getLibrary()[0].barcode, "123456789012");

  // Each user is only ever sent to their own service.
  const words = { name: "Rumours (Deluxe)", artist: "Fleetwood Mac", uri, appleMusicUrl: discApple.appleMusicUrl };
  const goes = (s, a) => { const d = device([], s), l = d.serviceLink(a); return [l.url, d.serviceButtonText(a)]; };
  assert.deepEqual(goes("spotify", words), ["https://open.spotify.com/album/ABCDEFGHIJKLMNOPQRSTUV", "Open in Spotify"]);
  assert.deepEqual(goes("appleMusic", words), [discApple.appleMusicUrl, "Open in Apple Music"]);
  assert.deepEqual(goes("youtubeMusic", words), ["https://music.youtube.com/search?q=Fleetwood%20Mac%20Rumours%20Deluxe", "Find in YouTube Music"]);
  assert.deepEqual(goes("spotify", { ...words, uri: null }), ["https://open.spotify.com/search/Fleetwood%20Mac%20Rumours%20Deluxe", "Find in Spotify"]);
  assert.deepEqual(goes("appleMusic", { ...words, appleMusicUrl: "https://evil.test/" }), ["https://music.apple.com/search?term=Fleetwood%20Mac%20Rumours%20Deluxe", "Find in Apple Music"]);

  // A legacy record whose source is unknown takes the family's facts as a set.
  kv.clear();
  await push({ ...discApple, barcode: "1234567", name: "Right Title", artist: "Right Artist" });
  const old = device([{ ...legacy, barcode: "1234567" }]);
  assert.notEqual(old.displayAlbum(old.getLibrary()[0]).name, "Right Title");
  await old.loadCloudLibrary();
  assert.equal(old.getLibrary().length, 1);
  assert.equal(old.displayAlbum(old.getLibrary()[0]).name, "Right Title");

  // Scanning again doesn't duplicate, and a cover scan keeps the disc's barcode.
  const erin = device([]);
  erin.addToLibrary(fresh, "barcode"); erin.addToLibrary({ ...fresh, barcode: null }, "cover");
  assert.deepEqual([erin.getLibrary().length, erin.getLibrary()[0].barcode], [1, "123"]);

  // Entries a later record links together collapse; different barcodes stay apart; Cover Art Archive covers are shared.
  kv.clear();
  await push({ name: "Rare", artist: "Nobody", source: "search" });
  await push({ name: "Rare", artist: "Nobody", barcode: "5550001", mbid, image: caa });
  assert.deepEqual([stored().length, stored()[0].barcode, stored()[0].image, stored()[0].id], [1, "5550001", caa, "barcode:5550001"]);
  await push({ name: "Rare", artist: "Nobody", barcode: "5550002" });
  assert.equal(stored().length, 2);

  // Unusable or hostile records are skipped or trimmed, and can't spoil what's there.
  kv.clear();
  assert.equal((await push({ name: "" }, { name: { x: 1 } }, { name: "x", artist: 5 }, { name: "y".repeat(501) }, null, "x")).total, 0);
  await push({ name: "Trim", artist: "Me", barcode: "<b>", mbid: "x", mbTrackCount: "<b>", image: "https://evil.test/coverartarchive.org/x", source: "zzz", scannedAt: "never", extra: 1 });
  assert.deepEqual(Object.keys(stored()[0]).sort(), ["artist", "catalogueSource", "id", "name", "scannedAt", "source", "year"]);
  assert.equal(stored()[0].source, "barcode");

  // Track numbers from shared records are never written out as HTML.
  const els = { trackListContent: {} };
  const view = vm.createContext({ document: { getElementById: i => els[i] } });
  vm.runInContext(between("const SPOTIFY_FULL_LOGO =", "let lastScannedBarcode") + html.match(/^function escHtml.*$/m)[0] + "\n" +
    between("function renderMatchedTracks(", "\nfunction closeDetail") + "\nrenderMatchedTracks([{ title: '<i>t</i>', position: '<img src=x onerror=alert(1)>', found: true }]);", view);
  assert.ok(!/<img src=x|<i>/.test(els.trackListContent.innerHTML));
  console.log("Family sync tests passed (in-memory KV, no network).");
})().catch(e => { console.error(e); process.exit(1); });
