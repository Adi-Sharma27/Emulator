package com.pocketpc.emu.runtime

import android.content.Context
import com.pocketpc.emu.model.RuntimePackStatus
import com.pocketpc.emu.storage.StorageRepository
import org.json.JSONObject
import java.io.File

class RuntimeManager(
    private val context: Context,
    private val storage: StorageRepository
) {

    data class PackSpec(
        val id: String,
        val name: String,
        val category: String,
        val description: String,
        val candidateBins: List<String>
    )

    private val specs = listOf(
        PackSpec(
            id = "dosbox",
            name = "DOS Core (js-dos v8 Offline)",
            category = "MS-DOS",
            description = "Built directly into this APK via WebAssembly. Plays and saves classic .rar/.zip/.7z/.jsdos MS-DOS games offline with zero downloads.",
            candidateBins = listOf("bin/dosbox-x", "bin/dosbox", "dosbox-x", "dosbox")
        ),
        PackSpec(
            id = "wine",
            name = "Windows Core (Wine / Proton ARM64EC)",
            category = "Windows",
            description = "Not bundled. Android 15 W^X blocks executing imported native Linux binaries from writable app data. Use a dedicated native container app (e.g., Winlator) for heavy 3D Windows titles.",
            candidateBins = listOf("bin/wine64", "bin/wine", "usr/bin/wine64", "usr/bin/wine")
        ),
        PackSpec(
            id = "translator",
            name = "CPU Translator (Box64 / FEX-Emu)",
            category = "Translation",
            description = "Required only for x86/x86_64 Windows PE executables alongside Wine; not executable via runtime pack import on Android 15.",
            candidateBins = listOf("bin/box64", "box64", "bin/FEXLoader", "FEXLoader")
        ),
        PackSpec(
            id = "graphics",
            name = "Graphics Wrapper (DXVK / VKD3D / WineD3D)",
            category = "Graphics",
            description = "DirectX-to-Vulkan translation DLLs used by native Windows containers (Wine/Winlator).",
            candidateBins = listOf("dxvk/x64/d3d9.dll", "d3d9.dll", "d3d11.dll", "vkd3d/d3d12.dll")
        ),
        PackSpec(
            id = "gpu",
            name = "GPU Driver (Turnip / Vortek ICD)",
            category = "Vulkan",
            description = "Hardware Vulkan ICD driver (Turnip requires Qualcomm Adreno; Mali GPUs such as Dimensity 8020 require Vortek inside a native container app).",
            candidateBins = listOf("turnip_icd.json", "vortek_icd.json", "libvulkan_freedreno.so")
        )
    )

    fun isBundledDosAvailable(): Boolean {
        return runCatching {
            val emuFiles = context.assets.list("www/jsdos/emulators") ?: emptyArray()
            val rootFiles = context.assets.list("www/jsdos") ?: emptyArray()
            emuFiles.contains("wdosbox.wasm") &&
                emuFiles.contains("wdosbox.js") &&
                emuFiles.contains("wlibzip.wasm") &&
                rootFiles.contains("js-dos.js")
        }.getOrDefault(false)
    }

    private fun readBundledDosVersion(): String {
        return runCatching {
            context.assets.open("www/jsdos/version.txt").bufferedReader(Charsets.UTF_8).use {
                it.readText().trim()
            }.ifBlank { "8.5.4" }
        }.getOrDefault("8.5.4")
    }

    private fun bundledDosSizeBytes(): Long {
        return runCatching {
            var total = 0L
            for (folder in listOf("www/jsdos", "www/jsdos/emulators")) {
                val names = context.assets.list(folder) ?: continue
                for (name in names) {
                    val path = "$folder/$name"
                    val len = runCatching {
                        context.assets.openFd(path).use { it.length }
                    }.getOrElse {
                        runCatching {
                            context.assets.open(path).use { input ->
                                var sum = 0L
                                val buf = ByteArray(16 * 1024)
                                while (true) {
                                    val r = input.read(buf)
                                    if (r <= 0) break
                                    sum += r
                                }
                                sum
                            }
                        }.getOrDefault(0L)
                    }
                    if (len > 0L) total += len
                }
            }
            total
        }.getOrDefault(0L)
    }

    fun getPackDir(packId: String): File {
        val dir = File(storage.getRuntimesRoot(), packId)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getAllStatuses(): List<RuntimePackStatus> {
        val bundledDos = isBundledDosAvailable()
        return specs.map { spec ->
            if (spec.id == "dosbox" && bundledDos) {
                return@map RuntimePackStatus(
                    id = spec.id,
                    name = spec.name,
                    category = spec.category,
                    description = spec.description,
                    installed = true,
                    version = "${readBundledDosVersion()} (bundled offline)",
                    binaryPath = "asset://www/jsdos/emulators/wdosbox.wasm",
                    sizeBytes = bundledDosSizeBytes()
                )
            }

            val dir = getPackDir(spec.id)
            val found = spec.candidateBins.map { File(dir, it) }.firstOrNull { it.exists() && it.isFile }
            val manifestFile = File(dir, "runtime.json")
            val version = if (manifestFile.exists()) {
                runCatching { JSONObject(manifestFile.readText(Charsets.UTF_8)).optString("version", "custom") }
                    .getOrDefault("custom")
            } else if (found != null) "detected" else "not installed"

            RuntimePackStatus(
                id = spec.id,
                name = spec.name,
                category = spec.category,
                description = spec.description,
                installed = found != null,
                version = version,
                binaryPath = found?.absolutePath ?: "",
                sizeBytes = storage.dirSize(dir)
            )
        }
    }

    fun markBinariesExecutable(packId: String) {
        val dir = getPackDir(packId)
        dir.walkTopDown().filter { it.isFile }.forEach { f ->
            if (f.parentFile?.name == "bin" || f.name.endsWith(".so") || f.name.startsWith("box64") || f.name.startsWith("dosbox") || f.name.startsWith("wine")) {
                runCatching { f.setExecutable(true, true) }
            }
        }
    }
}
