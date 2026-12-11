# 🎄 TikVault — Xmas Snow Edition (TikTok Downloader & Offline Vault)

[![Build Android APK](https://github.com/NgoytryLyhuor/tiktok-downloader/actions/workflows/build-apk.yml/badge.svg)](https://github.com/NgoytryLyhuor/tiktok-downloader/actions/workflows/build-apk.yml)

**TikVault** is a fast, private TikTok downloader and offline media vault built for **Android** and **Web (PWA)** — now dressed in the **Xmas Snow Edition** with a cute Santa-hat logo, twinkling fairy lights, snow-dusted pine trees, and smooth 60fps snowfall. Saved videos and photo carousels live inside private app/browser storage — **never** in your phone's public Gallery.

- **Web PWA (`public/`):** [https://private-tiktok-downloader.vercel.app](https://private-tiktok-downloader.vercel.app) (IndexedDB offline vault + Canvas snowfall)
- **Android App (`android/`):** Native Kotlin app with background screen-off downloads, ExoPlayer vertical feed, and Xmas frosted-glass UI
- **Serverless API (`api/`):** Vercel endpoints with rate-limit retry, `12s`–`30s` timeouts, and SSRF protection

> Use this project only for content you own or have permission to download. Respect TikTok's terms and local copyright laws.

---

## ✨ Xmas Snow Edition Showcase

| Cute Logo & Palette | Download Screen | Saved Private Vault |
| :---: | :---: | :---: |
| <img src="docs/images/xmas-logo.png" width="220" alt="TikVault Xmas Snow Logo" /> | <img src="docs/images/download-screen.png" width="220" alt="TikVault Download Screen" /> | <img src="docs/images/vault-screen.png" width="220" alt="TikVault Saved Vault" /> |

---

## Key Features

### ❄️ Xmas Snow Edition UI & Logo
- **Animated Winter Wonderland:** 60fps falling snow, crystal snowflakes, aurora & hearth glow, snow-dusted pine trees, and twinkling fairy lights on both **Android** (`XmasSnowBackgroundView`) and **Web PWA** (`#xmasCanvas` + SVG garland).
- **Cute Xmas Snow Icon:** Winter-night squircle with a cranberry-red & TikTok-cyan badge, melting snow cap, tilted Santa hat, download arrow, and musical note (`public/icon.svg` & `ic_launcher_fg.xml`).
- **Frosted Winter Glass:** Translucent frosted cards with icy borders and festive cranberry/pine accents.

### Downloading & Speed
- **1-Tap `Paste` + `.txt` Upload:** Paste single/multiple links in one tap, share directly from TikTok, or upload large TikTok data-export `.txt` files (`Like_List.txt`, `Favorite_Videos.txt`).
- **Supports `tiktok.com` & `tiktokv.com`:** Full support for `/video/`, `/photo/` carousels, `vt.tiktok.com` short links, and `tiktokv.com/share/video/...` export links.
- **Fast Pre-Scan & Persistent `UrlIdCache`:** Re-uploading a 4,000+ link `.txt` skips already-saved videos locally in milliseconds and queues only new links.
- **Low-Data HTTP `Range` Resume:** Interrupted HD downloads resume from `.part` temp files (`206 Partial Content`) instead of re-downloading from byte `0`.
- **Smart Concurrency & Pacing:** 3–4 concurrent MP4 streams with `1.1s` API resolve pacing and automatic `429`/rate-limit retry.
- **Quality & Watermark Transparency:** Prefers HD no-watermark (`hdplay`), falls back to SD (`play`), and badges `WM` only when forced to use a watermarked stream.

### Offline Vault & Watch Feed
- **Full-Screen Vertical Feed (`ExoPlayer` + `ViewPager2`):** Smooth swipe between saved videos and photo posts, seek bar, tap to pause/play, double-tap or `♥` to favorite, `Caption` toggle, `Delete` to Trash, and `Random: ON/OFF` playback order.
- **Multi-Photo Carousel Swipe:** Swipe **left / right** smoothly through all slides of saved photo posts.
- **Auto-Stop Outside App:** Automatically pauses video and in-app browser playback when leaving the app or switching tabs.
- **Library Management:** Grid / List toggle, live debounced search, Favorites filter, Sort (`Newest`, `Oldest`, `Author`, `Largest`), Bulk Select, `.txt` link export, and 7-day Trash.

### Settings (`⚙`) & Backup
- **Dark / Light Mode** toggle.
- **Wi-Fi Only Downloads** toggle (`NetworkType.UNMETERED`) to protect mobile data.
- **Empty Trash Now** with item count & MB size summary.
- **Vault Backup & Restore (`.zip`)** with live progress bar, metadata parity, and zip-slip protection.
- **In-App Update Checker** checking GitHub Actions for newer APK builds.

---

## Project Structure

```text
.
├── api/                         # Vercel serverless functions
│   ├── resolve.js               # TikWM resolver with retry, timeout, and carousel support
│   └── download.js              # Safe streaming download proxy (SSRF + timeout guards)
├── public/                      # Web PWA (IndexedDB vault + Service Worker + Xmas Snow UI)
├── android/                     # Native Android app (Kotlin, Material 3, Media3, WorkManager)
├── docs/images/                 # Xmas Snow Edition showcase screenshots
├── scripts/
│   └── check_working_links.py   # Resumable CLI checker to filter working vs dead .txt links
├── tests/
│   ├── api.test.mjs             # Node built-in API unit tests (6/6)
│   └── e2e.py                   # Playwright Web E2E & slow-case tests
├── .github/workflows/build-apk.yml
└── package.json
```

---

## Development & Testing

### Web & API (`Node >= 20`)
```bash
npm test            # Run Node API unit tests (tests/api.test.mjs)
python tests/e2e.py # Run Playwright headless browser E2E tests
vercel dev          # Run local Web PWA + /api routes
```

### Filter Working Links from Large `.txt` Exports
```bash
python scripts/check_working_links.py "path/to/Like_List.txt"
```
Saves `<name>_working.txt`, `<name>_failed.txt`, and resumes automatically from `<name>_progress.json`.

### Android APK Build
```bash
cd android
gradle testDebugUnitTest assembleDebug
```
Every push to `main` automatically runs `npm test`, `tests/e2e.py`, Android unit tests (`VaultRepositoryTest`, `TikTokApiTest`), and builds `TikVault-Android-APK` in [GitHub Actions](https://github.com/NgoytryLyhuor/tiktok-downloader/actions/workflows/build-apk.yml).
