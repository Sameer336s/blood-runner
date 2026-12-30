# Blood Runner

An Android app that edits and runs [Blood](https://github.com/anomalyco/blood) `.blood` programs on the phone. It keeps a proot'd Ubuntu 24.04 rootfs, Clang 18 and the Blood 0.0.27 compiler inside the app's private storage.

Current release: **v4.9** (versionCode 14) · Website: **https://sameer336s.github.io/blood-runner/**

<p align="center">
  <a href="https://github.com/Sameer336s/blood-runner/releases/download/v4.9/blood-runner-v4.9.apk">
    <img alt="Download Blood Runner APK v4.9" src="https://img.shields.io/badge/Download%20APK-v4.9%20%C2%B7%20Android%208%2B%20arm64-2ea44f?style=for-the-badge&logo=android&logoColor=white">
  </a>
</p>

Also on the [Releases page](https://github.com/Sameer336s/blood-runner/releases/tag/v4.9).

## Features

- VS Code-style dark UI: title bar, activity bar (Explorer / Run / Setup), collapsible sidebar
- Multi-document tabbed code editor with Blood syntax highlighting, line numbers, current-line highlight and Undo/Redo
- Open `.blood` files from the device, or load the bundled examples
- Save (app workspace + opened file), Save as, Rename, Share, and automatic version History (30 versions, auto-saved while editing; restore any version)
- Runs the active file with the bundled Blood compiler and streams output live
- Interactive output: type program input with the keyboard, tap for terminal mouse-mode clicks, and Stop a running program
- Full-screen output mode (`⛶ Full`), larger adaptive output panel, and screen rotation / landscape adaptation
- Requests Android camera permission when code mentions camera/webcam or from RUN → Allow camera for output
- One-time setup downloads the Ubuntu base, installs Clang via apt, then installs Blood
- Live setup log showing every command's output
- Documents, open file names, shared URIs and History are preserved across launches

## Bundled Blood examples

- `assets/sample.blood` — bill splitter with failures and tests
- `assets/budget.blood` — expense/budget tracker app: categories, per-category totals, budget-overrun handling, formatted report and 5 tests

`budget.blood` can also be run standalone once the toolchain is installed:

```sh
blood run budget.blood
blood test            # inside a package with package.blood
```

## Fixes in this release

- **v4.4** — Setup failed with `E: Sub-process /usr/bin/dpkg returned an error code (100)` while installing Clang. Cause: `PROOT_NO_SECCOMP=1` makes proot/ptrace syscalls (`mkdir`, `getcwd`, `execve`) return `ENOSYS` on modern Android kernels. Removed it, along with `PROOT_VERBOSE` noise; removed the 300-second timeout for setup steps.
- **v4.5** — Setup could finish successfully, then report “not set up” and reinstall Blood on every run. Cause: Android's Java `File.exists()` cannot resolve guest-absolute symlinks (`/root/.blood/default -> /root/...`). Readiness now checks the real binary under `root/.blood/toolchains/v0.0.27/blood`, and new installs create relative symlinks.
- **v4.6** — The 147 MB Blood download aborted with `curl: (56) Recv failure`. It now retries up to 10 times, resumes partial files with `-C -`, uses `--retry-all-errors`, and starts with a clean temp directory.
- **v4.7** — Added full-screen/big output, rotation support, interactive keyboard/mouse output, camera permission request, code history with restore, Undo/Redo, Save/Save as/Rename/Share, and streamed program output with a Stop button.
- **v4.8** — Hardened startup: safe manifest orientation/config changes and a startup error screen that reports the stack trace if initialization fails.
- **v4.9** — Fixed the startup crash on launch (toolbar view type mismatch) and improved the startup crash screen.

## Setup / usage

1. Install `blood-runner-v4.9.apk` (Android 8.0+, arm64).
2. Open **SETUP** and tap **Download and set up**. Needs Wi-Fi; about 500 MB is downloaded into the app's private storage.
3. Open a `.blood` file or pick **Load sample** / **Load budget app** from Explorer.
4. Tap **▶ Run**. Use **⛶ Full** on the output header to make output fill the screen. Type in the input bar below the output to send a line to the running program; tap the output to focus the keyboard. Programs that enable terminal mouse reporting receive taps as mouse clicks.
5. Toolbar actions: Undo, Redo, Save (app workspace and the opened file), Save as, Rename, Share, History.

The app does not request storage permissions; files are opened/created through Android's document picker. Camera permission is requested only when needed or from the RUN sidebar.

## Building from source

Needs an Android SDK `android.jar` (API 28 in the original build), `aapt`, JDK 8+, `d8`, `zipalign` and `apksigner`:

```sh
aapt package -f -m -M AndroidManifest.xml -S res -I /path/to/android.jar -A assets -F build/base.apk -J build/gen
find src build/gen -name '*.java' > build/sources.txt
javac --release 8 -cp /path/to/android.jar -d build/classes @build/sources.txt
d8 --min-api 26 --output build build/classes/com/samir/bloodrunner/*.class
cp build/base.apk build/unsigned.apk
(cd build && aapt add unsigned.apk classes.dex)
zipalign -f 4 build/unsigned.apk build/aligned.apk
apksigner sign --ks your.keystore --out blood-runner.apk build/aligned.apk
```

The APK is signed with a private release key that is not included in this repository; rebuilding with your own key requires uninstalling an existing install first.

## Layout

- `src/com/samir/bloodrunner/MainActivity.java` — UI, tabs, run flow, document persistence
- `src/com/samir/bloodrunner/CodeEditor.java` — syntax-highlighted editor
- `src/com/samir/bloodrunner/Toolchain.java` — downloads Ubuntu rootfs/proot, installs Clang and Blood, runs programs
- `assets/proot`, `assets/loader`, `assets/fips` — bundled proot runtime
- `assets/sample.blood`, `assets/budget.blood` — example Blood programs
- `res/` — layout, drawables, colors, styles
- `blood-runner-v4.9.apk` — built release APK

## Credits

- [Blood language](https://github.com/anomalyco/blood) by anomalyco
- [proot](https://github.com/proot-me/proot) (GPL-2.0) and its loader
- Ubuntu Base 24.04 from Canonical
