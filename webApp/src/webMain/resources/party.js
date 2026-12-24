// Browser services shared by the Kotlin/JS and Kotlin/Wasm entry points.
(() => {
    const idPattern = /^[A-Za-z0-9]{22}$/;
    const isrcPattern = /^[A-Z]{2}[A-Z0-9]{3}[0-9]{7}$/;
    const api = "https://api.spotify.com/v1/";
    const image = item => item?.images?.[0]?.url || "";
    const reportException = (operation, error) => window.MusicPartyTelemetry?.capture(
        operation, error?.name || "Error", error?.stack || "", 0, "", "",
    );
    const recordingCache = new Map();
    const searchMisses = new Set();
    const trackIsrcs = new Map();
    let recordingRequests = Promise.resolve();
    let nextRecordingRequest = 0;
    let recordingBackoffUntil = 0;

    class MusicBrainzRequestError extends Error {
        constructor(cause, diagnostics) {
            super("MusicBrainz lookup failed", { cause });
            this.diagnostics = diagnostics;
        }
    }

    async function fetchRecordingPage(path, lookup) {
        const url = "https://musicbrainz.org/ws/2/" + path;
        let previousStatus = null;
        for (let attempt = 1; ; attempt++) {
            const wait = nextRecordingRequest - Date.now();
            if (wait > 0) await new Promise(resolve => setTimeout(resolve, wait));
            const startedAt = Date.now();
            nextRecordingRequest = startedAt + 1100;
            const diagnostics = {
                ...lookup, attempt, previous_status: previousStatus, request_url_bytes: url.length,
                stage: "fetch", http_status: null, response_bytes: null, retry_after_ms: null,
            };

            try {
                // Let the browser send its own User-Agent so the cross-origin GET needs no preflight.
                const response = await fetch(url, { signal: AbortSignal.timeout(6000) });
                diagnostics.http_status = response.status;
                const contentLength = response.headers?.get("Content-Length");
                if (/^\d+$/.test(contentLength)) diagnostics.response_bytes = Number(contentLength);
                if (response.ok) {
                    diagnostics.stage = "decode";
                    const page = await response.json();
                    if (!Array.isArray(page?.recordings) ||
                        (lookup.endpoint === "search" && !Number.isSafeInteger(page.count))) {
                        throw new TypeError("Invalid MusicBrainz response");
                    }
                    return page;
                }
                if (lookup.endpoint === "isrc" && response.status === 404) return null;

                diagnostics.stage = "http";
                if (response.status === 429 || response.status === 503) {
                    const retryAfter = response.headers.get("Retry-After");
                    const now = Date.now();
                    const retryTime = /^\d+$/.test(retryAfter) ? now + Number(retryAfter) * 1000 : Date.parse(retryAfter);
                    if (Number.isFinite(retryTime)) diagnostics.retry_after_ms = Math.max(0, retryTime - now);
                    const delay = diagnostics.retry_after_ms ?? (response.status === 503 ? 1100 : 5000);
                    if (attempt === 1 && delay <= 2000) {
                        previousStatus = response.status;
                        nextRecordingRequest = Math.max(nextRecordingRequest, now + delay);
                        continue;
                    }
                    recordingBackoffUntil = now + Math.max(5000, delay);
                }
                throw new Error("MusicBrainz request failed");
            } catch (error) {
                throw new MusicBrainzRequestError(error, { ...diagnostics, duration_ms: Date.now() - startedAt });
            }
        }
    }

    function earlierRecording(previous, recording) {
        if (!/^[\da-f]{8}-(?:[\da-f]{4}-){3}[\da-f]{12}$/i.test(recording.id)) return previous;
        const date = recording["first-release-date"];
        const firstReleaseDate = /^(?!0000)\d{4}(?:-(?:0[1-9]|1[0-2])(?:-(?:0[1-9]|[12]\d|3[01]))?)?$/.test(date)
            ? date : null;
        const oldDate = previous?.firstReleaseDate;
        // A partial date sorts after more precise dates in the same year or month.
        if (!previous || (firstReleaseDate && (!oldDate || firstReleaseDate + "~" < oldDate + "~"))) {
            return { id: recording.id, firstReleaseDate };
        }
        return previous;
    }

    async function searchRecordings(isrcs) {
        const limit = 100;
        const query = "isrc:(" + isrcs.join(" OR ") + ")";
        const matches = new Map(isrcs.map(isrc => [isrc, null]));
        let count = 0;
        for (let offset = 0; offset === 0 || offset < count; offset += limit) {
            const params = new URLSearchParams({ query, fmt: "json", limit, offset });
            const page = await fetchRecordingPage("recording?" + params, {
                endpoint: "search", batch_size: isrcs.length, page_limit: limit, page_offset: offset,
            });
            count = page.count;
            for (const recording of page.recordings) {
                for (const isrc of recording.isrcs || []) {
                    if (matches.has(isrc)) matches.set(isrc, earlierRecording(matches.get(isrc), recording));
                }
            }
        }
        for (const [isrc, recording] of matches) {
            if (recording) recordingCache.set(isrc, recording);
            else searchMisses.add(isrc);
        }
    }

    function queueRecordingLookup(run) {
        const lookup = recordingRequests.then(async () => {
            if (Date.now() < recordingBackoffUntil) return;
            try {
                await run();
            } catch (error) {
                recordingBackoffUntil = Math.max(recordingBackoffUntil, Date.now() + 5000);
                if (error instanceof MusicBrainzRequestError) {
                    window.MusicPartyTelemetry?.captureMusicBrainz?.(
                        error.cause?.name || "Error", error.cause?.stack || "", error.diagnostics,
                    );
                } else {
                    reportException("browser.musicbrainz", error);
                }
            }
        });
        recordingRequests = lookup;
        return lookup;
    }

    async function attachRecordings(songs) {
        const isrcs = new Set();
        for (const { track, isrc } of songs) {
            if (!isrcPattern.test(isrc)) continue;
            trackIsrcs.set(track.id, isrc);
            isrcs.add(isrc);
        }
        await queueRecordingLookup(async () => {
            const missing = [...isrcs].filter(isrc => !recordingCache.has(isrc) && !searchMisses.has(isrc)).sort();
            if (missing.length) await searchRecordings(missing);
        });
        return songs.map(({ track, isrc }) => ({ ...track, recording: recordingCache.get(isrc) || null }));
    }

    async function recordingForTrack(id) {
        const isrc = trackIsrcs.get(id);
        if (!isrc) return null;
        await queueRecordingLookup(async () => {
            if (recordingCache.has(isrc)) return;
            const result = await fetchRecordingPage("isrc/" + isrc + "?fmt=json", { endpoint: "isrc", batch_size: 1 });
            recordingCache.set(isrc, result?.recordings.reduce(earlierRecording, null) ?? null);
        });
        return recordingCache.get(isrc) || null;
    }

    const hitsterPlaylists = new Map([
        ["de", "26zIHVncgI9HmHlgYWwnDi"], // Original
        ["de/aaaa0012", "15hZ0ez6sHYhTeCCshxJTN"], // Summer Party
        ["de/aaaa0015", "2u0vgWYqU1TWVcDehJnZuN"], // Guilty Pleasures
        ["de/aaaa0019", "58y9xPPIRWd8tqlOaKoDOI"], // Bingo
        ["de/aaaa0026", "2jlbmBYM1RLZrsyY67wuDQ"], // Movies & TV Soundtracks
        ["de/aaaa0040", "3QWNtOG8LrhClKhHqFRBHS"], // Celebration
        ["de/aaaa0039", "4oYTRg0JI48jucsJOLily1"], // Rock
    ]);

    function scannedTrack(raw) {
        const input = raw.trim();
        const uri = /^spotify:track:([A-Za-z0-9]{22})$/.exec(input);
        if (uri) return { id: uri[1] };
        try {
            const link = /^www\.hitstergame\.com\//i.test(input) ? "https://" + input : input;
            if (!/^(https?:\/\/|\/play\/)/i.test(link)) return null;
            const url = new URL(link, document.baseURI);
            const path = url.pathname;
            if (url.hostname === "www.hitstergame.com") {
                if (url.port || url.username || url.password) return null;
                const card = /^\/([a-z]+(?:\/[a-z0-9]+)?)\/([0-9]+)\/?$/.exec(path);
                if (!card) return null;
                const playlistId = hitsterPlaylists.get(card[1]);
                const number = Number(card[2]);
                return playlistId && Number.isSafeInteger(number) && number > 0
                    ? { playlistId, offset: number - 1 }
                    : null;
            }
            const match = url.hostname === "open.spotify.com"
                ? /^\/(?:intl-[a-z-]+\/)?track\/([A-Za-z0-9]{22})\/?$/.exec(path)
                : /\/play\/spotify\/([A-Za-z0-9]{22})\/?$/.exec(path);
            return match ? { id: match[1] } : null;
        } catch { return null; }
    }

    function song(track, album = track?.album) {
        if (!track || !idPattern.test(track.id) || track.is_local || track.is_playable === false ||
            track.restrictions?.reason || track.type === "episode" || !track.artists?.[0]?.id) return null;
        return {
            provider: "spotify", id: track.id, title: track.name,
            artists: track.artists.filter(a => a.id).map(({ id, name }) => ({ id, name })),
            artwork: image(album), duration: track.duration_ms || 0,
            year: Number(album?.release_date?.slice(0, 4)) || null
        };
    }

    function bingoSongs(tracks) {
        const available = tracks.flatMap(track => {
            const playable = song(track);
            return playable ? [{ track: playable, isrc: track.external_ids?.isrc?.toUpperCase() }] : [];
        });
        return available.length ? attachRecordings(available) : [];
    }

    async function catalog(token, operation, kind, value, name) {
        async function get(path, optional = []) {
            const response = await fetch(api + path, { headers: { Authorization: "Bearer " + token } });
            if (optional.includes(response.status)) return null;
            if (!response.ok) {
                const messages = {
                    401: "expired",
                    403: "Spotify denied access. For playlists, try one you own or collaborate on.",
                    404: "Unavailable on Spotify. Try another selection.",
                    429: "Spotify is limiting requests. Please try again later."
                };
                throw new Error(messages[response.status] || "Spotify request failed. Try again.");
            }
            return response.json();
        }
        async function search(type, query) {
            const page = await get("search?" + new URLSearchParams({ q: query, type, limit: 10 }));
            return page[type + "s"].items.filter(item => item && idPattern.test(item.id));
        }
        async function playlistPage(id, query, optional = []) {
            const path = "playlists/" + id;
            return await get(path + "/items?" + query, [404]) ?? get(path + "/tracks?" + query, optional);
        }
        if (operation === "account") {
            const account = await get("me");
            return account.display_name || account.id;
        }
        if (operation === "search") {
            return (await search(kind, value)).map(item => {
                const track = kind === "track" ? song(item) : null;
                if (kind === "track" && !track) return null;
                const count = item.total_tracks ?? item.items?.total ?? item.tracks?.total;
                return {
                    id: item.id, title: item.name, song: track, artwork: track?.artwork || image(item),
                    detail: item.artists?.map(a => a.name).join(", ") ||
                        (count != null ? count + " tracks" : item.owner?.display_name || "Artist")
                };
            }).filter(Boolean);
        }
        if (operation === "resolveForBingo") {
            if (!value) return [];
            const ids = [...new Set(value.split(","))];
            if (ids.length > 50 || !ids.every(id => idPattern.test(id))) {
                throw new Error("Invalid Spotify track batch.");
            }
            const { tracks } = await get("tracks?" + new URLSearchParams({ ids: ids.join(",") }));
            return bingoSongs(tracks);
        }
        if (operation === "resolveScannedTrack") {
            const target = scannedTrack(value);
            if (!target) throw new Error("Unsupported code. Try a supported Hitster card or a Spotify track link.");
            let track;
            if (target.playlistId) {
                const query = new URLSearchParams({ limit: 1, offset: target.offset });
                const page = await playlistPage(target.playlistId, query, [404]);
                const entry = page?.items?.[0];
                track = entry?.is_local ? null : entry?.item ?? entry?.track;
            } else {
                track = await get("tracks/" + target.id, [404]);
            }
            const [resolved] = await bingoSongs([track]);
            return resolved ?? null;
        }
        if (!idPattern.test(value)) throw new Error("Invalid Spotify identifier.");
        if (operation === "resolve") return song(await get("tracks/" + value, [404]));
        if (kind === "artist") {
            const top = await get("artists/" + value + "/top-tracks", [403, 404, 410]);
            const tracks = top?.tracks || await search("track", 'artist:"' + name + '"');
            return tracks.filter(t => t.artists.some(a => a.id === value)).map(t => song(t)).filter(Boolean);
        }
        const album = kind === "album" ? await get("albums/" + value) : null;
        let page = album ? album.tracks : await playlistPage(value, "limit=50");
        const songs = [];
        while (page) {
            for (const entry of page.items) {
                const track = album ? song(entry, album) : song(entry?.item ?? entry?.track);
                if (track) songs.push(track);
            }
            if (!page.next) break;
            if (!page.next.startsWith(api)) throw new Error("Invalid Spotify page.");
            page = await get(page.next.slice(api.length));
        }
        return songs;
    }

    function library(json) {
        return new Promise((resolve, reject) => {
            const open = indexedDB.open("MusicPartyLibrary", 1);
            const failure = () => reject(new Error("Cannot access local playlists. Check browser storage and retry."));
            open.onerror = failure;
            open.onupgradeneeded = () => {
                const store = open.result.createObjectStore("playlists", { keyPath: "id" });
                store.createIndex("uniqueName", "uniqueName", { unique: true });
            };
            open.onsuccess = () => {
                const db = open.result;
                try {
                    const tx = db.transaction("playlists", json ? "readwrite" : "readonly");
                    const store = tx.objectStore("playlists");
                    const draft = json && JSON.parse(json);
                    const now = Date.now();
                    const request = draft ? store.add({
                        id: crypto.randomUUID(), name: draft.name.trim(),
                        uniqueName: draft.name.trim().normalize().toLowerCase(), tracks: draft.tracks,
                        createdAt: now, updatedAt: now
                    }) : store.getAll();
                    tx.oncomplete = () => resolve(request.result);
                    tx.onabort = () => tx.error?.name === "ConstraintError"
                        ? reject(new Error("That name is taken. Choose a different playlist name."))
                        : failure();
                } catch { failure(); }
                finally { db.close(); }
            };
        });
    }

    function camera(frame, code, failed) {
        const video = document.createElement("video");
        video.muted = video.playsInline = true;
        const canvas = document.createElement("canvas");
        const ctx = canvas.getContext("2d", { willReadFrequently: true });
        let closed = false, timer, stream;
        function close() {
            closed = true;
            clearTimeout(timer);
            stream?.getTracks().forEach(t => t.stop());
            video.srcObject = null;
            window.removeEventListener("pagehide", close);
        }
        function capture() {
            if (closed) return;
            if (video.readyState >= 2) {
                const size = Math.min(video.videoWidth, video.videoHeight);
                const side = canvas.width = canvas.height = Math.min(640, size);
                ctx.drawImage(video, (video.videoWidth-size)/2, (video.videoHeight-size)/2, size, size, 0, 0, side, side);
                frame(canvas.toDataURL("image/jpeg", .72).split(",")[1]);
                const qr = window.jsQR(ctx.getImageData(0, 0, side, side).data, side, side);
                if (qr) code(qr.data);
            }
            timer = setTimeout(capture, 125);
        }
        window.addEventListener("pagehide", close);
        (async () => {
            if (!window.jsQR) throw new Error();
            stream = await navigator.mediaDevices.getUserMedia({ video: { facingMode: "environment" } });
            if (closed) return close();
            video.srcObject = stream;
            await video.play();
            capture();
        })().catch(error => {
            if (!closed) {
                reportException("browser.camera", error);
                failed("Camera unavailable. Allow camera access or paste a track link.");
            }
            close();
        });
        return close;
    }

    async function artwork(url) {
        if (!url.startsWith("https://")) return "";
        const response = await fetch(url);
        if (!response.ok) return "";
        const blob = await response.blob();
        return new Promise((resolve, reject) => {
            const reader = new FileReader();
            reader.onload = () => resolve(reader.result.split(",")[1]);
            reader.onerror = reject;
            reader.readAsDataURL(blob);
        });
    }

    window.MusicPartyBrowser = {
        camera,
        reducedMotion: () => matchMedia("(prefers-reduced-motion: reduce)").matches,
        request(token, operation, kind, value, name, done) {
            const result = operation === "library" ? library(value) :
                operation === "artwork" ? artwork(value) :
                operation === "recordingForTrack" ? recordingForTrack(value) : catalog(token, operation, kind, value, name);
            result.then(data => done(JSON.stringify(data), ""), error => {
                reportException("browser." + operation, error);
                done("", error.message || "Try again.");
            });
        }
    };
})();
