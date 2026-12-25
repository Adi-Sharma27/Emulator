# PocketPC Emu v2 (No Cores Tab + Pre-Installed Pack Bundler)

## What changed
1. **Removed the `Cores` tab completely** — UI now has only **Recent**, **Games**, and **Settings** (matching the dark navy layout). No more `MISSING PACK` warnings or `Import Pack` prompts.
2. **Pre-installed runtime packs via GitHub Actions** (`scripts/fetch_runtime_packs.sh`):
   - **DOS Core (`create-dosbox@7.4.6` / js-dos v7)**: real WASM engine (`wdosbox.wasm`, `wdosbox.js`, `js-dos.js`, `js-dos.css`) embedded offline inside the APK. **MS-DOS games extract and play directly in-app with touch controls.**
   - **Graphics Wrappers**: real **DXVK v1.10.3** (`doitsujin/dxvk`, chosen for Motorola Edge 40 / Mali-G77 MC9 compatibility) and **VKD3D-Proton v3.2** (`HansKristian-Work/vkd3d-proton`) downloaded at build time and staged inside the APK.
   - **CPU Translator Support Libs**: real **Box64 v0.4.4** x86 guest libs bundle (`ptitSeb/box64`).
   - **Optional Wine Archive**: workflow dispatch option `bundle_wine=true` downloads the latest `Kron4ek/Wine-Builds` `*-amd64-wow64.tar.xz` archive into `assets/packs/`.
3. **Fixed "game import failed"**:
   - SAF-safe streaming extraction (`contentResolver.openInputStream(uri)`) for `.zip`, `.rar` (up to RAR7 via `junrar:8.1.2`), `.7z`, `.tar`, `.tar.gz`/`.tgz`, `.tar.xz`/`.txz`, `.tar.bz2`, and `.jsdos`.
   - Checks free storage space before unpacking and blocks Zip Slip paths.
   - Separates **import success** from **launch compatibility** — Windows PE32/PE64 `.exe` archives always import into `Games` without throwing a generic failure.
   - Shows the **exact Java/Kotlin exception class and message** (plus logs it under Settings → Last Import Diagnostics) if an archive is corrupt or password-protected.
4. **Hardware-aware GPU profile (Motorola Edge 40 · Android 15)**:
   - Motorola Edge 40 runs **MediaTek Dimensity 8020 (MT6891)** with **ARM Mali-G77 MC9**.
   - **Mesa Turnip is Adreno-only** and does not work on Mali-G77. The app automatically selects **System Vulkan / Vortek + DXVK 1.10.3** (or **WineD3D** for DX9).

## Important technical limit for Windows 3D games (e.g., Halo 1)
Staging Linux `.tar.gz`/`.tar.xz`/`.tar.zst` archives (Wine, DXVK, Box64 guest libs) inside `assets/packs/` **does not by itself run Windows 3D `.exe` games inside PocketPC Emu on Android 15**, because:
- Android 15 blocks `execve()` on binaries placed in writable app storage.
- Running Windows PC games natively on ARM64 Android requires a full compiled **PRoot/glibc container + X11/Lorie display server + Vortek/ALSA bridge + ARM64 Box64 host binary** inside the APK (like **Winlator v11.2**, ~150 MB APK on `github.com/brunodev85/winlator/releases`).

For Windows PE games, PocketPC Emu extracts the archive cleanly, detects 32-bit/64-bit & DirectX version, copies the exact `.exe` path + recommended Mali-G77 settings to your clipboard, and launches **Winlator** (`com.winlator` / `com.winlator.cmod`) in one tap if installed.

## How to build the APK on GitHub Actions
1. Extract `package.zip` and push the contents of `PocketPCEmu/` to the **root** of your GitHub repository (so `settings.gradle.kts`, `build.gradle.kts`, `app/`, `scripts/`, and `.github/` sit at the repo root).
2. Go to **Actions → Build PocketPC Emu APK → Run workflow**.
   - Leave `bundle_windows_packs = true` (default) to bundle DOS Core + DXVK 1.10.3 + VKD3D-Proton 3.2 + Box64 v0.4.4 guest libs inside the APK.
   - Set `bundle_wine = true` only if you also want the large Kron4ek Wine WoW64 Linux archive staged inside the same APK.
3. Download **`PocketPC-Emu-debug-apk`** from the workflow run artifacts and install `app-debug.apk`.
