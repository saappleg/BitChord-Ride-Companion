# Changelog

## 1.12.3 — More relevant personalized music

- Smart Shuffle prioritizes the current listening session and selected playlist, uses multiple distinct artist radios, avoids duplicate recordings, and respects exclusions, dislikes and recent skips.
- Made For You mixes use recent listening, play counts, listening time and known favorites instead of uniformly random radio results. Discovery is weekly and excludes known recordings; artist and genre mixes use related candidates with artist spacing.
- Personalized Top Picks stations no longer fall back to already-heard tracks when discovery results are scarce. Explicitly authored playlists and their queue order are unchanged.
- Recommendations operate on track metadata; Car Jam and Remote Jam protocols are unchanged.

## 1.11.9 — Ride Companion search selection

- Fixes passenger Play and Add to queue by indexing tracks and collections returned from BitChord search.
- Keeps collection browsing and queue additions limited to tracks returned by an opened search collection.

## 1.11.1 — Upstream sync, connection eviction fix, and sync workflow hardening

- Synced upstream BitChord through commit `7fea3d1` (`v1.11.1`) while preserving the Ride Companion Media3 passenger bridge and fork-only signed release feed.
- Fixed `NetworkOnMainThreadException` when adding, updating, deleting, or proxying addon sources by guarding `Http.evictConnections()`, moving source/proxy saves to `Dispatchers.IO`, and synchronizing `SourceRegistry`.
- Replaced brittle regex matching in `.github/workflows/sync-upstream.yml` with a Kotlin-aware sync script (`.github/scripts/sync_upstream.py`), post-merge update-feed validation, and regression tests.

## 1.11 — Upstream sync and passenger bridge

- Synced upstream BitChord through commit `2e7d9d3` while preserving the Ride Companion Media3 passenger bridge.
- Keeps passenger search, result browsing, playback, queue-add, skip controls, and read-only timed lyrics; driver library and queue data remain private.
- Updates the fork-only release feed and automated upstream sync so tested app and TV builds are required before source and a release tag are pushed.
- Upstream's web client now lives in [BitChord-PC](https://github.com/TeamBitChord/BitChord-PC); this fork's signed release publishes phone and Wear OS APKs.

## 1.10.5 — Ride Companion synced lyrics

- Exposes a bounded, read-only snapshot of BitChord's currently loaded synced lyrics to the authorized Ride Companion app, including word and syllable timestamps.
- Keeps driver library and queue commands private and rejects lyric requests for a track that is no longer current.

## 1.10.4 — Passenger song queue

- Lets Ride Companion append a song from the current search or search collection to the user queue while leaving other queue operations private.
- Exposes standard next and previous media commands alongside strict adjacent-track skips for Ride Companion.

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
