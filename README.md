# TikVault — Private TikTok Downloader

TikVault is a private, mobile-friendly TikTok downloader with an offline vault. It includes:

- **Web PWA** (`public/`) for downloading and saving videos locally in the browser (IndexedDB)
- **Android app** (`android/`) for grabbing TikTok links, downloading in the background, and watching saved videos offline
- **Serverless API** (`api/`) used by the web app to resolve/download TikTok media

> Use this project only for content you own or have permission to download. Respect TikTok’s terms and local copyright laws.

## Features

### Download
- Single-link download (paste a TikTok URL)
- Batch download (paste multiple links or upload a `.txt` file)
- Accepts TikTok `/video/` and `/photo/` (carousel) links
- Photo/carousel posts are saved as images (`PHOTO`)
- Quality detection (HD/SD) and honest watermark fallback label (`WM` when only watermarked stream is available)
- Background download queue with progress, cancel, retry-failed, and duplicate skipping
- Android network-aware retries with backoff (WorkManager, connected-network constraint)

### Offline vault
- Saves videos/files locally (private app/browser storage)
- Offline playback (Watch Feed) and local thumbnails
- Grid/List library view
- Search, Favorites, Trash (soft delete), restore/empty trash
- Sort by Newest / Oldest / Author / Largest
- Bulk select: favorite, move to trash, export selected links (`.txt`)
- Share/export a saved video out of the app (Android share sheet)
- Backup & restore (`.zip`) with metadata parity (`cover`, `avatarUrl`, `watermarked`, etc.)
- Zip-slip protection when restoring backups
- Creator avatar dedupe/cache (avoid repeated avatar downloads/storage)

### Player / UX
- Watch Feed with play/pause, seek, mute
- Playback resume (continues near last position)
- Shuffle and Auto-next
- Caption/description hidden by default (tap `i` to show) so the video stays unobstructed
- Android feed layout handles edge-to-edge/status-bar insets (tested target: OPPO Find X6 class devices)
- Profile popup and full-screen avatar viewer

### Android grabber
- Built-in TikTok WebView tab
- Grab visible `/video/` and `/photo/` links
- Accumulates/dedupes grabbed links across grabs
- Share a TikTok link into TikVault (Android share intent)

## Project structure

```text
.
├── api/                    # Vercel serverless functions
│   ├── resolve.js          # Resolve TikTok URL -> media metadata/URL
│   └── download.js         # Proxy/stream download with safe URL checks
├── public/                 # Web PWA (static)
│   ├── index.html          # Main UI
│   ├── storage.js          # IndexedDB vault (videos + creators)
│   ├── sw.js               # Service worker / app shell cache
│   ├── manifest.webmanifest
│   └── icon.svg
├── android/                # Native Android app (Kotlin, Gradle)
│   └── app/src/main/java/com/tikvault/app/
├── tests/                  # Node/API tests
├── .github/workflows/build-apk.yml
├── vercel.json
└── package.json
```

## Web app (local dev)

### Requirements
- Node.js `>= 20`

### Run
```bash
npm install -g vercel   # if you don't have it
vercel dev
```

Or run with your preferred static + serverless dev setup. The UI is in `public/`, and it depends on `/api/resolve` and `/api/download`.

Open the local URL shown by `vercel dev` (usually `http://localhost:3000`).

### Tests
```bash
npm test
```

`npm test` runs the Node API tests in `tests/api.test.mjs` (resolver/download behavior, SSRF guard, timeout handling, batch isolation case).

## Android app

### Stack
- Kotlin + Android Views/ViewBinding
- Min SDK 26 / Target SDK 34
- WorkManager (background downloads)
- Media3 ExoPlayer (feed playback)
- OkHttp + Gson
- Coil (avatars/thumbnails)

### Local build (requires Android SDK/Gradle)
```bash
cd android
gradle testDebugUnitTest assembleDebug
```

APK output:
```text
android/app/build/outputs/apk/debug/app-debug.apk
```

> If you don’t have Android SDK/Gradle locally, use the GitHub Actions workflow (below).

## CI / APK build (GitHub Actions)

Workflow: `.github/workflows/build-apk.yml`

Triggers:
- Push to `main` (when `android/**` or the workflow changes)
- Manual `workflow_dispatch`

The workflow:
1. Runs API tests (`npm test`)
2. Runs Playwright web E2E (`python3 tests/e2e.py`)
3. Runs Android unit tests and builds debug APK
4. Uploads `TikVault-Android-APK` artifact

## Stable Android signing (recommended)

By default, CI falls back to the debug signing key if signing secrets are not configured. Debug-signed updates may require uninstall/reinstall (data loss risk), so back up first.

To keep updates/install-over working (and keep private vault data + TikTok login), add these GitHub Actions repository secrets:

- `KEYSTORE_BASE64` — base64 of your release `.jks` keystore
- `KEYSTORE_PASSWORD`
- `KEY_ALIAS`
- `KEY_PASSWORD`

The workflow writes `android/keystore.properties` and `android/keystore.jks` on the runner only, and removes them after the build. Keystore files are gitignored.

## API notes

### `POST /api/resolve`
Resolves a TikTok URL and returns metadata/media info.

Request body:
```json
{ "url": "https://www.tiktok.com/@user/video/..." }
```

Typical response fields:
- `ok`, `id`, `title`, `author`, `nickname`, `avatar`, `cover`
- `quality` (`HD` / `SD` / `PHOTO`)
- `videoUrl` / `playUrl`
- `images[]` (photo/carousel)
- `watermarked` (true only when watermarked fallback is used)
- `filename`, `sourceUrl`

### `GET /api/download?url=...&filename=...`
Streams the media file as an attachment. The endpoint validates upstream URLs and blocks local/private-network targets (basic SSRF protection).

## PWA notes

- Service worker caches the app shell (`/`, `index.html`, `storage.js`, manifest, icon)
- API requests are not cached by the service worker
- Share Target is configured in `manifest.webmanifest` (`GET /?url=...&text=...`)

## Safety / privacy

- Saved media is stored locally (browser IndexedDB / Android app private storage).
- Backup ZIPs are created/exported by the user.
- Restore validates ZIP entry paths to prevent Zip Slip.
- Do not commit signing keys/secrets. (`*.jks`, `keystore.properties` are ignored)

## Troubleshooting

- **APK install won’t update / asks to uninstall:** the installed build and new build are signed with different keys (common when moving from debug to stable signing). Backup in-app data, uninstall old app, install new APK, then restore.
- **TikTok resolve fails:** the upstream resolver may rate-limit or TikTok may change responses; retry later. Photo/video availability depends on the source post.
- **Web download fails but resolve works:** check `/api/download` availability and network/CORS in dev/prod.
- **PWA shows old UI:** hard refresh / reopen; service worker cache version is bumped in `public/sw.js`.

## Disclaimer

This project is for personal/private use and educational purposes. It is not affiliated with TikTok. You are responsible for how you use it.

