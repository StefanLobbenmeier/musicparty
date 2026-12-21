// Ship the UMD decoder locally for both JS and Wasm, without a CDN or a worker URL.
config.plugins.push({
    apply(compiler) {
        compiler.hooks.thisCompilation.tap("QrDecoder", compilation => {
            compilation.hooks.processAssets.tap("QrDecoder", () => {
                const emit = (file, module) => {
                    const source = require("fs").readFileSync(require.resolve(module));
                    compilation.emitAsset(file, new compiler.webpack.sources.RawSource(source));
                };
                emit("jsQR.js", "jsqr");
                emit("jsQR.LICENSE.txt", "jsqr/LICENSE");
            });
        });
    }
});
