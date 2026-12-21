This is a Kotlin Multiplatform project targeting Web.

* [/shared](./shared/src) is for code that will be shared across your Compose Multiplatform applications.
  It contains several subfolders:
    - [commonMain](./shared/src/commonMain/kotlin) is for code that’s common for all targets.
    - Other folders are for Kotlin code that will be compiled for only the platform indicated in the folder name.
      For example, if you want to use Apple’s CoreCrypto for the iOS part of your Kotlin app,
      the [iosMain](./shared/src/iosMain/kotlin) folder would be the right place for such calls.
      Similarly, if you want to edit the Desktop (JVM) specific part, the [jvmMain](./shared/src/jvmMain/kotlin)
      folder is the appropriate location.

### Run the web app

Run `./gradlew :webApp:wasmJsBrowserDevelopmentRun`, then open `http://127.0.0.1:8080/`. The Kotlin/JS build
also works with `./gradlew :webApp:jsBrowserDevelopmentRun`. Use the loopback IP shown here since Spotify requires
a loopback IP literal for local HTTP redirects.

### Connect Spotify

1. In the [Spotify Developer Dashboard](https://developer.spotify.com/dashboard), open the Spotify app configured in
   Music Party. Enable **Web API** and **Web Playback SDK**, and register `http://127.0.0.1:8080/` as a redirect URI. For a hosted copy,
   also register its exact HTTPS root URL, including the trailing slash.
2. Make sure your Spotify Premium account can access the developer app. Add the account under **User Management**
   if the app requires an allowlist and the account does not own it.
3. Click **Connect Spotify**. Music Party uses its built-in Client ID and Spotify's authorization code flow with PKCE.
   The login session stays in the tab.
4. Choose **Play a random song** or **Play example**. You can also open a playback URL directly, for example
   [the example track](http://127.0.0.1:8080/play/spotify/3Fcfwhm8oRrBvBZ8KGhtea). After login, the app returns to
   the requested track. If the browser blocks autoplay, click **Play**.

On a static host, serve the app's `index.html` for direct requests under `/play/`. The GitHub Pages workflow
includes a `404.html` copy of the app shell for these links.

### Running tests

Use the run button in your IDE's editor gutter, or run tests using Gradle tasks:

- Web tests:
    - Wasm target: `./gradlew :shared:wasmJsTest`
    - JS target: `./gradlew :shared:jsTest`

---

Learn more about [Kotlin Multiplatform](https://www.jetbrains.com/help/kotlin-multiplatform-dev/get-started.html),
[Compose Multiplatform](https://kotlinlang.org/compose-multiplatform/),
[Kotlin/Wasm](https://kotl.in/wasm/)…

We would appreciate your feedback on Compose/Web and Kotlin/Wasm in the public Slack
channel [#compose-web](https://slack-chats.kotlinlang.org/c/compose-web).
If you face any issues, please report them on [YouTrack](https://youtrack.jetbrains.com/newIssue?project=CMP).
