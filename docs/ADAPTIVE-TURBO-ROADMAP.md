# LinkDrop Adaptive Turbo and Universal Downloads

Base: published v2.0.0. Work stays on a development branch; never auto-publish an unvalidated engine.

1. Explore Music: cream/forest/lime redesign; live public catalogue shelves and mixed search; debounce and stale-request protection; artist/album/playlist browsing; select listed tracks and queue audio through native validation; preserve the existing media quality flow and navigation.
2. Pure adaptive policy: bounded shared connection budget, conservative small-file single connection, gradual throughput-driven changes, thermal/battery/RAM/storage limits, explicit rate-limit stop. Unit tests and deterministic simulation before native integration.
3. Native aria2 on a separate non-release branch: hash-pinned official ARM64 binary, corresponding-source/licensing review, secured private local controller, lifecycle and cancellation tests. Validate device ABI/TLS and process cleanup before promotion.
4. Hybrid routing: exact compatible direct HTTP(S) representation -> aria2, unsupported/fragmented -> yt-dlp/native HTTP. Independent media streams/files may overlap; do not combine arbitrary byte ranges from different engines. Bound total jobs/connections and preserve download pipeline. No automatic fallback to bypass access restrictions, verification or 429.
5. Universal downloads: strict validated HTTP(S) links, safe filenames, content-type/size detection, storage preflight, persistent queue, pause/resume only with proven representation identity, optional SHA-256. Preserve media link routing and existing app features.
6. UI: queue progress, engine info, priorities, speed limits, Wi-Fi-only, bulk URL import, safe browser sharing; scheduled work subject to Android limits. Browser login/session support requires explicit consent and scoped data handling.
7. Optional FTP/SFTP, Metalink, torrents/magnets only after native capability, security, storage, legal/licensing and network tests. No unrestricted arbitrary protocol handling.
8. Benchmark 10/50/100 authorized songs and large direct test files on real Android hardware; compare identical inputs against v2.0.0; stress cancellation, interruption, range support, invalid URLs, low storage, thermal pressure, rate limits, app restart and integrity. Release only after sign-off, original guide asset check, regression tests, compatible signature and update manifest.

Status: step 1 implemented on development candidate. Step 2 adds tested engine-independent policy and shared connection leases; existing scheduler uses the preserved job-limit rules. Throughput-driven connection targets are not yet wired to native aria2; no runtime accelerator is present. No performance claim until measured.
