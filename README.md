# Blood Runner

An Android app that edits and runs [Blood](https://github.com/anomalyco/blood) `.blood` programs on the phone. It keeps a proot'd Ubuntu 24.04 rootfs, Clang 18 and the Blood 0.0.27 compiler inside the app's private storage.

Current release: **v8.0** (versionCode 23) · Website: **https://sameer336s.github.io/blood-runner/**

<p align="center">
  <a href="https://github.com/Sameer336s/blood-runner/releases/download/v8.0/blood-runner-v8.0.apk">
    <img alt="Download Blood Runner APK v8.0" src="https://img.shields.io/badge/Download%20APK-v8.0%20%C2%B7%20Android%208%2B%20arm64-2ea44f?style=for-the-badge&logo=android&logoColor=white">
  </a>
</p>

Also on the [Releases page](https://github.com/Sameer336s/blood-runner/releases/tag/v8.0).

## Screenshots

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/welcome.jpg" width="150" alt="Welcome tab"><br>Welcome</td>
    <td align="center"><img src="docs/screenshots/editor.jpg" width="150" alt="Editor with syntax highlighting"><br>Editor</td>
    <td align="center"><img src="docs/screenshots/menu.jpg" width="150" alt="Overflow menu"><br>Menu</td>
    <td align="center"><img src="docs/screenshots/command-palette.jpg" width="150" alt="Command palette"><br>Command palette</td>
    <td align="center"><img src="docs/screenshots/files.jpg" width="150" alt="Files drawer"><br>Files</td>
    <td align="center"><img src="docs/screenshots/search-in-files.jpg" width="150" alt="Search in files"><br>Search in files</td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/terminal-output.jpg" width="150" alt="Program output in the terminal"><br>Run output</td>
    <td align="center"><img src="docs/screenshots/terminal-sessions.jpg" width="150" alt="Terminal sessions"><br>Terminal sessions</td>
    <td align="center"><img src="docs/screenshots/terminal-shell.jpg" width="150" alt="Shell commands in the terminal"><br>Shell command</td>
    <td align="center"><img src="docs/screenshots/recent-files.jpg" width="150" alt="Recent files"><br>Recent files</td>
    <td align="center"><img src="docs/screenshots/file-properties.jpg" width="150" alt="File properties"><br>File properties</td>
    <td align="center"><img src="docs/screenshots/command-palette-file.jpg" width="150" alt="File actions"><br>File actions</td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/ask-ai.jpg" width="150" alt="Ask AI"><br>Ask AI</td>
    <td align="center"><img src="docs/screenshots/settings.jpg" width="150" alt="Settings"><br>Settings</td>
    <td align="center"><img src="docs/screenshots/help.jpg" width="150" alt="Help"><br>Help</td>
    <td align="center"><img src="docs/screenshots/new-file.jpg" width="150" alt="New file"><br>New file</td>
    <td align="center"><img src="docs/screenshots/welcome-light.jpg" width="150" alt="Blood Light theme"><br>Blood Light theme</td>
    <td align="center"><img src="docs/screenshots/new-editor.jpg" width="150" alt="Blank editor"><br>New editor</td>
  </tr>
</table>

## v8.0 — Acode-style blood red UI

- Header + tabs + quick tools layout, side drawer (Files / Search / Terminal / Settings), Welcome tab, overflow menu and command palette
- Real "Open folder", find file, search in files, go to line, read only, drafts for unsaved text
- Terminal tab also runs shell commands inside the Linux toolchain when no program is running
- Themes: Blood Red, Blood Black, Blood Light
- Build note: the code uses lambdas; use d8 as below (the APK shipped with this release was built with a small ASM desugarer and dx)

The feature notes below this section describe older releases.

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
- **v5.0** — Typing no longer rebuilds every tab and the file list on each keystroke. Open files and the 30-version history live in app storage files instead of SharedPreferences; camera permission is asked only when the code mentions camera/webcam; Back warns about unsaved files; Android backup is off; bundled proot/loader are copied once per app version.
- **v5.1** — New **Blood** theme: near-black editor with crimson accents — blood-red status bar and accent, warm syntax colours, dark-red active tab, tinted borders and inputs.
- **v5.2** — Back no longer closes the app at once: an open sidebar closes first, unsaved files still ask, and a single back only shows “Press back again to exit” (a second back within 2 s leaves).
- **v6.0** — Mobile-first redesign: Home / Projects / Editor / Terminal / Settings screens with a bottom navigation bar; project cards and recent projects on Home; sticky Run bar, extra coding key row (brackets, arrows, tab, shift), font-size controls, find & replace, word suggestions, undo/redo; terminal screen with copy/clear/stop and stdin plus an expandable output sheet in the editor; optional AI assistant (your own OpenAI-compatible endpoint in Settings); Settings holds the toolchain setup, font size and AI settings.
- **v7.0** — Blood Red design system (#B51226 / #E31B3D on #09090B) with four themes (Blood Red, Midnight, Dracula, Light) picked in Settings; Home gets the logo, tagline, project search and recent runs; editor gets a file explorer drawer with folders (new file/folder, move, delete), word wrap, bracket matching, word wrap + auto-save + indentation + keyboard-row preferences; coding keyboard row follows the Acode layout (TAB, CTRL, ALT, SHIFT, {} () [] <> ; : = => / \\, arrows) with working CTRL/ALT menus; terminal has sessions, command history, red/green status; Preview button shows the live output sheet.
- **v7.1** — Acode-style cleanup: hamburger ☰ in the top bar opens the file explorer (the Files toolbar button is gone), the editor toolbar keeps only Undo / Redo / Save / Find / Preview / AI plus one ⋯ menu (Save as, Rename, Share, History); the dead language chip on Home is removed; terminal Sessions now really switches between the outputs of past runs.
- **v7.2** — UI polish pass: one heading style for every section (11 sp, letter-spaced, accent colour), consistent 16 dp screen padding and card spacing, the font-size card merged into Editor preferences (fewer containers), one icon set in the explorer (▸ for folders, plain indented names for files, no emoji), ripple feedback on every button, and the bottom navigation hides while the keyboard is open.
- **v7.3** — Less generic look: section headings are plain sentence case (no letter-spaced uppercase), cards and secondary buttons are flat (no borders), the bottom bar uses icon + label tabs (file, play, terminal, settings icons) instead of text only, and the home tagline is muted.
- **v8.0** — Acode-style blood red UI: header, tabs and quick tools, a side drawer (Files / Search / Terminal / Settings), Welcome tab, overflow menu and command palette; real Open folder, find file, search in files, go to line, read-only mode and drafts for unsaved text; the terminal tab also runs shell commands inside the Linux toolchain; Blood Red, Blood Black and Blood Light themes.

## Setup / usage

1. Install `blood-runner-v8.0.apk` (Android 8.0+, arm64).
2. Open the **Settings** tab (bottom bar) and tap **Download and set up**. Needs Wi-Fi; about 500 MB is downloaded into the app's private storage.
3. Open a `.blood` file from **Projects → Open**, or start a new one from **Home → New project**.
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
- `blood-runner-v8.0.apk` — built release APK

## Credits

- [Blood language](https://github.com/anomalyco/blood) by anomalyco
- [proot](https://github.com/proot-me/proot) (GPL-2.0) and its loader
- Ubuntu Base 24.04 from Canonical
