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
3. Choose **Log in with Spotify** and then **Continue**. Music Party uses PKCE and remembers the Spotify session
   across restarts in the same browser profile or installed app.
   Log out from the account screen. Saved playlists stay in IndexedDB for the current browser profile and origin.
4. Choose **Scan QR code** to scan a Spotify track link or a supported German Hitster card. You can also paste
   either link. Supported Hitster editions are Original, Summer Party, Guilty Pleasures, Bingo, Movies & TV
   Soundtracks, Celebration, and Rock. Hitster lookup requires Spotify API access to the edition's playlist.
   The scanner uses the locally bundled jsQR decoder. Camera access requires HTTPS or a loopback origin.
   You can also open a playback URL directly,
   for example [a track link](http://127.0.0.1:8080/play/spotify/3Fcfwhm8oRrBvBZ8KGhtea).
   After login, the app returns to the requested track. If the browser blocks autoplay, press **Play**.
5. In **Build a playlist**, search Spotify, review tracks and save the selection with a unique name. Spotify
   may limit playlist contents to lists you own or collaborate on. When artist top tracks are unavailable,
   Music Party proposes search results credited to the selected artist.
6. In **Bingo mode**, select a saved playlist. The app shuffles the tracks, checks availability in batches of up
   to 50, and looks up first release dates by ISRC in MusicBrainz. The game uses Spotify's album year when MusicBrainz
   has no date available. Tap the date on the reveal screen to see the Spotify year and open the MusicBrainz recording
   when matched. Press **Play round** after each spin. The host judges answers verbally. The countdown follows Spotify playback.

In the player or during a Bingo guess, tap the current device to choose another Spotify Connect output.
Use **Refresh devices** after opening Spotify on another device. Choose **This device** to return playback
to the browser. The selection carries over to the next track and Bingo round until you log out or reload.
Existing sessions may need to reconnect to grant access to playback state. During guessing, the Music Party
screen hides song details, but a connected speaker or display may show them.

On a static host, serve the app's `index.html` for direct requests under `/play/`. The GitHub Pages workflow
includes a `404.html` copy of the app shell for these links.

### Running tests

Use the run button in your IDE's editor gutter, or run tests using Gradle tasks:

- Web tests:
    - Wasm target: `./gradlew :shared:wasmJsTest :webApp:wasmJsTest`
    - JS target: `./gradlew :shared:jsTest :webApp:jsTest`
    - Browser service unit tests with Node.js: `node --test webApp/src/webTest/js/*.cjs`

---

Learn more about [Kotlin Multiplatform](https://www.jetbrains.com/help/kotlin-multiplatform-dev/get-started.html),
[Compose Multiplatform](https://kotlinlang.org/compose-multiplatform/),
[Kotlin/Wasm](https://kotl.in/wasm/)…

We would appreciate your feedback on Compose/Web and Kotlin/Wasm in the public Slack
channel [#compose-web](https://slack-chats.kotlinlang.org/c/compose-web).
If you face any issues, please report them on [YouTrack](https://youtrack.jetbrains.com/newIssue?project=CMP).
