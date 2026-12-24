const test = require("node:test");
const assert = require("node:assert/strict");
const vm = require("node:vm");
const fs = require("node:fs");
const path = require("node:path");

function services(responses = {}, musicBrainz) {
    const window = {};
    const fetch = async (url, options) => {
        if (url.startsWith("https://musicbrainz.org/")) {
            assert.ok(musicBrainz, "Unexpected MusicBrainz request");
            return musicBrainz(new URL(url), options);
        }
        const key = url.slice("https://api.spotify.com/v1/".length);
        assert.ok(Object.hasOwn(responses, key), "Unexpected request " + url);
        const data = responses[key];
        return typeof data === "number" ? { status: data, ok: false } : { ok: true, json: () => data };
    };
    vm.runInNewContext(fs.readFileSync(path.join(__dirname, "../../webMain/resources/party.js"), "utf8"), {
        window, fetch, URL, URLSearchParams, AbortSignal, setTimeout,
        document: { baseURI: "https://example.org/musicparty/" }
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

test("Bingo batches distinct ISRCs, uses the earliest matching recording, and caches hits and misses", async () => {
    const ids = Array.from({ length: 50 }, (_, index) => String(index).padStart(22, "0"));
    const isrcs = ids.map((_, index) => "USSM1" + String(index).padStart(7, "0"));
    const tracks = ids.map((id, index) => ({
        ...track, id, album: { release_date: "2020" }, external_ids: { isrc: isrcs[index] }
    }));
    tracks[49].external_ids.isrc = isrcs[0].toLowerCase();
    const path = ids => "tracks?" + new URLSearchParams({ ids: ids.join(",") });
    const recordingId = "de798de6-70fc-49f6-b580-339cd2e62052";
    let queries = 0;
    const { request } = services({
        [path(ids)]: { tracks },
        [path(ids.slice(0, 3))]: { tracks: tracks.slice(0, 3) }
    }, (url, options) => {
        queries++;
        assert.equal(url.pathname, "/ws/2/recording");
        assert.equal(url.searchParams.get("query"), "isrc:(" + isrcs.slice(0, 49).join(" OR ") + ")");
        assert.equal(url.searchParams.get("limit"), "100");
        assert.equal(options.headers.Authorization, undefined);
        return { ok: true, json: () => ({ count: 4, recordings: [
            { id: "026fa041-3917-4c73-9079-ed16e36f20f8", isrcs: [isrcs[0]], "first-release-date": "2000" },
            { id: "b6ba6e05-53b2-435a-939d-1033cf61bde6", isrcs: [isrcs[0]], "first-release-date": "1982" },
            { id: recordingId, isrcs: [isrcs[0], isrcs[1]], "first-release-date": "1982-11-30" },
            { id: recordingId, isrcs: ["GBAHT1600302"], "first-release-date": "1970" }
        ] }) };
    });
    const songs = await request("resolveForBingo", "", ids.join(","));
    assert.deepEqual(songs.map(song => song.id), ids);
    for (const index of [0, 1, 49]) {
        assert.deepEqual(songs[index].recording, { id: recordingId, firstReleaseDate: "1982-11-30" });
        assert.equal(songs[index].year, 2020);
    }
    assert.equal(songs[2].recording, null);
    assert.deepEqual(await request("resolveForBingo", "", ids.slice(0, 3).join(",")), songs.slice(0, 3));
    assert.equal(queries, 1);
});

test("Bingo keeps playable tracks with their Spotify year during MusicBrainz throttling", async () => {
    let queries = 0;
    const { request } = services({
        ["tracks?ids=" + id]: { tracks: [
            null, { ...track, album: { release_date: "2020" }, external_ids: { isrc: "USSM19902990" } }
        ] }
    }, () => {
        queries++;
        return { ok: false, status: 503, headers: new Headers({ "Retry-After": "30" }) };
    });
    for (let attempt = 0; attempt < 2; attempt++) {
        const songs = await request("resolveForBingo", "", id);
        assert.equal(songs.length, 1);
        assert.equal(songs[0].year, 2020);
        assert.equal(songs[0].recording, null);
    }
    assert.equal(queries, 1);
});

test("Bingo spaces MusicBrainz requests and searches additional result pages", async () => {
    const isrc = "USSM19902990";
    const recordingId = "de798de6-70fc-49f6-b580-339cd2e62052";
    const requests = [];
    const { request } = services({
        ["tracks?ids=" + id]: { tracks: [{ ...track, external_ids: { isrc } }] }
    }, url => {
        const offset = Number(url.searchParams.get("offset"));
        requests.push({ offset, time: performance.now() });
        const recordings = offset === 0 ? [] : [
            { id: recordingId, isrcs: [isrc], "first-release-date": "1982-11-30" }
        ];
        return { ok: true, json: () => ({ count: 101, recordings }) };
    });
    const [song] = await request("resolveForBingo", "", id);
    assert.deepEqual(song.recording, { id: recordingId, firstReleaseDate: "1982-11-30" });
    assert.deepEqual(requests.map(({ offset }) => offset), [0, 100]);
    assert.ok(requests[1].time - requests[0].time >= 1000);
});
