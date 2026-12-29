#!/usr/bin/env bash
set -euo pipefail

# Downloads verified open-source runtime packs directly into app/src/main/assets/
# during GitHub Actions APK compilation so every pack ships inside the single APK.
# Usage: BUNDLE_WINDOWS_PACKS=true BUNDLE_WINE=false bash scripts/fetch_runtime_packs.sh

BUNDLE_WINDOWS_PACKS="${BUNDLE_WINDOWS_PACKS:-true}"
BUNDLE_WINE="${BUNDLE_WINE:-false}"

DOS_DIR="app/src/main/assets/dos"
PACKS_DIR="app/src/main/assets/packs"
mkdir -p "$DOS_DIR" "$PACKS_DIR"

echo "==> [1/5] Downloading DOS Core (create-dosbox@7.4.6 / js-dos v7)"
DOS_BASE="https://cdn.jsdelivr.net/npm/create-dosbox@7.4.6/tasks/js-dos"
for f in js-dos.css js-dos.js wdosbox.js wdosbox.wasm emulators-ui-loader.png; do
  curl -fSL --retry 3 "$DOS_BASE/$f" -o "$DOS_DIR/$f"
done

DOS_WASM_SIZE=$(stat -c%s "$DOS_DIR/wdosbox.wasm")
DOS_WASM_SHA=$(sha256sum "$DOS_DIR/wdosbox.wasm" | awk '{print $1}')

DXVK_SIZE=0
DXVK_SHA=""
DXVK_ASSET=""
VKD3D_SIZE=0
VKD3D_SHA=""
BOX64_SIZE=0
BOX64_SHA=""
BOX64_ASSET=""
WINE_VERSION="optional"
WINE_SIZE=0
WINE_SHA=""
WINE_ASSET=""
WINE_STATUS="OPTIONAL (TOGGLE IN WORKFLOW)"

if [ "$BUNDLE_WINDOWS_PACKS" = "true" ]; then
  echo "==> [2/5] Downloading DXVK v1.10.3 (Mali-G77 MC9 recommended)"
  curl -fSL --retry 3 "https://github.com/doitsujin/dxvk/releases/download/v1.10.3/dxvk-1.10.3.tar.gz" -o "$PACKS_DIR/dxvk-1.10.3.tar.gz"
  DXVK_ASSET="packs/dxvk-1.10.3.tar.gz"
  DXVK_SIZE=$(stat -c%s "$PACKS_DIR/dxvk-1.10.3.tar.gz")
  DXVK_SHA=$(sha256sum "$PACKS_DIR/dxvk-1.10.3.tar.gz" | awk '{print $1}')

  echo "==> [3/5] Downloading VKD3D-Proton v3.2"
  curl -fSL --retry 3 "https://github.com/HansKristian-Work/vkd3d-proton/releases/download/v3.2/vkd3d-proton-3.2.tar.zst" -o "$PACKS_DIR/vkd3d-proton-3.2.tar.zst"
  VKD3D_SIZE=$(stat -c%s "$PACKS_DIR/vkd3d-proton-3.2.tar.zst")
  VKD3D_SHA=$(sha256sum "$PACKS_DIR/vkd3d-proton-3.2.tar.zst" | awk '{print $1}')

  echo "==> [4/5] Downloading Box64 v0.4.4 x86 guest libs bundle"
  curl -fSL --retry 3 "https://github.com/ptitSeb/box64/releases/download/v0.4.4/box64-bundle-x86-libs-v0.4.4.tar.gz" -o "$PACKS_DIR/box64-bundle-x86-libs-v0.4.4.tar.gz"
  BOX64_ASSET="packs/box64-bundle-x86-libs-v0.4.4.tar.gz"
  BOX64_SIZE=$(stat -c%s "$PACKS_DIR/box64-bundle-x86-libs-v0.4.4.tar.gz")
  BOX64_SHA=$(sha256sum "$PACKS_DIR/box64-bundle-x86-libs-v0.4.4.tar.gz" | awk '{print $1}')
fi

if [ "$BUNDLE_WINE" = "true" ]; then
  echo "==> [5/5] Resolving latest Kron4ek Wine-Builds WoW64 release"
  WINE_URL=$(python3 - <<'PY'
import json, urllib.request
req = urllib.request.Request(
    "https://api.github.com/repos/Kron4ek/Wine-Builds/releases/latest",
    headers={"User-Agent": "PocketPCEmu-CI"}
)
with urllib.request.urlopen(req, timeout=20) as r:
    data = json.load(r)
for a in data.get("assets", []):
    name = a.get("name", "")
    if name.endswith("-amd64-wow64.tar.xz"):
        print(a["browser_download_url"])
        break
PY
)
  if [ -n "$WINE_URL" ]; then
    WINE_FILE=$(basename "$WINE_URL")
    curl -fSL --retry 3 "$WINE_URL" -o "$PACKS_DIR/wine-amd64-wow64.tar.xz"
    WINE_VERSION="${WINE_FILE%.tar.xz}"
    WINE_ASSET="packs/wine-amd64-wow64.tar.xz"
    WINE_SIZE=$(stat -c%s "$PACKS_DIR/wine-amd64-wow64.tar.xz")
    WINE_SHA=$(sha256sum "$PACKS_DIR/wine-amd64-wow64.tar.xz" | awk '{print $1}')
    WINE_STATUS="STAGED IN APK"
  else
    WINE_STATUS="NOT FOUND"
  fi
fi

echo "==> Writing $PACKS_DIR/packs_manifest.json"
python3 - <<PY
import json
manifest = {
    "generatedBy": "scripts/fetch_runtime_packs.sh",
    "packs": [
        {
            "id": "dos",
            "name": "DOS Core (create-dosbox / js-dos v7)",
            "category": "MS-DOS",
            "version": "7.4.6",
            "status": "READY (BUILT-IN)",
            "assetPath": "dos/wdosbox.wasm",
            "sizeBytes": int("${DOS_WASM_SIZE}"),
            "sha256": "${DOS_WASM_SHA}",
            "runnableInApp": True,
            "notes": "Real single-threaded WASM DOSBox engine embedded offline in APK."
        },
        {
            "id": "windows",
            "name": "Windows Core (Kron4ek Wine WoW64)",
            "category": "Windows",
            "version": "${WINE_VERSION}",
            "status": "${WINE_STATUS}",
            "assetPath": "${WINE_ASSET}",
            "sizeBytes": int("${WINE_SIZE}"),
            "sha256": "${WINE_SHA}",
            "runnableInApp": False,
            "notes": "x86_64 Linux Wine archive. Android 15 blocks execve() from writable app storage; use Winlator v11.2+ for live Windows EXE execution."
        },
        {
            "id": "translator",
            "name": "CPU Translator Libs (Box64 x86 guest libs)",
            "category": "Translation",
            "version": "v0.4.4",
            "status": "STAGED IN APK" if "${BOX64_ASSET}" else "SKIPPED",
            "assetPath": "${BOX64_ASSET}",
            "sizeBytes": int("${BOX64_SIZE}"),
            "sha256": "${BOX64_SHA}",
            "runnableInApp": False,
            "notes": "Official ptitSeb/box64 x86 guest library bundle (ARM64 host translator binary requires Linux/PRoot container)."
        },
        {
            "id": "graphics",
            "name": "Graphics Wrappers (DXVK 1.10.3 + VKD3D-Proton 3.2)",
            "category": "Graphics",
            "version": "1.10.3 / 3.2",
            "status": "STAGED IN APK" if "${DXVK_ASSET}" else "SKIPPED",
            "assetPath": "${DXVK_ASSET}",
            "sizeBytes": int("${DXVK_SIZE}") + int("${VKD3D_SIZE}"),
            "sha256": "${DXVK_SHA}",
            "runnableInApp": False,
            "notes": "DXVK 1.10.3 (Mali-G77 MC9 recommended) + VKD3D-Proton 3.2 (${VKD3D_SIZE} bytes, sha256=${VKD3D_SHA})."
        },
        {
            "id": "gpu",
            "name": "GPU Driver Profile (Vortek / System Vulkan vs Turnip)",
            "category": "Vulkan",
            "version": "auto",
            "status": "AUTO PROFILE",
            "assetPath": "",
            "sizeBytes": 0,
            "sha256": "",
            "runnableInApp": False,
            "notes": "Motorola Edge 40 (Dimensity 8020 / Mali-G77 MC9) auto-selects System Vulkan / Vortek + DXVK 1.10.3 or WineD3D. Mesa Turnip is Adreno-only."
        }
    ]
}
with open("${PACKS_DIR}/packs_manifest.json", "w") as fp:
    json.dump(manifest, fp, indent=2)
PY

ls -lh "$DOS_DIR" "$PACKS_DIR"
