# Music Party · After Hours

Open [the interactive prototype](index.html) directly in a browser. The tabs jump to individual screens for review. Omit them from the application.

## Selected design

Use [Party Pulse](../webApp/src/webMain/resources/icon.svg) for the PWA icon. Export the full square SVG at 192 and 512 pixels to the corresponding PNGs in `webApp/src/webMain/resources`. Leave corner rounding to the launcher.

Use After Hours (option B) for every screen. Keep the dark navy surface (#0E1020), violet glow, lavender actions (#B4A1FF), off-white text (#F7F7FF) and rounded tiles. The orbiting bingo ball and large violet Bingo mode tile anchor the menu. Place the scanner and playlist builder side by side below it. Use the same orbit illustration for sign-in and game completion.

During guessing, tint the question and circular progress ring with the selected colour. Use coral (#FF856D), yellow (#FFDC56), green (#80E4AD), blue (#7FCAFF) and violet (#C0A3FF). Display the colour name alongside the prompt.

## Product behaviour

### Provider and home

1. On a fresh visit show available providers. Start with Spotify and explain the Premium requirement before login. Reuse the web app’s existing authentication flow.
2. On return show the active provider and account name. Continue opens the menu. Log out stops playback and clears the session while keeping local playlists. An expired session should preserve the pending track or playlist draft through reconnect.
3. Offer Scan QR code, Build a playlist and Bingo mode. The account button reopens the provider screen.

### Scan and play

Request the camera when Scan opens. Show a framed viewfinder. Accept a Music Party track link matching `/play/spotify/{trackId}` or a recognised Spotify track link. Parse the track identifier and resolve through the provider. Never navigate to an arbitrary scanned URL. Ignore further detections during lookup. Release the camera on success or exit.

Open the normal player with artwork, song, artist, elapsed time, play/pause and Scan another. Use the existing direct playback route. If autoplay is blocked, offer Play. On permission denial offer paste-link entry. On an unsupported code or unavailable track keep the scanner open with a retry message.

### Build a playlist

Give the draft a name and search by song, album, artist or playlist. Show artwork, title, artist or track count and an add control. A song adds one track. Expand albums and playlists into playable tracks. For artists, propose a reviewable selection of top tracks. Show the count before bulk addition and allow removal of individual tracks. Deduplicate by provider and track ID.

Save a nonempty selection with a trimmed, unique name to IndexedDB. Store a stable playlist ID, display name, timestamps and ordered track references. Cache track title, credited artist IDs and names, original release year if known, artwork URL and duration. Keep credentials and audio out of the playlist database. Confirm success after the transaction commits. On failure retain the draft and offer retry. Browser data is local to this site and browser profile.

### Bingo

1. Pick a saved playlist. With no playlists, offer Build a playlist. Exclude unavailable tracks. Warn before starting if the artist mix prevents using all songs.
2. Group by primary artist ID. Randomise the songs within each group. Take from the largest remaining group different from the last artist, breaking ties randomly. Use each track once. When only the previous artist remains, end the game and explain why. A single-artist playlist yields one round.
3. Choose one of five colours and one eligible category independently. From round two, exclude both the last colour and the last category. Omit date questions for unknown years. Compute both outcomes before starting the animation.
4. Spin two concentric rings together, settling in about 2.3 seconds under a fixed pointer. Label the outcome in text. Reduced motion shows the outcome immediately. Play round starts audio and the countdown once playback is confirmed.
5. Show the round number, colour, question, 30-second clock, pause/resume and Reveal answer. Hide all identifying metadata including artwork and accessible labels during guessing. Pause both audio and the clock on interruption. Use elapsed playback time to avoid drift.
6. Stop the excerpt and reveal at zero or on early reveal. Show the answer first, then artwork, title, artist and year. Keep it visible until Next round or End game. The last round offers Finish game and a replay option.

| Prompt | Reveal and judging |
| --- | --- |
| Who sings it? | Show the performing artist credits. Accept the primary artist. |
| Which year? | Show the release year and inclusive ±3 range. For 2011 accept 2008–2014. |
| Which century? | Use calendar centuries. 2000 is the 20th century and 2001 is the 21st. |
| Name the song | Show the track title. |

The host judges guesses verbally. No automatic scoring or player registration is assumed.

## Prototype scope and checks

The prototype uses illustrative artwork, a small fixed catalogue, simulated Spotify login and QR recognition, and silent timers. It does not change the Kotlin application. Artist selection adds all matching sample songs. Selecting an already checked group removes those tracks. Saved lists use a separate MusicPartyAfterHoursDemo database with sample track indices. Where storage is blocked, the current page keeps the lists in memory.

- Try Connect → Log in → Continue → Scan QR code → Simulate scan. Check pause, resume and Scan another.
- In Build, add a song and its album. Check that the song counts once. Save and select the new list in Bingo. Reload to check persistence on a browser origin with IndexedDB enabled.
- Play several rounds. Check that adjacent artists, colours and categories differ. Pause midway and check that time holds. Try early reveal and timeout.
- Build a list with only ABBA tracks. The game should finish after one round and explain the remaining tracks.
