package com.pocketpc.emu.core

import android.content.Context
import com.pocketpc.emu.model.GameEntry
import com.pocketpc.emu.model.GamePlatform
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object GameLibraryStore {

    private const val FILE_NAME = "library.json"

    fun load(context: Context): MutableList<GameEntry> {
        val file = File(context.filesDir, FILE_NAME)
        if (!file.exists()) return mutableListOf()
        return try {
            val arr = JSONArray(file.readText())
            mutableListOf<GameEntry>().apply {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val folder = o.optString("folderPath")
                    if (!File(folder).exists()) continue
                    val exesJson = o.optJSONArray("candidateExes")
                    val exes = buildList {
                        if (exesJson != null) {
                            for (j in 0 until exesJson.length()) add(exesJson.getString(j))
                        }
                    }
                    val platform = try {
                        GamePlatform.valueOf(o.optString("platform", "UNKNOWN"))
                    } catch (_: Exception) {
                        GamePlatform.UNKNOWN
                    }
                    add(
                        GameEntry(
                            id = o.getString("id"),
                            title = o.getString("title"),
                            folderPath = folder,
                            entryExe = o.optString("entryExe"),
                            candidateExes = exes,
                            platform = platform,
                            sizeBytes = o.optLong("sizeBytes", 0L),
                            addedAtMs = o.optLong("addedAtMs", 0L),
                            lastPlayedAtMs = o.optLong("lastPlayedAtMs", 0L),
                            dxHint = o.optString("dxHint", "")
                        )
                    )
                }
            }
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    fun save(context: Context, list: List<GameEntry>) {
        val arr = JSONArray()
        for (g in list) {
            val o = JSONObject().apply {
                put("id", g.id)
                put("title", g.title)
                put("folderPath", g.folderPath)
                put("entryExe", g.entryExe)
                put("candidateExes", JSONArray(g.candidateExes))
                put("platform", g.platform.name)
                put("sizeBytes", g.sizeBytes)
                put("addedAtMs", g.addedAtMs)
                put("lastPlayedAtMs", g.lastPlayedAtMs)
                put("dxHint", g.dxHint)
            }
            arr.put(o)
        }
        File(context.filesDir, FILE_NAME).writeText(arr.toString(2))
    }

    fun totalLibrarySize(games: List<GameEntry>): Long = games.sumOf { it.sizeBytes }
}
