# PocketPC Emu — Native Android (GitHub Actions Ready)

A PPSSPP-inspired **Android PC emulator shell & game library manager** written in Kotlin + AndroidX WebView (`WebViewAssetLoader`), packaged with a working **GitHub Actions APK workflow** (`.github/workflows/build-apk.yml`).

## What Works Out of the Box
- **Native Archive Installer (`.rar`, `.zip`, `.7z`, `.tar`, `.tar.gz`, `.tar.xz`, `.jsdos`, `.iso`, `.exe`)** using `junrar 7.6.1`, `ZipInputStream`, and `Apache Commons Compress 1.27.1` + `XZ 1.10` with Zip-Slip path traversal protection and real-time cancelable progress.
- **Executable & Binary Header Scanner** (`ExeAnalyzer.kt`): reads `MZ` / `PE\0\0` headers (`x86 PE32`, `x64 PE32+`, `ARM64`, classic DOS), locates `SETUP.EXE` / `CONFIG.EXE` Control Panels, detects DirectX/Vulkan DLL hints (`d3d8/9/11/12`, `ddraw`), and **auto-adapts the virtual controller** across 6 layouts (**Arcade, FPS, Racing, Strategy, Fighting, Keyboard**).
- **Flexible Storage (`StorageRepository.kt`)**: Internal app storage, external app folder, SAF folder linking (`OpenDocumentTree`), live `StatFs` telemetry, temp cache cleanup, and JSON backup export/import.
- **Display & Controls**: Default **16:9** aspect ratio + `4:3`, `3:2`, `16:10`, `original`, `stretch`, Pixelated/Smooth toggle, hardware Bluetooth/USB Gamepad forwarding, native haptic vibration, floating PC keyboard drawer, and per-game overrides.
- **Honest Modular Runtime Manager (`RuntimeManager.kt` + `ContainerLauncher.kt`)**: Scaffolds real DOSBox configs and Wine prefixes (`drive_c`, `dxvk.conf`, `container.json`) and launches installed ARM64 runtime packs via `ProcessBuilder` with live log streaming.

## Important Technical Note on Running Windows / Halo Games
This lightweight GitHub-ready APK template **does not bundle gigabytes of precompiled native binaries** (`Wine` / `Proton ARM64EC`, `Box64` / `FEX-Emu`, `DXVK` / `VKD3D`, `Turnip`, or `DOSBox-X`).
- Until you import ARM64 runtime packs in the **Cores** tab, launching a game prepares its config/prefix cleanly and displays an honest **Missing Pack** message in the console instead of faking gameplay.
- Expected pack directories under app `filesDir/runtimes/`:
  - `dosbox/` (`bin/dosbox-x` or `bin/dosbox`)
  - `wine/` (`bin/wine64` or `bin/wine`)
  - `translator/` (`bin/box64` or `bin/FEXLoader`)
  - `graphics/` (`d3d9.dll`, `d3d11.dll`, `d3d12.dll`)
  - `gpu/` (`turnip_icd.json` or `libvulkan_freedreno.so`)

## Build the APK on GitHub Actions (Zero Local Setup)
1. Unzip `pocketpc-emu-android-git.zip` and push the contents of `PocketPCEmu/` to a new GitHub repository (make sure `.github/workflows/build-apk.yml` sits at the repository root!).
2. Go to the **Actions** tab → select **Build PocketPC Emu Android APK** → click **Run workflow** (or push to `main`).
3. Download **`PocketPC-Emu-debug-apk`** from the workflow run Artifacts and install `app-debug.apk` on Android 8.0+ (`minSdk 26`).

## Build Configuration
- **AGP:** `8.7.3` | **Kotlin:** `2.0.21` | **Gradle:** `8.9` | **JDK:** `17`
- **SDK:** `minSdk = 26`, `compileSdk = 35`, `targetSdk = 35`
- Workflow uses `ubuntu-latest` pre-installed Android SDK (no `android-actions/setup-android@v3`) and `gradle/actions/setup-gradle@v4` with `validate-wrappers: false`.
