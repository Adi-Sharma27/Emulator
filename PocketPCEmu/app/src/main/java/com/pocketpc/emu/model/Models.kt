package com.pocketpc.emu.model

import org.json.JSONArray
import org.json.JSONObject

data class GameEntry(
    val id: String,
    val title: String,
    val installDir: String,
    val mainExe: String,
    val setupExe: String?,
    val exeType: String,           // "dos" | "windows_pe32" | "windows_pe64" | "windows_arm64" | "iso" | "unknown"
    val coreType: String,          // "dos" | "windows"
    val graphicsHint: String,      // "dxvk" | "vkd3d" | "wined3d" | "cnc-ddraw" | "dosbox"
    val controllerProfile: String, // "arcade" | "fps" | "racing" | "strategy" | "fighting" | "keyboard"
    val autoProfileReason: String,
    val aspectOverride: String,    // "global" | "16:9" | "4:3" | "3:2" | "16:10" | "original" | "stretch"
    val storageTier: String,       // "internal" | "external"
    val sizeBytes: Long,
    val fileCount: Int,
    val addedAt: Long,
    val lastPlayedAt: Long,
    val dosCore: String = "dosbox-x",
    val windowsCore: String = "proton-arm64ec",
    val translator: String = "box64",
    val graphicsWrapper: String = "dxvk",
    val gpuDriver: String = "turnip",
    val cyclesPreset: String = "balanced",
    val customBindingsJson: String = "{}"
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("installDir", installDir)
        put("mainExe", mainExe)
        put("setupExe", setupExe ?: JSONObject.NULL)
        put("exeType", exeType)
        put("coreType", coreType)
        put("graphicsHint", graphicsHint)
        put("controllerProfile", controllerProfile)
        put("autoProfileReason", autoProfileReason)
        put("aspectOverride", aspectOverride)
        put("storageTier", storageTier)
        put("sizeBytes", sizeBytes)
        put("fileCount", fileCount)
        put("addedAt", addedAt)
        put("lastPlayedAt", lastPlayedAt)
        put("dosCore", dosCore)
        put("windowsCore", windowsCore)
        put("translator", translator)
        put("graphicsWrapper", graphicsWrapper)
        put("gpuDriver", gpuDriver)
        put("cyclesPreset", cyclesPreset)
        put("customBindingsJson", customBindingsJson)
    }

    companion object {
        fun fromJson(o: JSONObject): GameEntry = GameEntry(
            id = o.getString("id"),
            title = o.optString("title", "Untitled Game"),
            installDir = o.optString("installDir", ""),
            mainExe = o.optString("mainExe", ""),
            setupExe = if (o.isNull("setupExe")) null else o.optString("setupExe").ifBlank { null },
            exeType = o.optString("exeType", "unknown"),
            coreType = o.optString("coreType", "dos"),
            graphicsHint = o.optString("graphicsHint", "dosbox"),
            controllerProfile = o.optString("controllerProfile", "arcade"),
            autoProfileReason = o.optString("autoProfileReason", "Default layout"),
            aspectOverride = o.optString("aspectOverride", "global"),
            storageTier = o.optString("storageTier", "internal"),
            sizeBytes = o.optLong("sizeBytes", 0L),
            fileCount = o.optInt("fileCount", 0),
            addedAt = o.optLong("addedAt", System.currentTimeMillis()),
            lastPlayedAt = o.optLong("lastPlayedAt", 0L),
            dosCore = o.optString("dosCore", "dosbox-x"),
            windowsCore = o.optString("windowsCore", "proton-arm64ec"),
            translator = o.optString("translator", "box64"),
            graphicsWrapper = o.optString("graphicsWrapper", "dxvk"),
            gpuDriver = o.optString("gpuDriver", "turnip"),
            cyclesPreset = o.optString("cyclesPreset", "balanced"),
            customBindingsJson = o.optString("customBindingsJson", "{}")
        )

        fun listToJsonArray(list: List<GameEntry>): JSONArray = JSONArray().apply {
            list.forEach { put(it.toJson()) }
        }
    }
}

data class RuntimePackStatus(
    val id: String,
    val name: String,
    val category: String,
    val description: String,
    val installed: Boolean,
    val version: String,
    val binaryPath: String,
    val sizeBytes: Long
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("category", category)
        put("description", description)
        put("installed", installed)
        put("version", version)
        put("binaryPath", binaryPath)
        put("sizeBytes", sizeBytes)
    }
}

data class AnalysisResult(
    val mainExe: String,
    val setupExe: String?,
    val exeType: String,
    val coreType: String,
    val graphicsHint: String,
    val controllerProfile: String,
    val autoProfileReason: String,
    val totalBytes: Long,
    val fileCount: Int
)
