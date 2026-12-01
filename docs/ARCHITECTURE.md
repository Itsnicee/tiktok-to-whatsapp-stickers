# Local architecture

## Importer

`MainActivity` reserves space for the toolbar, WebView, actions, and navigation. Manual scanning evaluates `detect_stickers.js` on the open page and receives candidates through the `evaluateJavascript` callback; it does not expose a native JavaScript bridge. The importer accumulates candidates with HTTPS URLs from TikTok CDN domains and preserves the current selection when new results arrive. It does not open chats or traverse message history automatically.

## Library

`StickerLibraryRepository` stores the catalog in Room and private WebP files in `filesDir/sticker-library/originals`. It imports files using temporary writes, SHA-256 hashes, and byte-level deduplication. TikTok originals and imported files are copied without recompression; WhatsApp-ready versions are generated when a package is created. Android automatic backup is disabled so web data is not included.

## Package preparation and export

`LibraryPackBuilder` reprocesses each original onto a 512 × 512 WebP canvas, validates the size limit, and uses `PackPlanner` to split selections without omitting items. Groups of one or two items remain selected as a temporary draft; WhatsApp requires at least 3 stickers per package and allows up to 30.

A package containing animation is exported as animated. For each static sticker, `WebpStillMuxer` preserves the VP8/VP8L bitstream and creates a two-frame WebP with identical images. It rejects unrecognized structures and validates the container and its frames before saving. WhatsApp acceptance and actual rendering of this container still need on-device testing.

## WhatsApp provider

`StickerContentProvider` exposes up to ten packages, validates identifiers and filenames against the stored package, requires read access, and resolves each canonical file inside the private directory. In **Packages**, users can choose which ones to expose. `PackEditorActivity` edits the name and order, preserves filenames, and increments `imageDataVersion`. Package metadata remains in atomic JSON files for compatibility with existing packages; the sticker catalog is stored separately in Room.

`SettingsActivity` shows an estimate of local storage, can clear the WebView cache without touching originals, offers to clear cookies/web data after confirmation, and creates/restores ZIP backups through the Storage Access Framework. Before applying a restore, the manager validates paths, limits, hashes, and asset types; it keeps local packages that are not in the archive and rejects restores that would exceed ten exposed packages. It also displays the Android System WebView version.

## Current limitations

- Continuous DOM observation and progressive history scanning are not implemented; users manually scan content TikTok has already loaded.
- Cover editing is still pending.
- The package list can open WhatsApp, but cannot reliably confirm whether the user completed the import.
- The WebP muxer is structurally validated in code; the actual output still needs to be decoded and imported in Messenger and WhatsApp Business.
