# Linkdrop for Android

Linkdrop accepts YouTube video links from the Android Sharesheet or the clipboard. It shows the available video resolutions, frame rates, audio bitrates and containers. Downloads run on the device. Video-only streams are paired with audio when an audio track is available. Audio-only downloads preserve the selected stream. When the source only offers combined streams, the app can extract the audio.

Completed files appear in the app’s Downloads tab and in the system Downloads/Linkdrop folder. The foreground service supports queued downloads, progress, cancellation and retry. Downloads work with the screen off while Android permits the foreground service to run. A retry starts a fresh transfer. The app handles one video per link and supports completed videos and Shorts. Availability depends on what YouTube serves to the device. YouTube can require sign-in or decline a request.

## Install

The supplied APK targets arm64-v8a devices running Android 10 or later. Open it on the phone and follow Android’s installation prompts. In YouTube, tap Share, choose Linkdrop, select a format and tap Download.

## Build from source

On Linux or macOS, install Python 3.9 or later, JDK 17, Android SDK Platform 35 and Android SDK Build Tools 36.0.0. Point JAVA_HOME and ANDROID_HOME at the corresponding installations. From this folder run:

```sh
python3 tools/build.py
```

The script downloads the exact runtime artifacts specified in tools/build.py and verifies their SHA-256 digests. It compiles the app with the Android SDK command-line tools, signs the result and verifies its signature. The APK is written under build/. To build an emulator version use:

```sh
python3 tools/build.py --abi x86_64
```

Local builds use a new development key in .runtime-cache/. To sign future builds yourself, set LINKDROP_KEYSTORE, LINKDROP_KEY_ALIAS and LINKDROP_STORE_PASSWORD for a private keystore. Reinstalling with a different signer requires uninstalling the previous installation. Files already saved to the public Downloads folder persist.

## Project

- app/src/main/java/app/linkdrop/MainActivity.java handles share intents, clipboard actions and the local interface.
- Video.java canonicalizes YouTube links and builds quality choices from the extractor’s JSON.
- Engine.java prepares the bundled Python and FFmpeg runtimes and starts yt-dlp with argument lists.
- TransferService.java runs queued jobs and publishes completed media atomically through Android MediaStore.
- Transfers.java persists download state and recovers interrupted jobs.
- app/src/main/assets/ contains the interface and its bundled font.
- tools/build.py pins all native and extractor inputs. When updating yt-dlp, review the upstream version, checksum, Python and JavaScript runtime compatibility and update the Engine.VERSION directory as well.

Linkdrop application source is distributed under GPL-3.0-or-later. See licenses/ and THIRD-PARTY.md for component notices.

## Version 1.1 release workflow

Version 1.1 adds background runtime setup, a version-scoped yt-dlp disk cache, a two-minute in-memory cache of successful format lookups (maximum 24 URLs), and early thumbnail preview. The Android version code is 2. No download-time extraction or player-client changes are included. Device speed and Android build compatibility have not yet been verified.

Upload the contents of this project directory to the repository root (including `.github/workflows/release.yml`). In GitHub Actions, select **Build and publish LinkDrop 1.1** and choose **Run workflow**. The workflow builds arm64, verifies the APK signature and publishes a prerelease with the APK and SHA-256 checksum. It refuses to replace an existing release with the same tag. For an in-place upgrade from 1.0, configure the original private signing keystore using repository Actions secrets `LINKDROP_KEYSTORE_BASE64`, `LINKDROP_KEY_ALIAS`, and `LINKDROP_STORE_PASSWORD`. Otherwise the workflow uses a fresh testing key and the existing installation must be uninstalled before installing the new APK if the signatures differ. Never commit the keystore or its password.

## 1.1.1 local runtime reliability update

No account, API key, or backend is introduced. This revision checks packaged Python, QuickJS and FFmpeg files, uses the explicit bundled JS runtime and native library search path, rebuilds incomplete runtime caches, and no longer suppresses extractor warnings during lookup. Distinct error codes separate access restrictions, verification, authentication, runtime failures, network failures and format availability. Genuine YouTube restrictions remain outside the app's control. The stable extractor version is unchanged. The build checks that the EJS scripts and native files are present. Run `javac -d /tmp/linkdrop-tests app/src/main/java/app/linkdrop/EngineFailure.java tests/EngineFailureTest.java && java -cp /tmp/linkdrop-tests app.linkdrop.EngineFailureTest` to test error classification. Android compilation and on-device extraction need verification before release.

## 1.2 development snapshot

The unified URL field now routes public Spotify track, album and playlist URLs to an experimental metadata adapter. Available tracks are listed in the existing audio options; the last option queues all listed tracks. Metadata is obtained from public embeds; the embed schema is not a stable API and may return incomplete results. The shared yt-dlp engine searches for matching permitted audio, then converts to MP3 and embeds song metadata and permitted Spotify artwork when available. This is not a direct Spotify stream download. When duration is missing, iTunes and MusicBrainz provide rate-limited best-effort enrichment. Persistent Python, adaptive concurrency, full playlist pagination and resume are not implemented in this snapshot. Artwork retrieval or embedding can fail; the audio is retained without artwork.

For video downloads, a bounded 90-second in-memory extraction cache avoids repeated extraction where yt-dlp can load the saved info JSON, with fresh extraction on failure. Three concurrent fragments are requested; progressive HTTP streams may not benefit. The existing runtime configuration and UI styling are unchanged. No new APK or Android device test is included.

## Music quality selection
The existing URL input accepts Spotify track, album and playlist identifiers. Select a track (or all listed tracks) and choose Original, MP3 128–320 kbps, M4A original/128–256 kbps, Opus original/64–160 kbps, or FLAC conversion. Original source formats depend on availability; conversion cannot improve source quality. Artwork is embedded when available and supported by the output container; unavailable artwork is reported. Collection metadata may be partial. Downloads use permitted matching sources, not Spotify audio streams. No API key is mandatory.

Android build and device verification remain required.

## 1.2.1 performance prerelease

- A lookup-only Python process is prewarmed and reused for recent YouTube format lookups and song matching. It expires after 45 seconds idle; the existing one-shot CLI remains the fallback if the protocol fails. Platform access errors are not bypassed.
- Fragment concurrency is chosen per job (1–6 workers), taking account of the reported network bandwidth, metering, battery saver, low-RAM devices, thermal status and recent transfer failures. This applies to supported fragmented streams only, not every HTTP transfer. Bulk queue insertion uses one persistence write; actual transfers remain sequential to preserve existing progress and cancellation semantics.
- Logcat tag `LinkDropTiming` records lookup duration and chosen fragment count without media URLs. Run device benchmarks on the same authorized media and network before drawing speed conclusions.
- Pushes to main run protocol/policy tests, build and publish a prerelease only after successful build and signing. Without the original signing secret, the build uses a temporary local testing key. Device compatibility, playlist access and speed remain to be verified. Spotify metadata is public and may be partial; the app never downloads protected Spotify audio directly.

## 1.2.2 music postprocessing hotfix

Audio conversion and metadata embedding are separate stages. FFmpeg tagging uses stream copy with normalized JPEG artwork. If cover embedding fails, retry tags only; if tagging fails, retain the intact audio and display a warning. If conversion fails, save the available source format with an explicit warning instead of claiming the requested quality. Explicit cancellation still stops the job. GitHub Actions now provisions the Android SDK before building. Android runtime and live platform compatibility still require device testing.

## 1.2.3 artwork hotfix

Spotify artwork lookup uses available track-specific image fields, oEmbed and public track-page image metadata; image downloads are restricted to known Spotify CDN HTTPS paths. M4A/MP4 cover tagging uses Mutagen 1.47.0 to write standard covr atoms without transcoding audio, with FFmpeg as fallback. Missing artwork and failed embedding now have distinct messages. An integration test checks actual cover bytes, metadata and identical encoded audio. No UI redesign. On-device Spotify compatibility remains to be checked.

## Next update development: direct-first metadata

Public Spotify embed HTML and public track-page HTML (including exposed JSON-LD MusicRecording and Open Graph artwork) are preferred. Existing preview cache is reused. Spotify oEmbed is an artwork-only fallback after direct sources. For incomplete track details, iTunes and then MusicBrainz fill missing fields only, with title/artist and duration consistency checks. No private API, required API key or login is introduced. This change covers the existing music metadata and artwork pipeline, not the planned lyrics or updater features. Public webpage availability and device behavior require live testing.

## 1.2.4 development (manual build only)

The link field remains available while independent transfer jobs run. Queue recovery restarts interrupted jobs from scratch, rather than claiming byte-for-byte media resume. Default concurrency is two, with 1/2/3/5 preferences and conservative power/thermal limits. Music includes simple/advanced quality labels, optional cover and lyrics embedding, LRC/TXT/JPEG sidecars, and local-tag-first lyrics lookup with exact LRCLIB fallback. Metadata is optional; audio is saved first. The updater uses public GitHub releases, version codes, channel filtering, a signed-APK-derived manifest, checksum and package/certificate checks, private cache, partial update download resume, and Android installer consent. Manual and periodic best-effort background checks are supported. Permanent signing secrets must be supplied before publishing; a testing key is never permitted for update publication. Existing temporary-key installations may need a one-time reinstall. No APK build or release is automatically triggered by pushes. Device and integration testing remain required.

Artwork cache is shared between the native WebView image request and download job, bounded to about 30 MB with 24-hour freshness. New multi-format tag tests are prepared for the next explicitly authorized build. No APK is built in the code preparation step.

Transient network failures can be retried twice with short increasing delays; explicit access/verification/rate-limit failures are not retried at the job level. Download progress is reported per job and unknown processing duration uses an indeterminate animation.

### Next UI and lyrics improvements
Custom LinkDrop quality sheet replaces the native Android select; all 15 choices remain, with explicit format and bitrate, separate FLAC conversion and honest source-quality explanation. Tap the download title/artwork to inspect progress and saved extras. Completion notifications are sent per finished item when Android permits them. Lyrics retrieval checks file tags first, then a matched LRCLIB record or search fallback, and reads embedded lyrics back for verification. MP3 uses ID3v2.3 USLT/SYLT; MP4 and Vorbis formats use their native fields plus synced tags. Sidecar availability and embedding results are reported separately. Actual music-player compatibility requires device testing.

## v1.2.5 stable release

Android versionCode 10. Includes the redesigned quality sheet, per-download timeline, background completion notifications and improved lyrics verification. The release is signed using the configured permanent key and ships update.json plus the APK checksum. Older test-key installations must migrate once to the permanent signing certificate; Android does not accept an in-place update signed by a different key. Pushes to main do not build; the release/v1.2.5 branch triggers the explicitly authorized stable release.

## v1.2.6 stable

Compact download cards use full remaining title width with separate actions; tapping the row opens full-screen progress, not an automatic modal. Chromium regression checks cover 320, 360, 390 and 480 CSS px. New extraction attempts are spaced and capped at two simultaneous requests; explicit 429, verification and 403 responses cause a shared two-minute cooldown. Queued work waits, while an explicitly rejected job requires user retry. No API keys are added. The pinned stable extractor remains 2026.11.23. The release workflow checks package, versionCode and signing certificate against v1.2.5 before publishing. Real YouTube availability and exact Android WebView rendering depend on device and service.

## v1.2.7 stable
Raw transfer bytes, speed and ETA are kept separately from post-processing; final size and elapsed time persist. Artwork and lyrics are tagged independently, using non-destructive temporary files and ASCII-safe JSON read-back for multilingual text. Repair creates a verified new copy from matching saved sidecars; originals remain untouched. The updater checks the public stable latest manifest if GitHub API discovery fails, reports errors, and still enforces checksum and certificate checks. Release CI verifies both the previous signing certificate and public unauthenticated stable manifest. Player-specific support and Android device tests remain necessary.

## v1.2.8
Dedicated Updates tab and header shortcut replace help-sheet access. New-version prompts are deferred while media downloads or other dialogs are active and shown once per version. Android notifications open the update page. Update transfers support progress, pause/resume and explicit signature-verified installation. Existing permanent signing and public release verification are retained.

## v1.2.9
Download cards and detail headers now distinguish YouTube (landscape 16:9, including audio-only downloads) from Spotify (square artwork). New YouTube downloads retain the actual channel name; older records without channel metadata continue to work. Long titles are clamped in the detail header and can be expanded without losing progress. No changes to extraction, merging, lyrics or signing. Regression coverage includes multiple mobile widths, both media types, existing downloads and the updater.

## v1.3.0
Spotify playlist quality and extras controls precede Download all and individual track cards. Each available track artwork is displayed independently; missing artwork is retrieved alongside audio matching and published to the active job and persisted download record when found. The existing bounded on-disk artwork cache is reused. Unknown covers remain placeholders until retrieved; no playlist-wide artwork lookup blocks downloads. Individual track enqueue keeps the playlist open. Existing download and signing logic is retained.

## v1.3.1
Playlist preview now progressively resolves missing artwork for each exact public Spotify track link, without starting a media download. A single background worker and cancellation on link change avoid blocking the playlist. Results update the matching row and native enqueue metadata; known artwork is reused by the download engine. Public rate limits stop artwork prefetch, and unavailable covers keep their placeholder. Browser regression tests simulate initially missing covers and reject stale/mismatched track callbacks.

## v1.3.2
Cancel actions use an in-app confirmation instead of WebView window.confirm. Active cancellation signals every attached process, interrupts the worker, and stays in canceling state until cleanup; queued cancellation is immediate. A canceled job is not requeued on restart. Completed files are not removed. UI tests cover both cancellation entry points, dismissal and state transitions; real Android subprocess behavior still needs device testing.

## v1.3.3
Removed the fixed two-minute application cooldown and time-based conservative transfer mode. Individual access/verification errors fail only the affected job. An explicit server 429 stops unstarted queued work with a manual-retry message rather than imposing a timer or automatically resubmitting blocked requests. Network-only retry and existing request concurrency/pacing are retained. Previously queued downloads are picked up normally when the updated app starts.

## 1.4.0 development branch
Adds Instagram and X post adapters (gallery-dl direct public media and yt-dlp video fallback), local WhatsApp status saver with read-only folder permission, first-visit illustrated guide with curved animated connectors, and actual platform PNGs. WhatsApp media must already be available in a user-authorized folder. The new icon is cropped from the supplied brand artwork. The four exact original PNG assets must be added from the companion assets ZIP before making a distributable build. Live extraction, Android 16 folder access, thumbnails, and licensing are release gates. No stable release is published from this branch.
