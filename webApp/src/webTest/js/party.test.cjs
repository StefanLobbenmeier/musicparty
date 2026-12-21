const test = require("node:test");
const assert = require("node:assert/strict");
const vm = require("node:vm");
const fs = require("node:fs");
const path = require("node:path");

function services(responses = {}) {
    const window = {};
    const fetch = async url => {
        const key = url.slice("https://api.spotify.com/v1/".length);
        assert.ok(Object.hasOwn(responses, key), "Unexpected request " + url);
        const data = responses[key];
        return typeof data === "number" ? { status: data, ok: false } : { ok: true, json: () => data };
    };
    vm.runInNewContext(fs.readFileSync(path.join(__dirname, "../../webMain/resources/party.js"), "utf8"), {
        window, fetch, URL, URLSearchParams, document: { baseURI: "https://example.org/musicparty/" }
    });
    const api = window.MusicPartyBrowser;
    return {
        scannedId: api.scannedId,
        request: (operation, kind, value, name = "") => new Promise((resolve, reject) =>
            api.request("", operation, kind, value, name, (result, error) =>
                error ? reject(new Error(error)) : resolve(JSON.parse(result))))
    };
}

const id = "a".repeat(22);
const track = { id, name: "Title", artists: [{ id, name: "Credit" }], duration_ms: 123000 };

test("only track links produce an identifier", () => {
    const { scannedId } = services();
    for (const link of ["/play/spotify/" + id, "https://example.org/musicparty/play/spotify/" + id,
        "spotify:track:" + id, "https://open.spotify.com/intl-de/track/" + id + "?si=1"]) {
        assert.equal(scannedId(link), id);
    }
    for (const link of [id, "javascript:alert(1)", "https://open.spotify.com.evil.example/track/" + id,
        "https://open.spotify.com/album/" + id, "/play/spotify/short", "/play/spotify/" + id + "/extra"]) {
        assert.equal(scannedId(link), "");
    }
});

test("album expansion pages through playable tracks and carries release metadata", async () => {
    const { request } = services({
        ["albums/" + id]: { release_date: "2000-12-01", images: [{ url: "cover" }],
            tracks: { items: [track, { ...track, is_playable: false }], next: "https://api.spotify.com/v1/next" } },
        next: { items: [{ ...track, id: "c".repeat(22) }] }
    });
    const songs = await request("expand", "album", id);
    assert.deepEqual(songs.map(s => s.id), [id, "c".repeat(22)]);
    assert.equal(songs[0].year, 2000);
    assert.equal(songs[0].artwork, "cover");
    assert.deepEqual(songs[0].artists, track.artists);
});

test("playlist expansion accepts both Spotify response formats", async () => {
    const { request } = services({
        ["playlists/" + id + "/items?limit=50"]: { items: [null, { item: track }, { track },
            { track: { ...track, is_local: true } }, { item: { ...track, type: "episode" } }] }
    });
    assert.equal((await request("expand", "playlist", id)).length, 2);
});

test("artist search fallback filters namesakes by artist ID", async () => {
    const { request } = services({
        ["artists/" + id + "/top-tracks"]: 403,
        "search?q=artist%3A%22Credit%22&type=track&limit=10": {
            tracks: { items: [track, { ...track, artists: [{ id: "other", name: "Credit" }] }] }
        }
    });
    assert.equal((await request("expand", "artist", id, "Credit")).length, 1);
});
