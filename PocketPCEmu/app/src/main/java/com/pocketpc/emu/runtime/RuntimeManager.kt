package com.pocketpc.emu.runtime

import com.pocketpc.emu.model.RuntimePackStatus
import com.pocketpc.emu.storage.StorageRepository
import org.json.JSONObject
import java.io.File

class RuntimeManager(private val storage: StorageRepository) {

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
            name = "DOS Core (DOSBox-X / Staging)",
            category = "MS-DOS",
            description = "ARM64 native DOSBox-X or DOSBox Staging binary for MS-DOS games and Setup utilities.",
            candidateBins = listOf("bin/dosbox-x", "bin/dosbox", "dosbox-x", "dosbox")
        ),
        PackSpec(
            id = "wine",
            name = "Windows Core (Wine / Proton ARM64EC)",
            category = "Windows",
            description = "Wine / Proton userspace rootfs enabling Windows PE32/PE64 container execution.",
            candidateBins = listOf("bin/wine64", "bin/wine", "usr/bin/wine64", "usr/bin/wine")
        ),
        PackSpec(
            id = "translator",
            name = "CPU Translator (Box64 / FEX-Emu)",
            category = "Translation",
            description = "Dynamic x86/x86_64-to-ARM64 binary translator required on ARM phones.",
            candidateBins = listOf("bin/box64", "box64", "bin/FEXLoader", "FEXLoader")
        ),
        PackSpec(
            id = "graphics",
            name = "Graphics Wrapper (DXVK / VKD3D / WineD3D)",
            category = "Graphics",
            description = "DirectX 8/9/10/11/12 translation DLLs mapped to Vulkan or OpenGL.",
            candidateBins = listOf("dxvk/x64/d3d9.dll", "d3d9.dll", "d3d11.dll", "vkd3d/d3d12.dll")
        ),
        PackSpec(
            id = "gpu",
            name = "GPU Driver (Turnip / Vortek ICD)",
            category = "Vulkan",
            description = "Custom Mesa Turnip (Adreno) or Vortek Vulkan ICD manifest & driver library.",
            candidateBins = listOf("turnip_icd.json", "vortek_icd.json", "libvulkan_freedreno.so")
        )
    )

    fun getPackDir(packId: String): File {
        val dir = File(storage.getRuntimesRoot(), packId)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getAllStatuses(): List<RuntimePackStatus> {
        return specs.map { spec ->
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
