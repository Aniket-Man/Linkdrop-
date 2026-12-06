
# LinkDrop 2 development validation

## Engine updates
- Weekly engine-watch workflow compares pinned yt-dlp, gallery-dl, ytmusicapi, RapidFuzz and aria2 upstream versions.
- If a newer stable yt-dlp build appears, verify its GitHub asset digest and published checksum, stage the pin change in the runner, run regression checks and produce a development APK and patch artifact.
- Scheduled runs become active only when this workflow is present on the default branch. No release signing secrets or write permissions are used by the monitoring job. Public publication remains a reviewed signed-release process.
- Other dependencies require compatibility and license review before updating.

## Experimental accelerator
- The official ARM64 Android aria2 executable is pinned by archive and executable SHA-256, its ELF architecture is checked, and its upstream notices are included.
- Disabled by default; enable in help/preferences for one active large (at least 32 MiB), exact-size, single-format HTTPS transfer on a fast unmetered connection.
- Uses two connections and validates completed file size. No authentication headers, fragment downloads, or automatic retry of denied requests. Native yt-dlp remains the default.
- Test on a physical device: executable compatibility, cancellation, TLS, exact-size transfer, speed, and network failures. APK packaging checks are not runtime proof.

## Remaining verification
- Test public music discovery and lyrics against authorized live sources and multilingual known-recording fixtures.
- Validate ISRC-derived aliases and user-reviewed suggestions. ISRC alone does not guarantee a playable recording.
- Spotify playlist sync is user-initiated, public metadata only, and never deletes existing files. Batch metadata repair saves copies. Verify audio preservation and artwork on actual containers.
- Resume remains limited to eligible native single-format partials. Test interruption and restart, and broaden only with protocol-specific validation.
- Review GPL corresponding-source requirements and native-library compatibility before public release. Development APK uses a separate testing certificate; do not distribute as a stable update.
