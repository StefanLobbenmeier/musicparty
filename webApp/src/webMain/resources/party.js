// Browser services shared by the Kotlin/JS and Kotlin/Wasm entry points.
(() => {
    const idPattern = /^[A-Za-z0-9]{22}$/;
    const api = "https://api.spotify.com/v1/";
    const image = item => item?.images?.[0]?.url || "";
    const reportException = (operation, error) => window.MusicPartyTelemetry?.capture(
        operation, error?.name || "Error", error?.stack || "", 0, "", "",
    );

    function scannedId(raw) {
        const input = raw.trim();
        const uri = /^spotify:track:([A-Za-z0-9]{22})$/.exec(input);
        if (uri) return uri[1];
        try {
            if (!/^(https?:\/\/|\/play\/)/i.test(input)) return "";
            const url = new URL(input, document.baseURI);
            const path = url.pathname;
            const match = url.hostname === "open.spotify.com"
                ? /^\/(?:intl-[a-z-]+\/)?track\/([A-Za-z0-9]{22})\/?$/.exec(path)
                : /\/play\/spotify\/([A-Za-z0-9]{22})\/?$/.exec(path);
            return match?.[1] || "";
        } catch { return ""; }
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
        if (!idPattern.test(value)) throw new Error("Invalid Spotify identifier.");
        if (operation === "resolve") return song(await get("tracks/" + value, [404]));
        if (kind === "artist") {
            const top = await get("artists/" + value + "/top-tracks", [403, 404, 410]);
            const tracks = top?.tracks || await search("track", 'artist:"' + name + '"');
            return tracks.filter(t => t.artists.some(a => a.id === value)).map(t => song(t)).filter(Boolean);
        }
        const album = kind === "album" ? await get("albums/" + value) : null;
        let page = album ? album.tracks : await get("playlists/" + value + "/items?limit=50", [404]);
        if (!page) page = await get("playlists/" + value + "/tracks?limit=50");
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
        scannedId, camera,
        reducedMotion: () => matchMedia("(prefers-reduced-motion: reduce)").matches,
        request(token, operation, kind, value, name, done) {
            const result = operation === "library" ? library(value) :
                operation === "artwork" ? artwork(value) : catalog(token, operation, kind, value, name);
            result.then(data => done(JSON.stringify(data), ""), error => {
                reportException("browser." + operation, error);
                done("", error.message || "Try again.");
            });
        }
    };
})();
