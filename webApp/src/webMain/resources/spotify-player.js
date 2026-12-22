// Adapt the browser-only Web Playback SDK for both Kotlin/JS and Kotlin/Wasm.
(() => {
    const deviceIdKey = "musicparty.spotify.browserDeviceId";
    let browserDeviceId;
    let sdkPromise;

    window.musicPartySpotifyBrowserDeviceId = () => {
        if (browserDeviceId) return browserDeviceId;

        try {
            browserDeviceId = localStorage.getItem(deviceIdKey);
            if (browserDeviceId) return browserDeviceId;
        } catch {
            // Blocked storage still allows an ID for this page.
        }

        browserDeviceId = crypto.randomUUID();
        try {
            localStorage.setItem(deviceIdKey, browserDeviceId);
        } catch {
            // Keep the in-memory ID for reconnects on this page.
        }
        return browserDeviceId;
    };

    function loadSdk() {
        if (window.Spotify?.Player) return Promise.resolve();
        if (sdkPromise) return sdkPromise;

        sdkPromise = new Promise((resolve, reject) => {
            const script = document.createElement("script");
            const timer = setTimeout(() => fail(), 12000);

            function fail() {
                clearTimeout(timer);
                delete window.onSpotifyWebPlaybackSDKReady;
                script.remove();
                reject(new Error("Could not load the Spotify player."));
            }

            window.onSpotifyWebPlaybackSDKReady = () => {
                clearTimeout(timer);
                delete window.onSpotifyWebPlaybackSDKReady;
                resolve();
            };
            script.src = "https://sdk.scdn.co/spotify-player.js";
            script.onerror = fail;
            document.head.append(script);
        }).catch(error => {
            sdkPromise = null;
            throw error;
        });
        return sdkPromise;
    }

    window.MusicPartySpotifyPlayer = class {
        constructor(name, requestToken, onStatus, onTrack) {
            this.onStatus = onStatus;
            this.closed = false;
            loadSdk().then(async () => {
                if (this.closed) return;
                const player = this.player = new Spotify.Player({
                    name,
                    getOAuthToken: requestToken,
                });

                player.addListener("ready", ({ device_id }) => onStatus("ready", device_id));
                player.addListener("not_ready", () => {
                    onStatus("player_unavailable", "The Spotify player went offline. Try again.");
                });
                player.addListener("initialization_error", () => {
                    onStatus("player_unavailable", "This browser could not initialize Spotify audio.");
                });
                player.addListener("authentication_error", () => {
                    onStatus("player_unavailable", "Spotify rejected the player session. Disconnect and connect again.");
                });
                player.addListener("account_error", () => {
                    onStatus("player_unavailable", "In-browser playback requires Spotify Premium.");
                });
                player.addListener("playback_error", () => {
                    onStatus("playback_error", "Spotify could not play this track in the browser.");
                });
                player.addListener("autoplay_failed", () => onStatus("autoplay_failed", ""));
                let generation = 0;
                let activeUri;
                const report = state => {
                    if (this.closed) return;
                    const track = state?.track_window?.current_track;
                    if (track) {
                        const artists = track.artists.map(artist => artist.name).join(", ");
                        const uri = track.linked_from?.uri || track.uri;
                        if (activeUri && activeUri !== uri) onTrack(activeUri, "", true, -1);
                        activeUri = uri;
                        onTrack(uri, artists ? `${track.name} · ${artists}` : track.name,
                            Boolean(state.paused || state.loading), state.loading ? -1 : Math.round(state.position));
                    } else if (activeUri) {
                        onTrack(activeUri, "", true, -1);
                        activeUri = null;
                    }
                };
                player.addListener("player_state_changed", state => {
                    generation++;
                    report(state);
                });
                // SDK events alone are sporadic. Sample the device clock, discarding stale responses.
                this.timer = setInterval(async () => {
                    if (!activeUri) return;
                    const version = ++generation;
                    const state = await player.getCurrentState().catch(() => null);
                    if (version === generation) report(state);
                }, 250);

                if (!await player.connect() && !this.closed) {
                    onStatus("player_unavailable", "Spotify could not connect the browser player. Try again.");
                }
            }).catch(error => {
                if (!this.closed) onStatus("player_unavailable", error.message);
            });
        }

        activate() {
            this.player?.activateElement().catch(() => this.onStatus("autoplay_failed", ""));
        }

        pause() {
            this.player?.pause().catch(() => this.onStatus("playback_error", "Could not pause Spotify playback."));
        }

        resume() {
            this.player?.resume().catch(() => this.onStatus("playback_error", "Could not resume Spotify playback."));
        }

        disconnect() {
            this.closed = true;
            clearInterval(this.timer);
            this.player?.disconnect();
            this.player = null;
        }
    };
})();
