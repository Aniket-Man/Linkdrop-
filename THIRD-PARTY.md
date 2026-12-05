# Third-party components

| Component | Bundled version or origin | Upstream |
| --- | --- | --- |
| yt-dlp and bundled Python packages, including yt-dlp-ejs | Official 2026.11.23 standalone Python zip application | https://github.com/yt-dlp/yt-dlp/releases/tag/2026.11.23 |
| Android CPython, QuickJS, FFmpeg, FFprobe and their native libraries | Native files from the 0.18.1 library and ffmpeg AARs | https://github.com/yausername/youtubedl-android/tree/0.18.1 |
| DM Sans | Google Fonts variable font | https://github.com/google/fonts/tree/main/ofl/dmsans |

The runtime archives and the upstream yt-dlp executable retain their bundled license and attribution material. The source for the Android packaging, links to the native projects and build instructions are available in the upstream Android repository, including BUILD_PYTHON.md and BUILD_FFMPEG.md. The Maven coordinates and hashes used for this exact build are in tools/build.py. The font license is in app/src/main/assets/FONT-LICENSE.txt.

Mutagen 1.47.0 (GPL-2.0-or-later) is bundled unmodified as a checksum-pinned Python wheel; its license notices remain inside the wheel. Source and licensing: https://github.com/quodlibet/mutagen/tree/release-1.47.0 ; exact source distribution: https://files.pythonhosted.org/packages/81/e6/64bc71b74eef4b68e61eb921dcf72dabd9e4ec4af1e11891bbd312ccbb77/mutagen-1.47.0.tar.gz .
