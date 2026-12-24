const test = require("node:test");
const assert = require("node:assert/strict");
const vm = require("node:vm");
const fs = require("node:fs");
const path = require("node:path");

const flush = () => new Promise(resolve => setImmediate(resolve));

function loadPlayer(Player) {
    const timers = new Map();
    let timerId = 0;
    const Spotify = { Player };
    const window = { Spotify };
    vm.runInNewContext(fs.readFileSync(path.join(__dirname, "../../webMain/resources/spotify-player.js"), "utf8"), {
        window, Spotify,
        setInterval: () => 1,
        clearInterval() {},
        setTimeout: callback => {
            const id = ++timerId;
            timers.set(id, () => {
                timers.delete(id);
                callback();
            });
            return id;
        },
        clearTimeout: id => timers.delete(id),
    });
    return { BrowserPlayer: window.MusicPartySpotifyPlayer, timers };
}

test("the browser player stays loaded through failures and re-registers on the same SDK instance", async () => {
    const instances = [];
    const events = [];
    class Player {
        listeners = {};
        connects = 0;
        disconnects = 0;

        constructor() { instances.push(this); }
        addListener(event, callback) { this.listeners[event] = callback; }
        async connect() {
            this.connects++;
            this.listeners.ready({ device_id: "browser" });
            return true;
        }
        async pause() { throw new Error("Pause failed"); }
        disconnect() {
            this.disconnects++;
            this.listeners.not_ready();
        }
    }

    const { BrowserPlayer, timers } = loadPlayer(Player);
    const player = new BrowserPlayer("Music Party", () => {}, event => events.push(event), () => {}, () => {});
    await flush();
    const [sdkPlayer] = instances;
    assert.deepEqual(events, ["ready"]);
    await player.connect();
    assert.equal(sdkPlayer.connects, 1);

    await new Promise(resolve => player.pause(resolve));
    assert.deepEqual(events, ["ready"]);
    assert.equal(sdkPlayer.disconnects, 0);

    await player.pause();
    assert.equal(events.at(-1), "pause_error");

    sdkPlayer.listeners.not_ready();
    assert.equal(timers.size, 1);
    timers.values().next().value();
    await flush();
    assert.deepEqual(events, ["ready", "pause_error", "player_unavailable", "ready"]);
    assert.equal(instances.length, 1);
    assert.equal(sdkPlayer.connects, 2);
    assert.equal(sdkPlayer.disconnects, 0);

    sdkPlayer.listeners.playback_error({ message: "NotAllowedError: playback requires a user gesture" });
    assert.equal(events.at(-1), "autoplay_failed");
    sdkPlayer.listeners.playback_error({ message: "Could not play this track" });
    assert.equal(events.at(-1), "playback_error");

    await player.reconnect();
    assert.deepEqual(events.slice(-3), ["autoplay_failed", "playback_error", "ready"]);
    assert.equal(instances.length, 1);
    assert.equal(sdkPlayer.connects, 3);
    assert.equal(sdkPlayer.disconnects, 1);
    assert.equal(timers.size, 0);

    sdkPlayer.listeners.not_ready();
    player.disconnect();
    assert.equal(timers.size, 0);
    assert.equal(sdkPlayer.disconnects, 2);
    sdkPlayer.listeners.ready({ device_id: "browser" });
    assert.equal(events.at(-1), "player_unavailable");
});

test("startup authentication retries once with a refreshed token before reporting failure", async () => {
    for (const acceptRefreshedToken of [true, false]) {
        const events = [];
        const refreshRequests = [];
        class Player {
            listeners = {};

            constructor({ getOAuthToken }) { this.getOAuthToken = getOAuthToken; }
            addListener(event, callback) { this.listeners[event] = callback; }
            async connect() {
                const token = await new Promise(resolve => this.getOAuthToken(resolve));
                if (token === "refreshed" && acceptRefreshedToken) {
                    this.listeners.ready({ device_id: "browser" });
                    return true;
                }
                this.listeners.authentication_error();
                this.listeners.not_ready();
                return false;
            }
            disconnect() { this.listeners.not_ready(); }
        }

        const { BrowserPlayer, timers } = loadPlayer(Player);
        const player = new BrowserPlayer("Music Party", (refresh, send) => {
            refreshRequests.push(refresh);
            send(refresh ? "refreshed" : "restored");
        }, event => events.push(event), () => {}, () => {});

        await player.connect();
        assert.deepEqual(events, ["player_reconnecting"]);
        assert.deepEqual(refreshRequests, [false]);
        assert.equal(timers.size, 1);
        timers.values().next().value();
        await flush();
        assert.deepEqual(refreshRequests, [false, true]);
        assert.deepEqual(events, ["player_reconnecting", acceptRefreshedToken ? "ready" : "player_unavailable"]);
        assert.equal(timers.size, 0);
        player.disconnect();
    }
});
