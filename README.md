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
