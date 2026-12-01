# Local and Tablet Validation

## Build artifact

- Build and JUnit tests: `:app:testDebugUnitTest assembleDebug` — passed.
- Detector JavaScript tests: `node --test app/src/test/js/detect_stickers.test.cjs` — 4 passed, 0 failed.
- Variant: Debug, `applicationId=com.thenicebott.tiktokstickers`, `versionName=1.0`, `versionCode=1`.
- APK: `app/build/outputs/apk/debug/app-debug.apk`.
- SHA-256 (final build with the UI/UX redesign): `d384d55324be01c5b3bb73333940a2ed49e170d31fa3696aca3b5cdac8a75006`.
- Debug certificate SHA-256: `bdb4fbd41a93a4828429b839e8869570704b38f3a42c7744a3eca2771430c294`.
- The installed app's signature was compared with the new APK and matched. The update was applied with `adb install -r`; no data was erased.
- The guided Library and package flow was added after the tablet pass. The current version was rebuilt and passed the JUnit and JavaScript tests again.

## Tablet and session

- Device: Xiaomi `21051182G` / `nabu_global`, Android 13 (API 33).
- Android System WebView: `157.0.8103.50`.
- The effective User-Agent was Windows 10 / Chrome 120 before and after the updates. The loaded page was `/messages`.
- The TikTok session remained available after `adb install -r` and after stopping and relaunching the app.
- Incoming messages in the agreed test chat remained visible after opening on the current build.

## Verified flows

- The chat list and message history use internal DOM scrollers. Tablet gestures changed their positions; history moved from `scrollTop=2720` to `3409`, and the list from `0` to `542`.
- A visible thumbnail was found and downloaded in Results; it no longer appears black.
- Nine stickers accumulated in the test chat: five static and four animated. All nine appeared with thumbnails in the Library.
- Saving the set of nine a second time returned `0 new, 9 duplicates, 0 errors`. After the last update and restart, the Library still contained all nine, and another save returned `0 new, 1 duplicate, 0 errors`.
- No conversation outside the agreed test chat was opened. Rows outside the first viewport were reached by scrolling the list, but no other conversation was opened.
- Comments on a separate post remain unverified: when searching for a public test video, TikTok presented a CAPTCHA. It was not solved or bypassed. The native button was used to return to `/messages`, and the session remained available.

## Scope and limitations

Each scan processes at most 300 visible candidates. To find older stickers, the user must scroll through the history and scan again. Sticker capture from comments was not verified. No messages, stickers, or reactions were sent.
