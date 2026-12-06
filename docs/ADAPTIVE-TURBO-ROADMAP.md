# LinkDrop Adaptive Turbo and Universal Downloads

Base: published v2.0.0. Work stays on a development branch; never auto-publish an unvalidated engine.

1. Explore Music: cream/forest/lime redesign; live public catalogue shelves and mixed search; debounce and stale-request protection; artist/album/playlist browsing; select listed tracks and queue audio through native validation; preserve the existing media quality flow and navigation.
2. Pure adaptive policy: bounded shared connection budget, conservative small-file single connection, gradual throughput-driven changes, thermal/battery/RAM/storage limits, explicit rate-limit stop. Unit tests and deterministic simulation before native integration.
3. Native aria2 on a separate non-release branch: hash-pinned ARM64 candidate with 16 KB alignment, corresponding-source/licensing review, secured private local controller, lifecycle and cancellation tests. Validate device ABI/TLS and process cleanup before promotion.
4. Hybrid routing: exact compatible direct HTTP(S) representation -> aria2, unsupported/fragmented -> yt-dlp/native HTTP. Independent media streams/files may overlap; do not combine arbitrary byte ranges from different engines. Bound total jobs/connections and preserve download pipeline. No automatic fallback to bypass access restrictions, verification or 429.
5. Universal downloads: strict validated HTTP(S) links, safe filenames, content-type/size detection, storage preflight, persistent queue, pause/resume only with proven representation identity, optional SHA-256. Preserve media link routing and existing app features.
6. UI: queue progress, engine info, priorities, speed limits, Wi-Fi-only, bulk URL import, safe browser sharing; scheduled work subject to Android limits. Browser login/session support requires explicit consent and scoped data handling.
7. Optional FTP/SFTP, Metalink, torrents/magnets only after native capability, security, storage, legal/licensing and network tests. No unrestricted arbitrary protocol handling.
8. Benchmark 10/50/100 authorized songs and large direct test files on real Android hardware; compare identical inputs against v2.0.0; stress cancellation, interruption, range support, invalid URLs, low storage, thermal pressure, rate limits, app restart and integrity. Release only after sign-off, original guide asset check, regression tests, compatible signature and update manifest.

## v2.1.0 candidate

- Bulk file import and Explore no longer reject a batch based on a 100-item count. Explore asks YouTube Music for all exposed playlist pages and sends results to the WebView in pages. Spotify queues the playable tracks exposed by the public preview.
- The Android candidate packages the 16 KB-aligned ARM64 aria2 build explicitly. The native engine receives only a short-lived loopback URL. LinkDrop owns public address validation, outbound TLS, redirects, ETags and exact Content-Range validation. Compatible direct files and exact single-format cached YouTube entries may use this route. Unavailable range support and unsupported formats use the existing HTTP or yt-dlp paths. Authorization failures, 429 and changed file representations stop the transfer.
- Direct file jobs accept a Wi-Fi-only setting and a start time. An active foreground queue starts eligible jobs. When the app is closed, a persisted JobScheduler job transfers due files under Android's network and background execution constraints. Android may defer the scheduled time or stop a running job. The queue preserves verified partials when a job is interrupted.
- FTP/SFTP, Metalink and torrents remain optional. The HTTP range gateway and the packaged build do not provide those handlers. Each would require a transport, Android verification and its own licensing review before inclusion.
- Java, transport and mobile browser regressions are run separately from physical-device testing. The candidate still needs an ARM64 Android launch and transfer smoke test, real 10/50/100-track runs and a large-file benchmark before promotion to main. The 2.1.0 release workflow builds from a version bump on main and verifies the previous signing certificate before publishing.

To build the native candidate independently, run the lab script with the extracted NDK and an output directory.

```bash
tools/build_aria2_lab.sh /path/to/android-ndk-r30 build/aria2-lab
python3 tools/build.py --aria2-candidate build/aria2-lab --output build/Linkdrop-2.1.0-arm64.apk
```

The NDK r30 Linux archive used for this build matched the SHA-1 published by Android. [Android NDK downloads](https://developer.android.com/ndk/downloads) · [aria2 1.37.0 source and releases](https://github.com/aria2/aria2/releases/tag/release-1.37.0)

## Turbo stream performance development

Exact selected direct video and audio streams can download independently in parallel when both representations have validated metadata and a shared lease of at least two connections. The video uses aria2 if the public range gateway confirms strong identity and range support; unsupported acceleration falls back to the exact selected native yt-dlp stream. Audio uses one native slot. Rate/auth/representation errors are propagated rather than retried through another engine. FFmpeg merges with stream copy in the finish stage. The 32 MiB media eligibility gate is removed; files below 10 MiB retain single-connection routing. Fast unmetered fragmented downloads may use up to eight workers within the shared budget. Gateway trials use five-second observations. Displayed gateway connections are active ranges, not socket counts. No measured speed claim; Android hardware and actual origin behavior must be tested. Persistent connection learning and origin keep-alive reuse remain follow-up work.

Follow-up: fair-share allocation, fallback progress resets, one-second throughput smoothing, 12 MiB native range fixture, half-second reporting separate from five-second adaptation windows. One audio connection is reserved within the split lease.

Exact media format policy is independently fixture-tested. The performance branch has a separate native preview CI job producing a local-test-key APK and corresponding aria2 source package, never a GitHub release. It cannot be installed as an update over the production-signed app.

## v2.1.1 publication

Based on the Turbo stream performance candidate at e9d54fe32c8acffb7450b3dccec7d0a3b8cc376e. Development workflow 47674228563 passed the Java/Python/UI checks, exact media routing fixtures, Android compilation and separate native ARM64 preview build. Published release build must independently pass all checks, use the existing production certificate, increment version code 23 to 24 and verify public update discovery. Physical-device throughput and live service compatibility remain unverified. Publication is requested by the repository owner; main remains unchanged while this release is built from its dedicated branch.

## Turbo native routing follow-up

The shipped Android aria2 was built without TLS (`--disable-ssl`). Direct upstream aria2 HTTPS mode cannot be used safely with that binary. The pinned yt-dlp Aria2cFD command builder is now used for compatible media inside the existing secure local gateway; it receives only a loopback URL and an empty cookie jar. LinkDrop continues to supervise processes and validate TLS, ranges and strong identity. This is not a direct external HTTPS transfer. Single-connection media eligibility no longer requires a minimum file size or two connections, and stale video metadata is refreshed automatically. Exact split video may use aria2 independently of the audio's protocol, within the shared budget. Fast metered networks can receive four connections, with existing resource protection. Strong ETag and safe range requirements remain. Unsupported cases fall back to native yt-dlp. Tests exercise native aria2 with the pinned upstream command builder against a controlled origin; direct HTTPS external mode, Cronet, and real-device throughput comparisons remain unverified.

Follow-up: fast metered mode is explicit opt-in in the existing help/settings sheet, not enabled automatically. Native fallback now reports categorized range, identity, size, startup or completion reasons; no URLs or headers are logged. The upstream builder fixture asserts bounded arguments directly, so a silent builder fallback cannot satisfy that test.

Additional routing changes: unknown exact stream sizes no longer reject split video/audio outright; the gateway probes the true video size, native downloads must produce nonempty files, known exact sizes remain checked, and merge storage is checked after both streams finish. One-slot jobs run the two streams sequentially rather than disable aria2; a two-or-more-slot job releases a completed stream's lease for other queued jobs. The secure gateway reuses only fully consumed HTTP responses on its exact pinned origin; stale sockets get one fresh connection before a response, and all pooled sockets close on shutdown. No cross-origin reuse or TLS weakening.

Connection learning: use a small private preference keyed only by coarse network type/metering, reported bandwidth band and file-size band. A completed compatible media job can save a tested stable range target after at least three comparable fully occupied measurement windows; ignore the final 10% of a transfer, expire hints after seven days, clamp all hints to the live lease and actual file-size cap. No URL, IP, media title or header is stored. The learned value is a starting hint, not a guarantee of future speed.

## Live audio-slot handoff
Reserve the original split lease. For gateway video, preconfigure aria2's local range ceiling one higher than initial origin admission. Audio completion opens that reserved slot without restarting the native process. Only gateway origin requests are counted. A completed video releases its slots. Actual extra ranges depend on native segment scheduling and file-size cap. Device validation pending.

## TLS-native aria2 preview
The new branch builds optional static OpenSSL 3.5.10 from hash-pinned source; Android ELF and TLS config are checked, APK includes licenses and source package includes both tarballs and the build patch. Explicit TLS transport selection uses a verified direct CDN URL and strong identity preflight, one contiguous native transfer with If-Match and CA verification. The experimental native binary rejects redirects. Ambiguous native errors are not automatically replayed. Unsupported preflight falls back to the existing gateway. Direct TLS remains single-connection until native multi-range response integrity is validated. No changes to production release branch.

## Android Cronet/HTTP3 preview
Uses the platform android.net.http.HttpEngine (Android 14/API 34+), with HTTP/2 and QUIC enabled. The same process-wide engine preserves connection and protocol negotiation state. A user-selectable mode routes only validated direct video representations. One contiguous download, exact Content-Length/known size checks, no unvalidated redirects, no credentials, cancellation and stall timeout. UI displays negotiated protocol rather than claiming HTTP/3 on every request. Unsupported response before writing falls back to the gateway; failures after starting do not auto-replay. No extra Android library required, no HTTP/3 guarantee, no device verification yet. Direct native TLS and Cronet modes remain explicit opt-in. Live audio-slot handoff applies only to the adaptive gateway.

Validation additions: controlled native aria2 live handoff with byte-for-byte integrity, desktop native HTTPS trust/untrusted certificate fixture (not ARM64 runtime validation), exact Cronet length and protocol policy unit checks, and settings interaction test. These complement the separate Android TLS cross-build. A physical device test is still required.

## Integrated preview and comparison
Cronet selection no longer depends on whether aria2 is installed; support also checks Android S extensions 7 on Android 12/13. Preview package disables production automatic update checks. Completed media jobs record the actual last selected video/audio transport, sampled network byte count and transfer duration, excluding extraction and finalization. Compare identical media, one active job, same network and battery state, three runs per mode, and distinguish network time from total time. No claimed performance advantage without device results.

## v2.1.2 release
Owner requested publication from the integrated candidate 1a17f916d4c43468cd6535d514b2c9a02064dd46 after development workflow 47693939067 completed successfully (application checks and native ARM64 TLS preview). Release independently rebuilds and signs, checks compatibility with v2.1.1 and includes corresponding aria2/OpenSSL source and licenses. The verified adaptive gateway remains default, direct TLS and Cronet are opt-in preview transports. Physical-device operation and actual speed gains remain unverified. Main remains unchanged.
