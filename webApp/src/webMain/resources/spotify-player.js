// Adapt the browser-only Web Playback SDK for both Kotlin/JS and Kotlin/Wasm.
(() => {
    // The Sentry entry replaces this in production before the Kotlin app starts.
    window.MusicPartyTelemetry ??= { capture() {}, breadcrumb() {} };
    const deviceIdKey = "musicparty.spotify.browserDeviceId";
    let browserDeviceId;
    let sdkPromise;

    window.musicPartySpotifyBrowserDeviceId = () => {
        if (browserDeviceId) return browserDeviceId;

        try {
            browserDeviceId = localStorage.getItem(deviceIdKey);
            if (browserDeviceId) return browserDeviceId;
        } catch (error) {
            window.MusicPartyTelemetry.capture("spotify.sdk.read_device_id", error.name, error.stack || "", 0, "browser", "");
        }

        browserDeviceId = crypto.randomUUID();
        try {
            localStorage.setItem(deviceIdKey, browserDeviceId);
        } catch (error) {
            window.MusicPartyTelemetry.capture("spotify.sdk.write_device_id", error.name, error.stack || "", 0, "browser", "");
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
        constructor(name, requestToken, onStatus, onError, onTrack) {
            this.onStatus = onStatus;
            this.closed = false;
            this.reportError = (operation, error = new Error()) => {
                if (!this.closed) onError(operation, error?.name || "Error", error?.stack || "");
            };
            let phase = "load_sdk";
            loadSdk().then(async () => {
                if (this.closed) return;
                phase = "connect";
                const player = this.player = new Spotify.Player({
                    name,
                    getOAuthToken: requestToken,
                });

                player.addListener("ready", ({ device_id }) => onStatus("ready", device_id));
                const failures = {
                    not_ready: "The Spotify player went offline. Try again.",
                    initialization_error: "This browser could not initialize Spotify audio.",
                    authentication_error: "Spotify rejected the player session. Disconnect and connect again.",
                    account_error: "In-browser playback requires Spotify Premium.",
                    playback_error: "Spotify could not play this track in the browser.",
                };
                for (const [event, message] of Object.entries(failures)) {
                    player.addListener(event, () => {
                        this.reportError(event);
                        onStatus(event === "playback_error" ? event : "player_unavailable", message);
                    });
                }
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
                let stateReadFailed = false;
                this.timer = setInterval(async () => {
                    if (!activeUri) return;
                    const version = ++generation;
                    let state = null;
                    try {
                        state = await player.getCurrentState();
                        stateReadFailed = false;
                    } catch (error) {
                        if (!stateReadFailed) this.reportError("get_current_state", error);
                        stateReadFailed = true;
                    }
                    if (version === generation) report(state);
                }, 250);

                if (!await player.connect() && !this.closed) {
                    this.reportError("connect_returned_false");
                    onStatus("player_unavailable", "Spotify could not connect the browser player. Try again.");
                }
            }).catch(error => {
                this.reportError(phase, error);
                if (!this.closed) onStatus("player_unavailable", error?.message || "Could not connect the Spotify player.");
            });
        }

        activate() {
            this.player?.activateElement().catch(error => {
                this.reportError("activate_element", error);
                this.onStatus("autoplay_failed", "");
            });
        }

        pause() {
            this.player?.pause().catch(error => {
                this.reportError("pause", error);
                this.onStatus("playback_error", "Could not pause Spotify playback.");
            });
        }

        resume() {
            this.player?.resume().catch(error => {
                this.reportError("resume", error);
                this.onStatus("playback_error", "Could not resume Spotify playback.");
            });
        }

        disconnect() {
            this.closed = true;
            clearInterval(this.timer);
            this.player?.disconnect();
            this.player = null;
        }
    };
})();
