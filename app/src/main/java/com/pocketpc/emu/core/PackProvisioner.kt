package com.pocketpc.emu.core

import android.content.Context
import com.pocketpc.emu.model.PackInfo
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/**
 * Auto-provisions all packs bundled inside app/src/main/assets/packs/ and assets/dos/
 * on first launch so there is no Cores tab and zero manual "Import Pack" step.
 */
object PackProvisioner {

    private const val MANIFEST_ASSET = "packs/packs_manifest.json"
    private const val PROVISION_MARKER = ".provisioned_v2"

    fun provisionIfNeeded(
        context: Context,
        onProgress: (String, String) -> Unit
    ): List<PackInfo> {
        val packsDir = File(context.filesDir, "runtime_packs").apply { mkdirs() }
        val marker = File(packsDir, PROVISION_MARKER)
        val packs = readManifest(context)

        val dosReady = hasAsset(context, "dos/wdosbox.wasm") && hasAsset(context, "dos/js-dos.js")
        if (!marker.exists()) {
            onProgress("Setting up pre-installed packs", "Checking bundled runtimes...")
            for (pack in packs) {
                if (pack.assetPath.isNotBlank() && hasAsset(context, pack.assetPath)) {
                    val outFile = File(packsDir, pack.assetPath.substringAfterLast('/'))
                    if (!outFile.exists() || outFile.length() == 0L) {
                        onProgress("Installing ${pack.name}", "Extracting ${pack.version}...")
                        copyAsset(context, pack.assetPath, outFile)
                    }
                }
            }
            val profileFile = File(packsDir, "gpu_profile.txt")
            val gpu = DeviceProfiler.inspect(context)
            profileFile.writeText(
                buildString {
                    appendLine("device=${gpu.model}")
                    appendLine("android=${gpu.androidVersion}")
                    appendLine("driver=${gpu.recommendedDriver}")
                    appendLine("dx_wrapper=${gpu.recommendedDxWrapper}")
                    appendLine("dos_builtin=$dosReady")
                }
            )
            marker.writeText(System.currentTimeMillis().toString())
        }

        // Refresh live status accurately based on actual bundled/native files
        return packs.map { pack ->
            val assetPresent = pack.assetPath.isNotBlank() && hasAsset(context, pack.assetPath)
            val stagedFile = if (pack.assetPath.isNotBlank()) {
                File(packsDir, pack.assetPath.substringAfterLast('/'))
            } else {
                null
            }
            val nativeReady = when (pack.id) {
                "dos" -> dosReady
                "windows" -> File(context.applicationInfo.nativeLibraryDir, "libwine.so").exists()
                "translator" -> File(context.applicationInfo.nativeLibraryDir, "libbox64.so").exists()
                else -> false
            }
            val finalStatus = when {
                pack.id == "dos" && dosReady -> "READY (BUILT-IN)"
                pack.id == "gpu" -> "AUTO PROFILE"
                nativeReady -> "READY (NATIVE)"
                assetPresent && stagedFile?.exists() == true -> "STAGED IN APK"
                pack.status.isNotBlank() -> pack.status
                else -> "BUILD WITH CI"
            }
            pack.copy(
                status = finalStatus,
                runnableInApp = (pack.id == "dos" && dosReady) || nativeReady,
                sizeBytes = stagedFile?.takeIf { it.exists() }?.length() ?: pack.sizeBytes
            )
        }
    }

    fun isDosEngineReady(context: Context): Boolean {
        return hasAsset(context, "dos/wdosbox.wasm") && hasAsset(context, "dos/js-dos.js")
    }

    fun hasNativeWine(context: Context): Boolean {
        val dir = context.applicationInfo.nativeLibraryDir
        return File(dir, "libwine.so").exists() && File(dir, "libbox64.so").exists()
    }

    fun readManifest(context: Context): List<PackInfo> {
        return try {
            val raw = context.assets.open(MANIFEST_ASSET).bufferedReader().use { it.readText() }
            val json = JSONObject(raw)
            val arr = json.optJSONArray("packs") ?: return emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        PackInfo(
                            id = obj.optString("id"),
                            name = obj.optString("name"),
                            category = obj.optString("category"),
                            version = obj.optString("version", "bundled"),
                            status = obj.optString("status", "BUNDLED"),
                            assetPath = obj.optString("assetPath", ""),
                            sizeBytes = obj.optLong("sizeBytes", 0L),
                            sha256 = obj.optString("sha256", ""),
                            runnableInApp = obj.optBoolean("runnableInApp", false),
                            notes = obj.optString("notes", "")
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun hasAsset(context: Context, path: String): Boolean {
        val parent = path.substringBeforeLast('/', "")
        val name = path.substringAfterLast('/')
        return try {
            context.assets.list(parent)?.contains(name) == true
        } catch (_: Exception) {
            false
        }
    }

    private fun copyAsset(context: Context, assetPath: String, outFile: File) {
        outFile.parentFile?.mkdirs()
        context.assets.open(assetPath).use { input ->
            FileOutputStream(outFile).use { output ->
                input.copyTo(output, bufferSize = 64 * 1024)
            }
        }
    }
}
