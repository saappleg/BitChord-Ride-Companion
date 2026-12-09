# Changelog

## 1.10.3 — Search result metadata

- Preserves album, artist, and playlist types in the Media3 search results so compatible passenger apps can filter and open the right kind of result.
- Keeps the existing search-only passenger library boundary and driver queue controls private.

## 1.10.2 — BitChord for Ride Companion

- Added a side-by-side Android package for the Ride Companion passenger tablet.
- Added a Media3 search library for Ride Companion with search-result browsing, track selection, and standard playback controls.
- Limited the passenger controller to search-returned tracks and browse results; driver libraries, saved playlists, local files, queue controls, and custom driver commands remain private.
- Added a fork-only signed APK update feed and an hourly upstream synchronization workflow that tests changes before publishing a new release; fork-owned CI stays in control of APK signing.
- Aligned the Wear OS companion package with the fork's phone package so both can pair under the same signing key.
- Merged current BitChord upstream `main` before the first fork release.
