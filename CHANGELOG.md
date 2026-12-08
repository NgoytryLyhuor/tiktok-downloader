# Changelog

All notable TikVault changes are documented here.

Versioning used in this project:
- **Version name**: app version shown in Settings (example: `1.4.0`)
- **Build number**: auto-incremented from GitHub Actions run number (`versionCode = 2 + GITHUB_RUN_NUMBER`) and shown in Settings

---

## v1.4.0 (2026-12-08) - In-app version + changelog improvements

### Added
- **In-app version display (APK Settings)**: shows `Version name + build number + package` inside the app.
- **Detailed changelog in repo** (`CHANGELOG.md`) with step-by-step recent improvements.

### Changed
- Updated Android `versionName` to `1.4.0`.
- Expanded Settings changelog text so users can see what was fixed/improved by build.

### Notes
- Build number is assigned automatically by GitHub Actions when the APK is built.

---

## v1.0.0 build 47 (2026-12-08) - Stability hardening for fast batch import

### Fixed / Improved
- **Pre-scan dedupe**: duplicate links in the same TXT are deduped before queueing.
- **URL normalization hardened**: lowercases scheme+host only (keeps TikTok short-link path case).
- **Atomic URL cache write**: `url_id_cache.json` is written via temp file + rename to prevent corruption.

### Result
- Re-uploading the same big link list is faster and safer (fewer wasted checks, safer cache persistence).

---

## v1.0.0 build 46 (2026-12-08) - Fast skip for repeated big TXT imports

### Added
- **Pre-scan before queueing downloads**: scans imported links and skips already-saved/known links before starting worker jobs.
- **Persistent URL -> resolved video ID cache** (`url_id_cache.json`) to avoid repeated resolve checks for the same links.
- **HTTP Range resume for partial downloads** (`.part` file) to reduce wasted data when a download is interrupted.

### Improved
- Worker now checks cache before calling resolve API.
- Cache flushes periodically and on completion.

### Result
- Re-uploading the same 4,098-link TXT no longer needs to slowly recheck every already-saved link the same way.

---

## v1.0.0 build 45 (2026-12-08) - Compile fix

### Fixed
- **DownloadFragment compile error** (`unresolved b references`) caused by previous smoothness refactor.
- Restored green GitHub Actions APK build.

---

## v1.0.0 build 44 (2026-12-08) - Smoothness & stability pass

### Improved
- **Saved library loads off main thread** (less UI freeze when opening/refreshing vault).
- **Search debounce (180ms)** to reduce lag while typing.
- **Download observer cleanup/binding guards** to prevent duplicate observers/UI update glitches.
- **Feed playback loop/save throttling** to reduce unnecessary work while watching videos.
- **Download progress throttling** and reduced parallel contention for steadier performance.

---

## v1.0.0 build 43 (2026-12-08) - Bug fixes (feed/delete/picker/download status)

### Fixed
- **Feed delete black screen**: after deleting a video in feed, next video now reattaches/plays safely (no black screen).
- **TXT picker false error**: replaced false "No file picker available" handling with real fallback flow (`OpenDocument` -> `GetContent`) and real error message.
- **Download status missing in app**: app now reattaches to active WorkManager download job after reopen/process recreation.

---

## v1.0.0 build 39 (2026-12-08) - Feed UI polish

### Changed
- Improved feed button layout/visibility.
- Added Delete action in Feed view.

---

## v1.0.0 build 38 (2026-12-08) - Feed/browser/download UX

### Added
- Swipe through multi-photo posts in feed.
- Wi-Fi only downloads setting.
- Empty Trash Now action.

---

## v1.0.0 builds 35-36 (2026-12-08) - 15-feature batch

### Added / Improved
- Download retry/backoff/cancel/queue status improvements.
- Photo/carousel (`/photo/`) support.
- Thumbnails + Grid/List library view.
- Bulk select: favorite / trash / export/share selected.
- Sort and filters (Newest/Oldest/Author/Largest, favorites, search).
- Creator avatar dedupe/cache.
- Playback resume + shuffle/auto-next.
- Backup/restore metadata parity and zip-slip protection.
- Grab/link collector reliability improvements.
- Watermark honesty (show WM when only watermarked stream is available).
- Stable signing wiring and auto `versionCode` from CI run number.

---

## v1.0.0 builds 33-34 (2026-12-08) - Feed readability/layout

### Fixed
- Caption/description no longer covers playing video by default (tap `i` to show).
- Feed top bar inset handling improved for edge-to-edge devices (OPPO Find X6 class).

---

## v1.0.0 build 32 (2026-12-07) - CI setup

### Fixed
- GitHub Actions Android APK build setup.

---

## v1.0.0 build 31 (2026-12-07)

### Changed
- Parallel download experiment (4x) build.

---

## v1.0.0 builds 28-30 (2026-12-07) - Packaging & release prep

### Changed
- Package rename (`com.example` -> `com.tikvault`).
- Launcher icon update.
- Play Store / internal testing preparation fixes.

---

## v1.0.0 build 27 and earlier - Foundation

### Added
- Core TikVault Android app: TikTok download, local vault, feed player, browser grabber, backup/restore, settings.
- Web PWA + API support in the same repository.
