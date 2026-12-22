if (config.mode === "production") {
    const productionConfig = config;
    config = ({ sentryEntry }) => {
        // Install the browser error handlers before Kotlin starts.
        productionConfig.entry.main.unshift(sentryEntry);
        productionConfig.resolve.alias = {
            ...productionConfig.resolve.alias,
            "@sentry/browser": require("node:path").dirname(require.resolve("@sentry/browser/package.json")),
        };
        return productionConfig;
    };
}
