package com.pocketpc.emu.model

enum class GamePlatform(val label: String) {
    DOS("MS-DOS"),
    JSDOS("JS-DOS"),
    WINDOWS_PE32("Windows PE32"),
    WINDOWS_PE64("Windows PE64"),
    UNKNOWN("PC Files")
}

data class GameEntry(
    val id: String,
    val title: String,
    val folderPath: String,
    val entryExe: String,
    val candidateExes: List<String>,
    val platform: GamePlatform,
    val sizeBytes: Long,
    val addedAtMs: Long,
    val lastPlayedAtMs: Long = 0L,
    val dxHint: String = ""
)

data class PackInfo(
    val id: String,
    val name: String,
    val category: String,
    val version: String,
    val status: String,
    val assetPath: String,
    val sizeBytes: Long,
    val sha256: String,
    val runnableInApp: Boolean,
    val notes: String
)

data class DeviceGpuProfile(
    val model: String,
    val androidVersion: String,
    val abi: String,
    val isMali: Boolean,
    val isAdreno: Boolean,
    val hasVulkan: Boolean,
    val recommendedDriver: String,
    val recommendedDxWrapper: String,
    val freeBytes: Long
)
