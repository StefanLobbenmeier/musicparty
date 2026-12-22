import { init } from "@sentry/browser";

init({
    dsn: "https://1dcb04dd9a8d7056d6d5774c57c76a86@o1093547.ingest.us.sentry.io/4512645531238400",
    environment: "production",
    maxBreadcrumbs: 0,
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
            event.request.url = event.request.url.split(/[?#]/, 1)[0];
        }
        return event;
    },
});
