import { addBreadcrumb, browserTracingIntegration, captureException, init } from "@sentry/browser";

function spotifyEndpoint(value) {
    if (typeof value !== "string" || !/^https:\/\/(?:api|accounts)\.spotify\.com\//.test(value)) return undefined;
    const url = new URL(value);
    if (url.origin === "https://accounts.spotify.com") return "Spotify Accounts";
    const path = url.pathname;
    if (/^\/v1\/me\/player(?:\/(?:play|pause|devices))?$/.test(path) || path === "/v1/search") return path;
    if (path === "/v1/me") return path;
    const catalog = /^\/v1\/(tracks|artists|albums|playlists)\//.exec(path);
    return catalog ? `/v1/${catalog[1]}/:id` : "Spotify Web API";
}

init({
    dsn: "https://1dcb04dd9a8d7056d6d5774c57c76a86@o1093547.ingest.us.sentry.io/4512645531238400",
    environment: "production",
    maxBreadcrumbs: 20,
    beforeBreadcrumb: breadcrumb => breadcrumb.category === "musicparty.spotify" ? breadcrumb : null,
    tracesSampleRate: 0.1,
    tracePropagationTargets: [],
    integrations: [browserTracingIntegration({
        instrumentPageLoad: false,
        instrumentNavigation: false,
        instrumentBfcacheRestore: false,
        enableHTTPTimings: false,
        shouldCreateSpanForRequest: url => spotifyEndpoint(url) !== undefined,
    })],
    beforeSendSpan(span) {
        const attrs = span.attributes;
        if (attrs["sentry.origin"] !== "auto.http.browser") return span;
        // Keep only a fixed endpoint name and the HTTP result. Spotify URLs carry
        // search terms, device IDs and track IDs, sometimes in the path itself.
        const method = attrs["http.request.method"];
        const endpoint = spotifyEndpoint(attrs["url.full"]) ?? "Spotify";
        span.name = `${method} ${endpoint}`;
        span.attributes = {
            "sentry.origin": attrs["sentry.origin"],
            "sentry.op": attrs["sentry.op"],
            "sentry.kind": attrs["sentry.kind"],
            "sentry.sample_rate": attrs["sentry.sample_rate"],
            "http.request.method": method,
            "http.response.status_code": attrs["http.response.status_code"],
            "server.address": attrs["server.address"],
        };
        return span;
    },
    dataCollection: {
        userInfo: false,
        cookies: false,
        httpHeaders: false,
        httpBodies: [],
        urlQueryParams: false,
    },
    beforeSend(event) {
        // Spotify returns OAuth credentials in the callback URL before the app clears it.
        if (event.request?.url) {
            event.request.url = event.request.url.split(/[?#]/, 1)[0].replace(/\/play\/spotify\/[^/]+\/?$/, "/play/spotify/:track");
        }
        return event;
    },
});

function exceptionWithFrames(operation, type, stack) {
    const error = new Error(operation);
    error.name = /^[\w.$]{1,100}$/.test(type) ? type : "Error";
    // Exceptions can include response bodies or credentials. Keep the type and source frames.
    const frames = stack.split("\n").filter(line =>
        /^\s*at\s+.+(?::\d+|0x[\da-f]+)\)?\s*$/i.test(line) ||
        /^[\w.$<>\[\] /]*@(?:https?:\/\/[^\s]+:\d+|\[wasm code\])\s*$/.test(line));
    if (frames.length) error.stack = `${error.name}: ${error.message}\n${frames.join("\n")}`;
    return error;
}

globalThis.MusicPartyTelemetry = {
    capture(operation, type, stack, status, output, mode, spotifyReason, spotifyMessage) {
        const error = exceptionWithFrames(operation, type, stack);
        const tags = { operation };
        if (status) tags["spotify.http_status"] = String(status);
        if (spotifyReason) tags["spotify.reason"] = spotifyReason;
        if (spotifyMessage) tags["spotify.message"] = spotifyMessage;
        if (output) tags["playback.output"] = output;
        if (mode) tags["playback.mode"] = mode;
        captureException(error, { tags, fingerprint: [operation, error.name, String(status || "")] });
    },
    captureMusicBrainz(type, stack, diagnostics) {
        const operation = "browser.musicbrainz";
        const error = exceptionWithFrames(operation, type, stack);
        const { endpoint, stage, http_status, batch_size, page_limit } = diagnostics;
        const tags = {
            operation,
            "musicbrainz.endpoint": endpoint,
            "musicbrainz.stage": stage,
            "musicbrainz.batch_size": String(batch_size),
        };
        if (http_status) tags["musicbrainz.http_status"] = String(http_status);
        if (page_limit) tags["musicbrainz.page_limit"] = String(page_limit);
        captureException(error, {
            tags,
            contexts: { musicbrainz: diagnostics },
            fingerprint: [operation, endpoint, stage, error.name, String(http_status || "")],
        });
    },
    breadcrumb(message, output, mode) {
        addBreadcrumb({ category: "musicparty.spotify", message, data: { output, mode } });
    },
};
