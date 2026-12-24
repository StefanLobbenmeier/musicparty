const test = require("node:test");
const assert = require("node:assert/strict");
const vm = require("node:vm");
const fs = require("node:fs");
const path = require("node:path");

test("the browser player stays loaded through failures and re-registers on the same SDK instance", async () => {
    const instances = [];
    const events = [];
    const timers = new Map();
    const flush = () => new Promise(resolve => setImmediate(resolve));
    let timerId = 0;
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

    const player = new window.MusicPartySpotifyPlayer("Music Party", () => {}, event => events.push(event), () => {}, () => {});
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
