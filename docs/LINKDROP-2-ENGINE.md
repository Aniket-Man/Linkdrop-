
# LinkDrop 2 development validation

## Engine updates
- Weekly engine-watch workflow compares pinned yt-dlp, gallery-dl, ytmusicapi, and RapidFuzz upstream versions.
- If a newer stable yt-dlp build appears, verify its GitHub asset digest and published checksum, stage the pin change in the runner, run regression checks and produce a development APK and patch artifact.
- Scheduled runs become active only when this workflow is present on the default branch. No release signing secrets or write permissions are used by the monitoring job. Public publication remains a reviewed signed-release process.
- Other dependencies require compatibility and license review before updating.

## Stable download pipeline
- aria2 is excluded from the stable APK and lives only on the separate experimental branch. The stable release build checks for its absence.
- Up to two matching jobs, five download jobs and two finalization jobs can overlap, with at most nine admitted jobs. Device and network policy reduces concurrency as needed. A completed transfer frees its download stage before local processing.
- No measured physical-device throughput claim is made.

## Remaining verification
- Test public music discovery and lyrics against authorized live sources and multilingual known-recording fixtures.
- Validate ISRC-derived aliases and user-reviewed suggestions. ISRC alone does not guarantee a playable recording.
- Spotify playlist sync is user-initiated, public metadata only, and never deletes existing files. Batch metadata repair saves copies. Verify audio preservation and artwork on actual containers.
- Resume remains limited to eligible native single-format partials. Test interruption and restart, and broaden only with protocol-specific validation.
- Review GPL corresponding-source requirements and native-library compatibility before public release. Development APK uses a separate testing certificate; do not distribute as a stable update.
