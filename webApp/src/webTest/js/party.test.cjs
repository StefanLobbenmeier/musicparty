const test = require("node:test");
const assert = require("node:assert/strict");
const vm = require("node:vm");
const fs = require("node:fs");
const path = require("node:path");

function services(responses = {}, musicBrainz, captureMusicBrainz) {
    const window = { MusicPartyTelemetry: { capture() {}, captureMusicBrainz } };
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
        request: (operation, kind, value, name = "") => new Promise((resolve, reject) =>
            api.request("", operation, kind, value, name, (result, error) =>
                error ? reject(new Error(error)) : resolve(JSON.parse(result))))
    };
}

const id = "a".repeat(22);
const track = { id, name: "Title", artists: [{ id, name: "Credit" }], duration_ms: 123000 };

test("the scanner resolves Spotify track links and rejects unsupported links", async () => {
    const { request } = services({ ["tracks/" + id]: track });
    for (const link of ["/play/spotify/" + id, "https://example.org/musicparty/play/spotify/" + id,
        "spotify:track:" + id, "https://open.spotify.com/intl-de/track/" + id + "?si=1"]) {
        assert.equal((await request("resolveScannedTrack", "", link)).id, id);
    }
    for (const link of [id, "javascript:alert(1)", "https://open.spotify.com.evil.example/track/" + id,
        "https://open.spotify.com/album/" + id, "/play/spotify/short", "/play/spotify/" + id + "/extra"]) {
        await assert.rejects(request("resolveScannedTrack", "", link), /Unsupported code/);
    }
});

test("Hitster card numbers select one track at the matching playlist offset", async () => {
    const editions = {
        "de": "26zIHVncgI9HmHlgYWwnDi",
        "de/aaaa0012": "15hZ0ez6sHYhTeCCshxJTN",
        "de/aaaa0015": "2u0vgWYqU1TWVcDehJnZuN",
        "de/aaaa0019": "58y9xPPIRWd8tqlOaKoDOI",
        "de/aaaa0026": "2jlbmBYM1RLZrsyY67wuDQ",
        "de/aaaa0040": "3QWNtOG8LrhClKhHqFRBHS",
        "de/aaaa0039": "4oYTRg0JI48jucsJOLily1",
    };
    const cases = Object.entries(editions).map(([edition, playlist], index) => {
        const origin = index === 0 ? "www.hitstergame.com" : "https://www.hitstergame.com";
        const card = String(index + 1).padStart(3, "0");
        return [origin + "/" + edition + "/" + card + "/?source=qr",
            "playlists/" + playlist + "/items?limit=1&offset=" + index];
    });
    const { request } = services(Object.fromEntries(cases.map(([, query]) => [query, { items: [{ item: track }] }])));
    for (const [link] of cases) assert.equal((await request("resolveScannedTrack", "", link)).id, id);
});

test("the scanner rejects malformed or unsupported Hitster cards before making a request", async () => {
    const { request } = services();
    for (const path of ["fr/1", "de/unknown/1", "de/0", "de/-1", "de/1.5", "de/9007199254740992", "de/1/extra"]) {
        await assert.rejects(request("resolveScannedTrack", "", "https://www.hitstergame.com/" + path), /Unsupported code/);
    }
    await assert.rejects(request("resolveScannedTrack", "", "https://www.hitstergame.com.example.org/de/1"), /Unsupported code/);
});

test("Hitster supports legacy playlist items and enriches the track by ISRC", async () => {
    const path = "playlists/26zIHVncgI9HmHlgYWwnDi/";
    const isrc = "USSM19902990";
    const recordingId = "de798de6-70fc-49f6-b580-339cd2e62052";
    const { request } = services({
        [path + "items?limit=1&offset=0"]: 404,
        [path + "tracks?limit=1&offset=0"]: { items: [{ track: { ...track, external_ids: { isrc } } }] },
    }, url => {
        assert.equal(url.searchParams.get("query"), "isrc:(" + isrc + ")");
        return { ok: true, json: () => ({ count: 1, recordings: [
            { id: recordingId, isrcs: [isrc], "first-release-date": "1982" }
        ] }) };
    });
    const result = await request("resolveScannedTrack", "", "https://www.hitstergame.com/de/1");
    assert.equal(result.id, id);
    assert.deepEqual(result.recording, { id: recordingId, firstReleaseDate: "1982" });
});

test("Hitster returns no track for missing or unplayable playlist entries", async () => {
    const path = "playlists/26zIHVncgI9HmHlgYWwnDi/items?limit=1&offset=";
    const { request } = services({
        [path + "0"]: { items: [] },
        [path + "1"]: { items: [{ item: { ...track, is_playable: false } }] },
    });
    for (const number of [1, 2]) {
        assert.equal(await request("resolveScannedTrack", "", "https://www.hitstergame.com/de/" + number), null);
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
        assert.equal(options.headers, undefined);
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
    const failures = [];
    const { request } = services({
        ["tracks?ids=" + id]: { tracks: [
            null, { ...track, album: { release_date: "2020" }, external_ids: { isrc: "USSM19902990" } }
        ] }
    }, () => {
        queries++;
        return { ok: false, status: 503, headers: new Headers({ "Retry-After": "30", "Content-Length": "157" }) };
    }, (type, stack, diagnostics) => failures.push({ type, ...diagnostics }));
    for (let attempt = 0; attempt < 2; attempt++) {
        const songs = await request("resolveForBingo", "", id);
        assert.equal(songs.length, 1);
        assert.equal(songs[0].year, 2020);
        assert.equal(songs[0].recording, null);
    }
    assert.equal(queries, 1);
    assert.equal(failures.length, 1);
    const { duration_ms, request_url_bytes, ...diagnostics } = failures[0];
    assert.ok(duration_ms >= 0);
    assert.ok(request_url_bytes > 0);
    assert.deepEqual(diagnostics, {
        type: "Error", endpoint: "search", stage: "http", http_status: 503, retry_after_ms: 30000,
        response_bytes: 157, batch_size: 1, page_limit: 100, page_offset: 0, attempt: 1, previous_status: null,
    });
});

test("the Beatles remaster uses the original session release in Bingo and when scanned", async () => {
    const spotifyId = "4pbG9SUmWIvsROVLF0zF9s";
    const isrc = "GBUM71505904";
    const remasterId = "a5bd7020-119b-49e1-9bc4-6964b99db602";
    const originalId = "e9433409-2786-4194-8dfb-9427e6ba34d2";
    const coverId = "026fa041-3917-4c73-9079-ed16e36f20f8";
    const liveId = "b6ba6e05-53b2-435a-939d-1033cf61bde6";
    const workId = "14f552db-5921-3699-a807-a0b944d9f725";
    const artistCredit = [{ artist: { id: "b10bbbfc-cf9e-42e0-be17-e2c3e1d2600d" } }];
    const title = "I Want to Hold Your Hand";
    const release = (id, date) => ({ id, "first-release-date": date, "artist-credit": artistCredit });
    const performance = { type: "performance", begin: "1963-10-17", end: "1963-10-17", attributes: [] };
    const beatlesTrack = {
        ...track, id: spotifyId, name: title + " - Remastered 2015",
        album: { release_date: "2015" }, external_ids: { isrc },
    };
    const requests = [];
    const { request } = services({
        ["tracks?ids=" + spotifyId]: { tracks: [beatlesTrack] },
        ["tracks/" + spotifyId]: beatlesTrack,
    }, url => {
        requests.push(url.pathname);
        const query = url.searchParams.get("query");
        const result = data => ({ ok: true, json: () => data });
        if (query === "isrc:(" + isrc + ")") {
            return result({ count: 1, recordings: [{ ...release(remasterId, "2015-11-06"), isrcs: [isrc] }] });
        }
        if (url.pathname === "/ws/2/recording/" + remasterId) {
            return result({ ...release(remasterId, "2015-11-06"), title, relations: [
                { ...performance, work: { id: workId } },
            ] });
        }
        if (url.pathname === "/ws/2/work/" + workId) {
            return result({ id: workId, relations: [
                ...[remasterId, originalId, coverId].map(id => ({ ...performance, recording: { id, title } })),
                { ...performance, attributes: ["live"], recording: { id: liveId, title } },
            ] });
        }
        assert.equal(query, "rid:" + originalId + " OR rid:" + coverId);
        return result({ count: 2, recordings: [
            { ...release(coverId, "1963-11-01"), "artist-credit": [{ artist: { id: "other-artist" } }] },
            release(originalId, "1963-11-29"),
        ] });
    });

    const [song] = await request("resolveForBingo", "", spotifyId);
    assert.equal(song.id, spotifyId);
    assert.equal(song.year, 2015);
    assert.deepEqual(song.recording, {
        id: remasterId, firstReleaseDate: "2015-11-06",
        originalRelease: { id: originalId, firstReleaseDate: "1963-11-29" },
    });
    assert.deepEqual(await request("resolveScannedTrack", "", "spotify:track:" + spotifyId), song);
    assert.deepEqual(requests, ["/ws/2/recording", "/ws/2/recording/" + remasterId,
        "/ws/2/work/" + workId, "/ws/2/recording"]);
});

test("MusicBrainz diagnostics distinguish browser request failures from invalid JSON", async () => {
    const responses = {
        ["tracks?ids=" + id]: { tracks: [{ ...track, external_ids: { isrc: "QM7282022872" } }] }
    };
    const cases = [
        [() => { throw new DOMException("Browser timeout", "TimeoutError"); }, "TimeoutError", "fetch", null],
        [() => ({ ok: true, status: 200, json: () => { throw new SyntaxError("Invalid JSON"); } }), "SyntaxError", "decode", 200],
    ];
    for (const [musicBrainz, expectedType, expectedStage, expectedStatus] of cases) {
        const failures = [];
        const { request } = services(responses, musicBrainz, (type, stack, diagnostics) => {
            failures.push([type, diagnostics.stage, diagnostics.http_status]);
        });
        const [song] = await request("resolveForBingo", "", id);
        assert.equal(song.recording, null);
        assert.deepEqual(failures, [[expectedType, expectedStage, expectedStatus]]);
    }
});

test("Bingo retries a temporarily unavailable MusicBrainz search and resolves Dynamite by ISRC", async () => {
    const isrc = "QM7282022872";
    const requests = [];
    const { request } = services({
        ["tracks?ids=" + id]: { tracks: [{
            ...track, name: "Dynamite", album: { release_date: "2020" }, external_ids: { isrc }
        }] }
    }, (url, options) => {
        requests.push({ query: url.searchParams.get("query"), time: performance.now() });
        assert.equal(options.headers, undefined);
        if (requests.length === 1) return { ok: false, status: 503, headers: new Headers() };
        return { ok: true, json: () => ({ count: 1, recordings: [{
            id: "db965fe4-9e56-4fc7-837b-b2a0dcdb3206", isrcs: [isrc], "first-release-date": "2020-08-21"
        }] }) };
    });
    const [song] = await request("resolveForBingo", "", id);
    assert.deepEqual(song.recording, { id: "db965fe4-9e56-4fc7-837b-b2a0dcdb3206", firstReleaseDate: "2020-08-21" });
    assert.deepEqual(requests.map(({ query }) => query), ["isrc:(" + isrc + ")", "isrc:(" + isrc + ")"]);
    assert.ok(requests[1].time - requests[0].time >= 1000);
});

test("the reveal can recover an indexed search miss through the exact ISRC endpoint", async () => {
    const isrc = "QM7282022872";
    const recordingId = "db965fe4-9e56-4fc7-837b-b2a0dcdb3206";
    const paths = [];
    const { request } = services({
        ["tracks?ids=" + id]: { tracks: [{ ...track, external_ids: { isrc } }] }
    }, url => {
        paths.push(url.pathname);
        if (url.pathname === "/ws/2/recording") {
            return { ok: true, json: () => ({ count: 0, recordings: [] }) };
        }
        return { ok: true, json: () => ({ isrc, recordings: [{
            id: recordingId, "first-release-date": "2020-08-21"
        }] }) };
    });
    const [song] = await request("resolveForBingo", "", id);
    assert.equal(song.recording, null);
    const recording = { id: recordingId, firstReleaseDate: "2020-08-21" };
    assert.deepEqual(await request("recordingForTrack", "", id), recording);
    assert.deepEqual(await request("recordingForTrack", "", id), recording);
    assert.deepEqual(paths, ["/ws/2/recording", "/ws/2/isrc/" + isrc]);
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
