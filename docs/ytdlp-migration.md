# Removing the GPL dependency: yt-dlp on a bundled CPython

This branch replaces `youtubedl-android 0.18.1` (GPL-3.0) and its GPL FFmpeg build with:

| what | license | where it comes from |
| --- | --- | --- |
| yt-dlp | Unlicense | official yt-dlp release, run as a Python script |
| CPython | PSF-2.0 | built by `scripts/build-cpython-android.sh` |
| QuickJS (quickjs-ng) | MIT | built by `scripts/build-quickjs-android.sh` |
| FFmpeg / ffprobe | LGPL-2.1-or-later | built by `scripts/build-ffmpeg-lgpl.sh`, GPL components disabled |

Nothing GPL-3.0 is linked into the app any more, so the app can be distributed closed source.

The launcher itself is not in this repository any more. It lives in its own public repository,
[ytdlp-android-kit](https://github.com/ziadyahyazakaria-ux/ytdlp-android-kit), as an Android library module, and this app consumes it as a Gradle
composite build. The library owns the Kotlin launcher, the CPython runtime, the bundled yt-dlp
release, QuickJS, the LGPL FFmpeg build and the three build scripts; the app only calls its API.

## What changed in the code

- `settings.gradle.kts` includes the launcher repository as a composite build and substitutes
  `com.example:ytdlp-launcher` with its `:launcher` project. The path comes from the
  `ytdlpLauncherDir` Gradle property and defaults to `../ytdlp-android-kit`.
- `app/build.gradle.kts` depends on `com.example:ytdlp-launcher` and no longer mentions
  youtubedl-android. `gradle/libs.versions.toml` lost the two GPL entries.
- `engine/YtDlpDownloadEngine.kt` calls the library's `YtDlp` object instead of `YoutubeDL`:
  `initialize()`, `version()`, `extractInfo()`, `download()` with the same progress callback
  shape, and `cancel()` for pause and cancel. Its public behaviour is unchanged: same progress
  events, same retry and fallback paths, same error codes, same pause/cancel semantics.
- `core/AppError.kt` maps the library's `YtDlpException` with kind `RUNTIME_UNAVAILABLE` to
  `ENGINE_INCOMPATIBLE`, which is the code a missing runtime produced before.
- `media/FfmpegMediaMerger.kt` lost the three `FFmpeg.getInstance().init()` calls and the
  `youtubedl-android/packages` entries in `LD_LIBRARY_PATH`. It already ran the binaries
  itself, so nothing else changed.
- The app's own `engine/ytdlp/` package and its `assets/python` and `assets/ytdlp` copies are
  deleted; those files now live in the library, which merges them into the APK.

## Why the binaries are packaged the way they are

Android 10+ will not exec a file that lives in the app's data directory, and it will not
`dlopen` one either. The only directory an app may exec from is its native library directory,
which is populated from the library's `jniLibs/<abi>/` directory and only accepts files named
`lib*.so`. That is why every executable here is named `lib*.so`:

```
ytdlp-android-kit/launcher/src/main/jniLibs/<abi>/
  libpython3.12.so      CPython interpreter library
  libpython3_exec.so    the `python` entry point (a PIE executable, see native/python-launcher)
  libqjs.so             QuickJS CLI, for yt-dlp's YouTube challenges
  libffmpeg.so          LGPL FFmpeg CLI
  libffprobe.so         LGPL ffprobe CLI
```

`android:extractNativeLibs="true"` in `AndroidManifest.xml` and
`packaging { jniLibs { useLegacyPackaging = true } }` in `app/build.gradle.kts` are both
required: without them the libraries stay compressed inside the APK and cannot be executed.
Both were already set in this project.

The standard library and the yt-dlp script are data, not code, so they ship as assets and are
unpacked into app storage on first launch:

```
ytdlp-android-kit/launcher/src/main/assets/python/lib/python312.zip   standard library
ytdlp-android-kit/launcher/src/main/assets/ytdlp/yt-dlp               yt-dlp release
```

They are the library's assets, so they merge into this APK with no copy kept here.

At runtime the layout is:

```
files/python-runtime/     unpacked assets/python, PYTHONHOME points here
files/ytdlp-bundled/      unpacked assets/ytdlp
files/ytdlp-bin/          ffmpeg / ffprobe symlinks, so yt-dlp finds them by name
files/ytdlp-work/         working directory and HOME for child processes
noBackupFilesDir/youtubedl-android/yt-dlp/yt-dlp   runtime-updated yt-dlp, preferred when present
```

The last path is unchanged on purpose: `OfficialComponentUpdateManager` already downloads
official yt-dlp releases there with SHA-256 verification and rollback, and the launcher reads
that file first. The update, verification and rollback flow needs no changes at all.

## What you have to build yourself

These were not built here: this environment has no Android NDK and cannot run a cross
compilation. Each script below is a starting point that pins the versions and the flags; run
them on a Linux or macOS machine with the NDK installed and adjust if a dependency moves.

```bash
# Clone the two repositories next to each other first:
#   workspace/LOADERS  and  workspace/ytdlp-android-kit

export ANDROID_NDK_HOME=$HOME/Android/Sdk/ndk/27.0.12077973   # r26 or newer
cd ../ytdlp-android-kit

# The scripts were added through the web UI, so they arrive without the executable bit.
# Either run them with bash as below, or `chmod +x scripts/*.sh` once.

# 1. CPython + standard library + yt-dlp release (writes the library's jniLibs and assets)
bash scripts/build-cpython-android.sh

# 2. QuickJS
bash scripts/build-quickjs-android.sh

# 3. LGPL-only FFmpeg
bash scripts/build-ffmpeg-lgpl.sh

# 4. Build the app, which builds the library as part of the composite build
cd ../LOADERS && ./gradlew :app:assembleDebug
```

Each script builds for `arm64-v8a` and `x86_64` because those are the two ABIs in
`abiFilters`. Add `arm64-v8a`-only or extra ABIs with `ABIS="arm64-v8a armeabi-v7a"`.

Notes that will save you time:

- **OpenSSL is not optional.** CPython's `ssl` module is what lets yt-dlp speak HTTPS, so the
  CPython script builds OpenSSL statically first and passes `--with-openssl`.
- **16 KB pages.** Every native build here passes `-Wl,-z,max-page-size=16384`, which Android
  15+ devices with 16 KB pages require. Drop it and those devices refuse to load the libs.
- **sqlite3 is not built.** yt-dlp only needs it for `--cookies-from-browser`. If you want
  browser cookies, add sqlite to the CPython build and re-run it.
- **The binaries are big.** Expect roughly 25-40 MB per ABI for the interpreter plus the
  standard library, and 15-25 MB per ABI for FFmpeg. Commit `jniLibs/` if you want
  `./gradlew` to work from a fresh clone, or build them in CI before `assembleRelease`.
- **LGPL and static linking.** FFmpeg is linked statically because that is the only packaging
  Android allows (see above). LGPL-2.1 section 6 asks that you make relinking against a
  modified FFmpeg possible: `build-ffmpeg-lgpl.sh` writes `build/ffmpeg-<abi>-objects.tar.gz`
  with the object files. Ship that archive (or the build) with the app, next to the pinned
  FFmpeg and LAME versions from the script.

## Checking it on a device

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk

# the interpreter runs at all
adb shell run-as com.aistudio.loaders.vmpkqz \
  /data/app/*/com.aistudio.loaders.vmpkqz-*/lib/arm64/libpython3_exec.so --version

# the app's own view of the engine, in the app: Settings > engine info should show a yt-dlp
# version and no init error, and the diagnostics log should contain "Runtime ready"

# a real extraction and download: paste a YouTube link on the home screen, wait for the
# format sheet, download 720p and confirm the merged file plays with audio
```

The three things most likely to need a tweak, in order:

1. **YouTube extraction.** yt-dlp now needs an external JavaScript runtime for YouTube's
   signature challenges. `YtDlpRuntime` passes `--js-runtimes quickjs:<libqjs.so>` and the app
   still passes `--remote-components ejs:github`. If YouTube extraction fails with a
   challenge or "nsig" error, check the QuickJS build first, then try adding
   `--js-runtimes node:<path>` if you would rather bundle Node.
2. **FFmpeg discovery.** yt-dlp looks for programs named `ffmpeg`/`ffprobe`, but Android only
   packages `lib*.so`. `YtDlpRuntime` creates symlinks named `ffmpeg`/`ffprobe` in
   `files/ytdlp-bin/` pointing at the native library directory and passes
   `--ffmpeg-location` there. If a merge fails with "ffmpeg not found", that symlink is what
   to check; the app's own `FfmpegMediaMerger` still merges unmerged streams as a fallback.
3. **Progress numbers.** Progress comes from
   `--progress-template "__LOADERS_PROGRESS__|..."`, which the runner turns back into the
   `[download] 45.2% of 1.20GiB at 2.34MiB/s ETA 00:03:12` shape the engine already parses.
   The notification's percentage, size, speed and ETA come from there. If a number looks
   wrong, that template is the place to look.

## Unit tests

The JVM/Robolectric tests that construct `YtDlpDownloadEngine` still compile: the engine builds
the launcher itself from the application context, so no test has to pass one. Tests that
expected `initialize()` to succeed will see `ENGINE_INCOMPATIBLE` unless the packaged runtime is
present, because there is no `youtubedl-android` to initialise any more. Run
`./gradlew :app:testDebugUnitTest` and assert on the failure path they now take.

## Things I picked that you may want to change

- **Progress reporting** stays exactly as before (percent, bytes, speed, ETA, MERGING state),
  fed from yt-dlp's progress template rather than from the wrapper's parser.
- **Timeouts**: 180 s for a metadata extraction, 20 s for `--version`, 2 s grace before a
  paused/cancelled process is force-killed.
- **`wrapperVersion`** in `EngineInfo` is now `"python-process"` and `ffmpegVersion` is
  `"lgpl-bundled"`, because the numbers they used to report belonged to youtubedl-android.
- **Licence screen** now lists CPython, yt-dlp, yt-dlp-ejs, QuickJS and LGPL FFmpeg.
- `OfficialComponentUpdateManager` still shows a component card named "youtubedl-android" with
  the old repository link. It is left untouched because it also owns the runtime yt-dlp update
  path, which still works exactly as before; the card is cosmetic and can be renamed to
  "CPython runtime" whenever you like.
- `platform-compatibility.md` and `metadata.json` still describe the old engine stack. Same
  reason: documentation only, not touched here.
