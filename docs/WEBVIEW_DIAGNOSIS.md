# WebView and Sticker Scanner Diagnosis

## Messaging behavior

The importer needs TikTok's desktop messaging site inside its WebView. The original implementation explicitly set a desktop User-Agent before loading `/messages`; a later version lost that setting, so viewport options alone could not reliably restore the desktop experience. The app now sets the desktop User-Agent before page restoration or navigation and provides a native way back to Messages.

The conversation page contains separate scrollable regions for the chat list and message history. Both were confirmed to scroll on-device. A DOM reflow was tried to widen the conversation panel, but incoming messages disappeared after the conversation initially rendered. That reflow is no longer invoked: the app keeps TikTok's native DM geometry and avoids rewriting message containers. The agreed test conversation remained visible after opening on the current build. Future layout changes should verify message rendering as well as column width and scrolling.

## Sticker detection and URL validation

The JavaScript detector found sticker candidates, including images marked with `alt="sticker"`, but Kotlin rejected them because an observed TikTok sticker CDN host was missing from duplicated allowlists. URL validation is now centralized in a Kotlin policy shared by the importer and Results thumbnail loader. It accepts the specifically observed host and the existing approved suffixes; it does not allow the entire parent CDN domain. The thumbnail loader applies the same policy to the initial URL and redirects.

The detector keeps its sticker-specific selectors and exclusions rather than accepting arbitrary images. On-device checks confirmed capture of both static and animated stickers, correct Results thumbnails, and duplicate detection on rescans. The original downloader's WebP handling was retained because the observed sticker assets were successfully downloaded and stored in that format.

## Limits and privacy

Each scan examines up to 300 sticker candidates already visible in the DOM. To reach older messages, the user must scroll the conversation and scan again; the app does not traverse unrendered history automatically.

Sticker capture from TikTok comments remains unverified. No credentials, cookies, signed URLs, contact names, or message contents are included in diagnostics or this document. Testing was limited to the agreed conversation; no messages, stickers, or reactions were sent.
