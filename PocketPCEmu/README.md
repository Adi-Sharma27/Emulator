# PocketPC Emu — Native Android (Offline MS-DOS + GitHub Actions Ready)

A PPSSPP-inspired **Android PC emulator shell & game library manager** written in Kotlin + AndroidX WebView (`WebViewAssetLoader`), now bundling an **offline `js-dos` v8.5.4 WebAssembly MS-DOS engine** at CI build time alongside a **fixed GitHub Actions APK workflow** (`.github/workflows/build-apk.yml`).

## What Works Out of the Box
- **Offline MS-DOS Gameplay & Saves (`js-dos` v8.5.4 / `emulators` v8.5.3)**:
  - During the GitHub Actions build, `js-dos.js`, `js-dos.css`, `emulators.js`, `wdosbox.js`, `wdosbox.wasm`, `wlibzip.js`, and `wlibzip.wasm` (plus `wdosbox-x.*`) are bundled directly into `app/src/main/assets/www/jsdos/`.
  - `DosBundlePacker.kt` converts extracted `.rar`/`.zip`/`.7z`/`.tar` DOS game folders (up to 150 MB) into standard `.jsdos` bundles with `.jsdos/dosbox.conf`, automatically stripping a single common top-level wrapper folder so files mount cleanly at `C:\`.
  - `dos-player.html` saves disk changes via `ci.persist()` into `filesDir/saves/<gameId>.changes.jsdos` and reloads them automatically on next launch (with a **Reset Save** option in the game's **Edit** modal).
- **Native Archive Installer** (`.rar`, `.zip`, `.7z`, `.tar`, `.tar.gz`, `.tar.xz`, `.jsdos`, `.iso`, `.exe`) using `junrar 7.6.1`, `ZipInputStream`, and `Apache Commons Compress 1.27.1` + `XZ 1.10` with Zip-Slip protection.
- **Executable & Binary Header Scanner** (`ExeAnalyzer.kt`): reads `MZ` / `PE\0\0` headers (`x86 PE32`, `x64 PE32+`, `ARM64`, classic DOS), locates `SETUP.EXE` / `CONFIG.EXE`, detects DirectX/Vulkan DLL hints, and auto-adapts controller layouts.
- **Flexible Storage (`StorageRepository.kt`)**: internal/external app storage, SAF folder linking, live `StatFs` stats, temp cache cleanup, and JSON backup export/import.

## Honest Status on Heavy 3D Windows Games
- **Classic MS-DOS games** run offline right inside this APK with zero external downloads.
- **Windows PE32/PE64 DirectX 8/9/11/12 games** are **not** executable by importing runtime packs inside this APK: Android 15 (API 35) enforces W^X and blocks executing unpacked native Linux binaries (`Wine`, `Box64`, `FEX-Emu`) from writable app storage (`filesDir`). For heavy 3D Windows titles on ARM phones (including Mali GPUs such as MediaTek Dimensity 8020, which need **Vortek** rather than Adreno-only **Turnip**), use a dedicated native container app such as **Winlator**.

## GitHub Actions Fixes Included
1. **Auto-detects Gradle root** (`settings.gradle.kts` / `settings.gradle`) whether the project files sit at repo root or inside `PocketPCEmu/`.
2. **Bundles offline `js-dos@8.5.4`** via Node.js 20 before compiling the APK.
3. **Google Maven Central mirror init script** redirects `repo.maven.apache.org` through `https://maven-central.storage-download.googleapis.com/maven2/` (with fallback) to avoid Maven Central HTTP `429 Too Many Requests` on shared GitHub runners.

## Build the APK on GitHub Actions (Zero Local Setup)
1. Unzip `package.zip` and push the contents of `PocketPCEmu/` to your GitHub repository (keep `.github/workflows/build-apk.yml` at the repository root so GitHub triggers it).
2. Open the **Actions** tab → select **Build PocketPC Emu Android APK** → click **Run workflow**.
3. Download **`PocketPC-Emu-debug-apk`** from the workflow run Artifacts and install `app-debug.apk`.

## Licensing Note
`js-dos` v8 and its bundled DOSBox / DOSBox-X WebAssembly builds are licensed under **GPL-2.0**. Keep that in mind if distributing built APKs publicly.

## Build Configuration
- **AGP:** `8.7.3` | **Kotlin:** `2.0.21` | **Gradle:** `8.9` | **JDK:** `17` | **Node.js (CI asset step):** `20`
- **SDK:** `minSdk = 26`, `compileSdk = 35`, `targetSdk = 35`
