# Third-party components

| Component | Bundled version or origin | Upstream |
| --- | --- | --- |
| yt-dlp and bundled Python packages, including yt-dlp-ejs | Official 2026.11.23 standalone Python zip application | https://github.com/yt-dlp/yt-dlp/releases/tag/2026.11.23 |
| Android CPython, QuickJS, FFmpeg, FFprobe and their native libraries | Native files from the 0.18.1 library and ffmpeg AARs | https://github.com/yausername/youtubedl-android/tree/0.18.1 |
| DM Sans | Google Fonts variable font | https://github.com/google/fonts/tree/main/ofl/dmsans |

The runtime archives and the upstream yt-dlp executable retain their bundled license and attribution material. The source for the Android packaging, links to the native projects and build instructions are available in the upstream Android repository, including BUILD_PYTHON.md and BUILD_FFMPEG.md. The Maven coordinates and hashes used for this exact build are in tools/build.py. The font license is in app/src/main/assets/FONT-LICENSE.txt.

Mutagen 1.47.0 (GPL-2.0-or-later) is bundled unmodified as a checksum-pinned Python wheel; its license notices remain inside the wheel. Source and licensing: https://github.com/quodlibet/mutagen/tree/release-1.47.0 ; exact source distribution: https://files.pythonhosted.org/packages/81/e6/64bc71b74eef4b68e61eb921dcf72dabd9e4ec4af1e11891bbd312ccbb77/mutagen-1.47.0.tar.gz .

The development branch adds gallery-dl 1.32.22 (GPL-2.0-only), invoked as a separate process with requests, urllib3, certifi, idna and charset-normalizer. Unmodified pure-Python wheel contents and their notices are included in gallery-runtime.zip. Pinned wheel hashes are in tools/gallery-requirements.txt. Upstream source: https://pypi.org/project/gallery-dl/1.32.22/ ; source archive SHA256 4f5aa4ce08a192783bae93c97107faf93541a39b5780a979ea6a2e4793f4bc91. Review redistribution requirements before publishing.

YouTube Music public catalogue lookup uses ytmusicapi 1.12.4 (MIT), bundled unmodified with its license from the hash-pinned wheel in tools/gallery-requirements.txt. Upstream: https://github.com/sigma67/ytmusicapi ; https://pypi.org/project/ytmusicapi/1.12.4/. No account, authentication token or private library data is required for public catalogue search. The interface is unofficial and may change.

RapidFuzz 3.14.3 (MIT): original pure-Python modules and LICENSE from the hash-pinned PyPI source archive are included in gallery-runtime.zip. No foreign native libraries are shipped. Source: https://pypi.org/project/RapidFuzz/3.14.3/ ; https://github.com/rapidfuzz/RapidFuzz .

aria2 1.37.0 official ARM64 Android executable (GPL-2.0-or-later with OpenSSL exception) is bundled unmodified in ARM64 development builds; COPYING, LICENSE.OpenSSL, AUTHORS and README.android are retained. Source, release files and build instructions: https://github.com/aria2/aria2/tree/release-1.37.0 and https://github.com/aria2/aria2/releases/tag/release-1.37.0. The official archive and extracted executable digests were recorded by the read-only engine monitor before pinning. Review corresponding source redistribution and native compatibility before public release.

The yt-dlp pin is updated to 2026.12.06, using the upstream release asset SHA-256. Upstream: https://github.com/yt-dlp/yt-dlp/releases/tag/2026.12.06.
