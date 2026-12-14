<div align="center">

<br/>
<br/>

<img src="Logo.png" alt="BitChord app icon" width="200" />

# BitChord for Ride Companion

### Ride Companion music bridge · BitChord 1.10.5

<br/>

[![Ride Companion release](https://img.shields.io/github/v/release/saappleg/BitChord-Ride-Companion?style=for-the-badge&labelColor=0d1117)](https://github.com/saappleg/BitChord-Ride-Companion/releases)
[![GPL-3.0 license](https://img.shields.io/github/license/saappleg/BitChord-Ride-Companion?style=for-the-badge&labelColor=0d1117)](https://github.com/saappleg/BitChord-Ride-Companion/blob/main/LICENSE)

<br/>

[**Download**](#download) · [**Features**](#features) · [**Contributing**](#contributing) · [**Support**](#support) · [**Disclaimer**](#disclaimer)

<br/>

<a href="https://fmhy.net/mobile#youtube-music" target="_blank" rel="noopener noreferrer"><img src="https://cdn.jsdelivr.net/gh/JMcrafter26/badges@main/src/assets/available/fmhy/cozy.svg" alt="Featured on FMHY" height="55"/></a>
<a href="https://trendshift.io/repositories/177639?utm_source=repository-badge&amp;utm_medium=badge&amp;utm_campaign=badge-repository-177639" target="_blank" rel="noopener noreferrer"><img src="https://trendshift.io/api/badge/repositories/177639" alt="kushagrasinghx%2FBitChord | Trendshift" width="250" height="55"/></a>

</div>

> [!IMPORTANT]
> BitChord is not affiliated with, endorsed by, or connected to YouTube or Google in any way. Use it at your own discretion.

> [!NOTE]
> This is a side-by-side GPL-3.0 fork of [kushagrasinghx/BitChord](https://github.com/kushagrasinghx/BitChord), synchronized with upstream `main`. Its application ID is `com.ridecompanion.bitchord`, so it installs beside the official BitChord app without replacing its data. The exported Media3 library service authorizes only Ride Companion's exact package (`com.ridecompanion.app`) as an external passenger controller. The passenger app can search, browse returned search results, choose a track, use standard playback controls, and read a bounded snapshot of the current song's synced lyric timing for its karaoke display. It cannot browse the driver's Recents, Quick Picks, saved playlists, liked songs, downloads, local music, or queue, and cannot send BitChord-specific driver commands.

#### Fork release notes · 1.10.5 (version code 47)

- Provides Ride Companion with a read-only snapshot of BitChord's current synced lyrics, including word and syllable timestamps. Requests are limited to the exact current track and the authorized Ride Companion package.
- Keeps phone playback and the Android Auto audio route in BitChord; Ride Companion receives lyrics and does not receive or route audio.

This fork retains the upstream GPL-3.0 license and notices. The public releases include corresponding source and signed APKs. The [upstream README](https://github.com/kushagrasinghx/BitChord/blob/main/README.md) describes intended use as personal research, education, and fair use. This adaptation does not grant commercial-use rights or establish that public or rideshare playback complies with YouTube's [Terms of Service](https://www.youtube.com/t/terms); this integration is not commercially licensed. Releases include a signed universal APK named `Ride-Companion-BitChord-<tag>.apk` and available ABI splits. In-app update checks use only this fork's public releases.

#### Fork release notes · 1.10.3 (version code 45)

- Preserves album, artist, and playlist types in passenger search results for Ride Companion's category filters.
- Keeps the search-only library root, song selection, standard playback controls, and passenger-only controller authorization; driver library folders and queue controls remain private.
- Uses the fork-only signed release feed and `Ride-Companion-BitChord-` APK asset prefix. Updates require a signed release from this fork.

#### Upstream updates

The **Sync BitChord upstream** workflow checks upstream `main` once an hour and can also be started manually from GitHub Actions. When new commits are available, it merges them into this fork, advances the fork's version, runs the passenger-controller unit test and production debug build, then pushes the synced source and a release tag. It dispatches the signed release workflow from the fork's `main` branch with that tag; the build job checks out the tag without signing secrets, and the isolated signer publishes the signed APKs and updates the fork-only in-app update feed. The fork keeps its own GitHub Actions workflows so upstream workflow changes cannot alter its signing process.

If upstream source edits conflict with this fork's integration, the sync stops without publishing a release. Resolve the conflict in the fork and run the workflow again. Conflicts in the root version file are resolved in favor of upstream's build configuration before the workflow assigns the next fork version. The fork's CI workflows remain under fork control; upstream workflow additions or edits are excluded from the merge.

---

<div align="center">

<img src="Banner.png" alt="BitChord banner" width="100%" />

<h1><a id="features"></a>Features</h1>

<table>
  <tr>
    <td width="50%" valign="top">

#### Playback
- **Search, browse and play** anything available on YouTube Music.
- **Hi-Res lossless audio** — FLAC/ALAC from a configured module source, with YouTube Music as fallback.
- **Gapless playback with true crossfade**, adjustable 0–12s.
- **Automix [Beta]** — DJ-style transitions with beat-matching and tempo-stretching.
- **Offline downloads** — save tracks with embedded metadata.
- **Local music library** integration.
- **Background playback** via a proper foreground media session.
- **Apple-like lyrics animation** — credit to [binimum](https://github.com/binimum/am-lyrics).

#### Connectivity & Accounts
- **Sign in with your Google account** for personalized content.
- **Spotify integration** — connect your account to play your playlists and Liked Songs.
- **Discord Rich Presence** — in-app login, live track/artist/album and progress.
- **Scrobbling** to Last.fm and ListenBrainz.
- **Pluggable sources** — add, edit, test and health-check module sources.

    </td>
    <td width="50%" valign="top">

#### Experience
- **Animated album canvas** — motion artwork on the now-playing screen.
- **Word-synced lyrics** — word/syllable-level highlighting from multiple sources.
- **Lyrics providers** — credit to [lrc.red](https://lrc.red), [BiniLyrics](https://github.com/binimum), [BetterLyrics](https://github.com/better-lyrics/better-lyrics), [LyricsPlus](https://github.com/ibratabian17/YouLyPlus), [SimpMusic](https://github.com/maxrave-dev/SimpMusic), [Unison](https://unison.boidu.dev), [Megalobiz](https://www.megalobiz.com), [KuGou](https://www.kugou.com), [LRCLIB](https://lrclib.net) and [Genius](https://genius.com).
- **Dynamic, artwork-driven theming** — Material palette extracted from album art.
- **Frosted-glass UI** — Telegram-style translucent bars via Haze, Material 3 theming.

#### Controls & Tweaks
- **Per-network audio quality** — separate quality ceilings for Wi-Fi and mobile data.
- **Playback speed control** (0.5×–2.0×) and **skip silence**.
- **Sleep timer** — fixed presets or "stop after this track".
- **System equalizer** integration.
- **Bit-perfect USB exclusive output** — sends lossless tracks to a USB DAC unchanged, at each track's own rate and bit depth. Thanks to [Mornye](https://github.com/mornyeapp/Mornye) for the reference.
- **Stats for nerds** — codec, bit depth, sample rate, and more on the now-playing screen.

    </td>
  </tr>
</table>

</div>

---

<div align="center">

<h1><a id="download"></a>Download</h1>

Install the latest signed Ride Companion build from this fork's [Releases](https://github.com/saappleg/BitChord-Ride-Companion/releases) page. Do not install an upstream BitChord APK for this integration; its different application ID cannot act as the compatible companion build.


</div>

---

<div align="center">

<h1><a id="contributing"></a>Contributing</h1>

We welcome contributions to BitChord! Please review our [Contributing Guide](CONTRIBUTING.md) and [Code of Conduct](CODE_OF_CONDUCT.md) before submitting a Pull Request.

[**Contributing Guide**](CONTRIBUTING.md) · [**Code of Conduct**](CODE_OF_CONDUCT.md) · [**Maintainers**](MAINTAINERS.md) · [**Additional Docs**](ADDITIONAL.md)

### Thanks to the upstream BitChord contributors ❤

<a href="https://github.com/kushagrasinghx/BitChord/graphs/contributors">
  <img src="https://raw.githubusercontent.com/kushagrasinghx/BitChord/contributors/contributors.svg" />
</a>

</div>

---

<div align="center">

<h1><a id="support"></a>Support</h1>

BitChord is free and always will be — if it's earned a spot in your rotation, you can chip in here:

<a href="https://ko-fi.com/kushagrasinghx" target="_blank" rel="noopener noreferrer"><img src="https://cdn.jsdelivr.net/gh/JMcrafter26/badges@main/src/assets/donate/kofi-singular-alt/cozy.svg" alt="Support me on Ko-fi" height="55"/></a>
<a href="https://paypal.me/kuxhagrasingh" target="_blank" rel="noopener noreferrer"><img src="https://cdn.jsdelivr.net/gh/JMcrafter26/badges@main/src/assets/donate/paypal-plural/cozy.svg" alt="Support us on PayPal" height="55"/></a>

<br/>
<img src="upi_support.jpg" alt="UPI Support" width="250" />

</div>

---

<div align="center">

<h1><a id="disclaimer"></a>Disclaimer & Legal Notice</h1>

BitChord is an independent, community-driven third-party audio player and client. It is **not** associated with Google LLC, YouTube Music, Deezer, Telegram, or any of their parent companies.

* **No Media Hosting:** BitChord does not host, upload, or store copyrighted music files. It operates strictly as an interface to scan local device storage or stream media directly from public, public-facing, or user-authenticated APIs.
* **Fair Use & API Usage:** This software is created solely for personal research, educational, and fair-use purposes. The user is entirely responsible for ensuring their usage aligns with their local copyright laws and YouTube Terms of Service.
* **No Ad-Blocking Guarantee:** While BitChord focuses on providing a clean listening environment, it does not guarantee permanent bypasses or modifications to commercial third-party platform conditions.
* **Copyleft:** BitChord is free software under the GPLv3. The license does not let anyone forbid others from selling or redistributing copies, but any distribution must come with the Corresponding Source under the same license.

</div>

---

<div align="center">

<h1><a id="license"></a>License</h1>

This project is licensed under the **GNU General Public License v3.0 (GPLv3)**. See the [LICENSE](LICENSE) file for details.

</div>
