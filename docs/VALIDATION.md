# Build and Validation

## Local build

- Build and JUnit tests: `:app:testDebugUnitTest assembleDebug` — passed.
- Detector JavaScript tests: `node --test app/src/test/js/detect_stickers.test.cjs` — 4 passed, 0 failed.
- Debug APK output: `app/build/outputs/apk/debug/app-debug.apk`.
- The guided Library-to-Package flow was added after the on-device importer checks; the current source was rebuilt and the automated tests passed again.

## On-device checks

The app was updated in place with `adb install -r`; no uninstall, app-data clearing, cookie removal, or WebView storage clearing was performed.

Manual checks covered:

- Opening TikTok Messages and returning there through the native navigation action.
- Scrolling the chat list and message history independently.
- Keeping incoming messages visible after opening the agreed test conversation.
- Finding, previewing, and saving static and animated stickers.
- Seeing saved thumbnails in the Library and confirming that rescanning did not add duplicates.
- Relaunching the app and confirming that the local Library remained available.

## Remaining verification

- Sticker capture from TikTok comments has not been verified.
- Importing a package containing both static and animated stickers into WhatsApp, Messenger, or WhatsApp Business still needs end-to-end confirmation.
- Scans cover up to 300 candidates visible in the current DOM; older content requires scrolling and another scan.
