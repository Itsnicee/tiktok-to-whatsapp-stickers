# WebView Diagnosis: Messaging and Sticker Scanning

## On-device findings

Testing was performed on a Xiaomi 21051182G tablet (`nabu_global`) running Android 13 / API 33 and Android System WebView `157.0.8103.50`. The measured WebView viewport was 800 by 1038 CSS pixels at DPR 2. After the app was updated and restarted, it returned to `/messages` with the Windows / Chrome 120 User-Agent required by the project; signing in again was not necessary. Only the agreed test chat was used.

Before the panel adjustment, the navigation rail measured 72 px, the chat list column 320 px, and the conversation area 408 px. TikTok has two internal scrollers: the list measured `scrollHeight=1524/clientHeight=982`, and the history reached `scrollHeight=5032/clientHeight=896`. Gestures on the list changed `scrollTop` from 0 to 542; gestures on the history changed it from 2720 to 3409. This confirms real scrolling in both containers. A row outside the first viewport was reached, but no other chat was opened, respecting the agreed test-chat boundary.

The measured chat page has two independently scrollable DOM containers, and tablet gestures confirmed that both the chat list and message history move. An experimental DOM reflow reduced the drawer to 251 px and widened the chat area, but incoming messages disappeared after the conversation initially rendered. The reflow is no longer invoked. The app keeps TikTok native DM geometry and avoids rewriting those containers. In the agreed test chat, incoming content remained visible after opening the current build. The narrow chat width may still benefit from a future adjustment that does not interfere with message rendering.

## Scanner findings and fixes

In the authorized chat, the detector found HTTPS candidates with `alt="sticker"`, a sticker class, and an available `currentSrc`, without avatar, profile, emoji, or reaction markers. The first eight candidates shared the host `p16-tiktok-dm-sticker-sign-sg.ibyteimg.com`; Kotlin's duplicated domain lists did not allow it, so those candidates were rejected as invalid URLs. The shared policy retains the five previously allowed suffixes and adds only that exact observed host. It does not allow all of `ibyteimg.com`.

The first visible scan found eight candidates; scrolling through the same chat revealed one more. Nine stickers were downloaded and saved: five static and four animated. The library displayed all nine local thumbnails. After scanning and saving again, the result was `0 new, 9 duplicates, 0 errors`. In the latest installed build, Results also displayed the remote thumbnail correctly, and a subsequent save returned `0 new, 1 duplicate, 0 errors`.

The Results thumbnail loader had a separate CDN list that did not include the measured host and used a different HTTP profile. It now reuses the same Kotlin policy for the initial URL and redirects, retains its byte/dimension/pixel/concurrency limits, and uses the same desktop User-Agent. The original-file downloader used a mobile User-Agent and required WebP; these were left unchanged because all nine real downloads were successfully saved as WebP. Comments were not excluded indiscriminately: the real images marked as stickers did not match those exclusions.

The detector remains limited to 300 candidates per scan and to marked images visible in the DOM. Finding older content requires manual scrolling; it does not traverse messages that have not been rendered.

## Session, data, and comments

The app was already installed during the final updates. Each build was applied with `adb install -r`, using the same `applicationId`, `versionCode=1`, and debug signing certificate SHA-256 `bdb4fbd41a93a4828429b839e8869570704b38f3a42c7744a3eca2771430c294`. No `uninstall`, `pm clear`, cookie clearing, or data removal was performed. After stopping and relaunching the app, `/messages` remained signed in and the Library retained all nine stickers and their images.

Comments could not be validated. When searching for a public test post, TikTok presented a CAPTCHA before showing a result; it was not interacted with or bypassed. The native **Messages** button was used to return to `/messages`, preserving the User-Agent and session. The agreed test chat also has no comments panel. This does not establish that TikTok's web comments are unsupported; that flow remains pending until it can be accessed without solving a challenge.

No messages, stickers, or reactions were sent; no other chats were opened; and no names, message text, signed URLs, credentials, or cookies were recorded. Temporary diagnostic screenshots were deleted after testing.
