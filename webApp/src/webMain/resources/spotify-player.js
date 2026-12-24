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
            this.name = name;
            this.requestToken = requestToken;
            this.onStatus = onStatus;
            this.onTrack = onTrack;
            this.closed = false;
            this.retryDelay = 5000;
            this.reportError = (operation, error = new Error()) => {
                if (!this.closed) onError(operation, error?.name || "Error", error?.stack || "");
            };
            this.connect();
        }

        async connect(reconnect = false) {
            if (this.closed || (this.ready && !reconnect)) return;
            if (this.connecting) {
                if (!reconnect) return this.connecting;
                await this.connecting;
            }
            if (this.closed || this.connecting || (this.ready && !reconnect)) return;
            this.connecting = this.connectPlayer(reconnect);
            try {
                await this.connecting;
            } finally {
                this.connecting = null;
            }
        }

        async connectPlayer(reconnect) {
            clearTimeout(this.retryTimer);
            let phase = "load_sdk";
            try {
                await loadSdk();
                if (this.closed) return;
                phase = "connect";
                this.player ??= this.createPlayer();
                if (reconnect || this.authenticationFailed) {
                    // Keep the SDK instance loaded while refreshing its Spotify Connect registration.
                    this.ready = false;
                    this.reconnecting = true;
                    await this.player.disconnect();
                    if (this.closed) return;
                }
                this.refreshTokenOnConnect = this.authenticationFailed;
                this.authenticationFailed = false;
                if (!await this.player.connect() && !this.closed && !this.ready && !this.authenticationFailed) {
                    this.reportError("connect_returned_false");
                    this.onStatus("player_unavailable", "Spotify could not connect the browser player. Try again.");
                    this.retryConnection();
                }
            } catch (error) {
                this.reportError(phase, error);
                if (!this.closed && !this.authenticationFailed) {
                    this.onStatus("player_unavailable", error?.message || "Could not connect the Spotify player.");
                    this.retryConnection();
                }
            } finally {
                this.reconnecting = false;
            }
        }

        reconnect() {
            return this.connect(true);
        }

        retryConnection() {
            clearTimeout(this.retryTimer);
            this.retryTimer = setTimeout(() => this.connect(), this.retryDelay);
            this.retryDelay = Math.min(this.retryDelay * 2, 60000);
        }

        createPlayer() {
            const player = new Spotify.Player({
                name: this.name,
                getOAuthToken: send => {
                    const refresh = Boolean(this.refreshTokenOnConnect);
                    this.refreshTokenOnConnect = false;
                    this.requestToken(refresh, send);
                },
            });
            const onStatus = (event, detail) => {
                if (!this.closed) this.onStatus(event, detail);
            };
            player.addListener("ready", ({ device_id }) => {
                if (this.closed || this.authenticationFailed) return;
                this.ready = true;
                this.authenticationRetried = false;
                this.retryDelay = 5000;
                clearTimeout(this.retryTimer);
                onStatus("ready", device_id);
            });
            const failures = {
                not_ready: "The Spotify player went offline. Try again.",
                initialization_error: "This browser could not initialize Spotify audio.",
                account_error: "In-browser playback requires Spotify Premium.",
                playback_error: "Spotify could not play this track in the browser.",
            };
            for (const [event, message] of Object.entries(failures)) {
                player.addListener(event, error => {
                    if (this.closed) return;
                    if ((this.reconnecting || this.authenticationFailed) && !this.ready && event === "not_ready") return;
                    if (event === "playback_error" &&
                        /\bNotAllowedError\b|user didn.t interact with the document/i.test(error?.message || "")) {
                        this.reportError("playback_autoplay_blocked");
                        onStatus("autoplay_failed", "");
                        return;
                    }
                    if (event !== "playback_error") this.ready = false;
                    if (event === "not_ready") this.retryConnection();
                    this.reportError(event);
                    onStatus(event === "playback_error" ? event : "player_unavailable", message);
                });
            }
            player.addListener("authentication_error", () => {
                if (this.closed || this.authenticationFailed) return;
                this.ready = false;
                this.authenticationFailed = true;
                clearTimeout(this.retryTimer);
                this.reportError("authentication_error");
                if (this.authenticationRetried) {
                    onStatus("player_unavailable", "Spotify rejected the player session. Disconnect and connect again.");
                    return;
                }
                this.authenticationRetried = true;
                onStatus("player_reconnecting", "");
                this.retryTimer = setTimeout(() => this.reconnect(), 0);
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
                    if (activeUri && activeUri !== uri) this.onTrack(activeUri, "", true, -1);
                    activeUri = uri;
                    this.onTrack(uri, artists ? `${track.name} · ${artists}` : track.name,
                        Boolean(state.paused || state.loading), state.loading ? -1 : Math.round(state.position));
                } else if (activeUri) {
                    this.onTrack(activeUri, "", true, -1);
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

            return player;
        }

        activate() {
            this.player?.activateElement().catch(error => {
                if (this.closed) return;
                this.reportError("activate_element", error);
                this.onStatus("autoplay_failed", "");
            });
        }

        async pause(onComplete) {
            try {
                await this.player?.pause();
            } catch (error) {
                this.reportError("pause", error);
                if (!this.closed && !onComplete) this.onStatus("pause_error", "Could not pause Spotify playback.");
            } finally {
                onComplete?.();
            }
        }

        disconnect() {
            this.closed = true;
            clearTimeout(this.retryTimer);
            clearInterval(this.timer);
            this.player?.disconnect();
            this.player = null;
        }
    };
})();
