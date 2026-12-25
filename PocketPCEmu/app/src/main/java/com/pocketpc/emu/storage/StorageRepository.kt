package com.pocketpc.emu.storage

import android.content.Context
import android.net.Uri
import android.os.StatFs
import com.pocketpc.emu.model.GameEntry
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class StorageRepository(private val context: Context) {

    private val prefs = context.getSharedPreferences("pocketpc_emu_prefs", Context.MODE_PRIVATE)
    private val gamesFile get() = File(context.filesDir, "library_games.json")

    fun getSettingsJson(): JSONObject {
        val raw = prefs.getString("settings_json", null)
        return if (raw.isNullOrBlank()) defaultSettings() else runCatching { JSONObject(raw) }.getOrElse { defaultSettings() }
    }

    fun saveSettingsJson(json: JSONObject) {
        prefs.edit().putString("settings_json", json.toString()).apply()
    }

    private fun defaultSettings(): JSONObject = JSONObject().apply {
        put("storageTier", "internal")
        put("safTreeUri", "")
        put("libraryLayout", "grid")
        put("aspectRatio", "16:9")
        put("scaleFilter", "pixelated")
        put("controllerOpacity", 82)
        put("controllerScale", 100)
        put("controllerVisible", true)
        put("haptics", true)
        put("autoAdapt", true)
        put("defaultDosCore", "dosbox-x")
        put("defaultWinCore", "proton-arm64ec")
        put("defaultTranslator", "box64")
        put("defaultWrapper", "dxvk")
        put("defaultGpuDriver", "turnip")
        put("cyclesPreset", "balanced")
        put("showPerfHud", true)
        put("keepScreenOn", true)
        put("orientation", "auto")
        put("safeTempLimitMb", 2048)
    }

    fun setSafTreeUri(uri: Uri) {
        val s = getSettingsJson()
        s.put("safTreeUri", uri.toString())
        saveSettingsJson(s)
    }

    fun getGamesRoot(tier: String = getSettingsJson().optString("storageTier", "internal")): File {
        val base = when (tier) {
            "external" -> context.getExternalFilesDir("games") ?: File(context.filesDir, "games")
            else -> File(context.filesDir, "games")
        }
        if (!base.exists()) base.mkdirs()
        return base
    }

    fun safeId(raw: String): String =
        raw.replace(Regex("[^a-zA-Z0-9_-]"), "").ifBlank { "default" }

    fun getBundlesRoot(): File {
        val dir = File(context.filesDir, "bundles")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getSavesRoot(): File {
        val dir = File(context.filesDir, "saves")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getDosSaveFile(gameId: String): File {
        return File(getSavesRoot(), "${safeId(gameId)}.changes.jsdos")
    }

    fun getRuntimesRoot(): File {
        val dir = File(context.filesDir, "runtimes")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getContainersRoot(): File {
        val dir = File(context.filesDir, "containers")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getTempRoot(): File {
        val dir = File(context.cacheDir, "extract_tmp")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun listGames(): MutableList<GameEntry> {
        if (!gamesFile.exists()) return mutableListOf()
        return runCatching {
            val arr = JSONArray(gamesFile.readText(Charsets.UTF_8))
            MutableList(arr.length()) { idx -> GameEntry.fromJson(arr.getJSONObject(idx)) }
        }.getOrElse { mutableListOf() }
    }

    fun saveGames(games: List<GameEntry>) {
        gamesFile.writeText(GameEntry.listToJsonArray(games).toString(2), Charsets.UTF_8)
    }

    fun upsertGame(game: GameEntry) {
        val games = listGames()
        val existingIdx = games.indexOfFirst { it.id == game.id }
        if (existingIdx >= 0) games[existingIdx] = game else games.add(0, game)
        saveGames(games)
    }

    fun deleteGame(id: String, deleteFiles: Boolean): Boolean {
        val games = listGames()
        val target = games.firstOrNull { it.id == id } ?: return false
        games.removeAll { it.id == id }
        saveGames(games)
        if (deleteFiles && target.installDir.isNotBlank()) {
            runCatching { File(target.installDir).deleteRecursively() }
            runCatching { File(getContainersRoot(), id).deleteRecursively() }
            runCatching { File(getBundlesRoot(), "${safeId(id)}.jsdos").delete() }
            runCatching { getDosSaveFile(id).delete() }
        }
        return true
    }

    fun clearTempCache(): Long {
        val tmp = getTempRoot()
        val cleared = dirSize(tmp)
        runCatching { tmp.deleteRecursively() }
        tmp.mkdirs()
        return cleared
    }

    fun getStorageStats(): JSONObject {
        val internalStat = StatFs(context.filesDir.absolutePath)
        val extDir = context.getExternalFilesDir(null)
        val extStat = extDir?.let { runCatching { StatFs(it.absolutePath) }.getOrNull() }

        val internalGamesBytes = dirSize(File(context.filesDir, "games"))
        val externalGamesBytes = extDir?.let { dirSize(File(it, "games")) } ?: 0L
        val savesBytes = dirSize(getSavesRoot())
        val runtimesBytes = dirSize(getRuntimesRoot())
        val tempBytes = dirSize(getTempRoot())

        return JSONObject().apply {
            put("internalTotalBytes", internalStat.totalBytes)
            put("internalFreeBytes", internalStat.availableBytes)
            put("externalAvailable", extStat != null)
            put("externalTotalBytes", extStat?.totalBytes ?: 0L)
            put("externalFreeBytes", extStat?.availableBytes ?: 0L)
            put("libraryBytes", internalGamesBytes + externalGamesBytes)
            put("savesBytes", savesBytes)
            put("runtimesBytes", runtimesBytes)
            put("tempCacheBytes", tempBytes)
            put("safTreeUri", getSettingsJson().optString("safTreeUri", ""))
        }
    }

    fun exportBackupJson(): String {
        return JSONObject().apply {
            put("app", "PocketPC Emu")
            put("schemaVersion", 1)
            put("exportedAt", System.currentTimeMillis())
            put("settings", getSettingsJson())
            put("games", GameEntry.listToJsonArray(listGames()))
        }.toString(2)
    }

    fun importBackupJson(raw: String): Int {
        val obj = JSONObject(raw)
        obj.optJSONObject("settings")?.let { saveSettingsJson(it) }
        val arr = obj.optJSONArray("games") ?: JSONArray()
        val merged = listGames()
        var imported = 0
        for (i in 0 until arr.length()) {
            val g = GameEntry.fromJson(arr.getJSONObject(i))
            val idx = merged.indexOfFirst { it.id == g.id }
            if (idx >= 0) merged[idx] = g else merged.add(g)
            imported++
        }
        saveGames(merged)
        return imported
    }

    fun dirSize(file: File): Long {
        if (!file.exists()) return 0L
        if (file.isFile) return file.length()
        return file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }
}
