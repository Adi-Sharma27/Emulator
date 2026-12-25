package com.pocketpc.emu.bridge

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.util.Base64
import android.webkit.JavascriptInterface
import com.pocketpc.emu.model.GameEntry
import com.pocketpc.emu.runtime.DosBundlePacker
import com.pocketpc.emu.runtime.RuntimeManager
import com.pocketpc.emu.storage.StorageRepository
import org.json.JSONArray
import org.json.JSONObject
import java.io.FileOutputStream

class NativeBridge(
    private val context: Context,
    private val storage: StorageRepository,
    private val runtimeManager: RuntimeManager,
    private val dosPacker: DosBundlePacker,
    private val callbacks: BridgeCallbacks
) {
    interface BridgeCallbacks {
        fun onPickGameArchive()
        fun onPickRuntimePack(packId: String)
        fun onPickSafFolder()
        fun onExportBackup()
        fun onImportBackup()
        fun onCancelInstall()
        fun onLaunchGame(gameId: String, mode: String): String
        fun onStopActiveGame()
        fun onVibrate(durationMs: Long)
        fun onSetImmersive(enabled: Boolean)
        fun onSetKeepScreenOn(enabled: Boolean)
        fun onSetOrientation(mode: String)
    }

    @JavascriptInterface
    fun getBootstrapState(): String {
        val statuses = JSONArray().apply {
            runtimeManager.getAllStatuses().forEach { put(it.toJson()) }
        }
        return JSONObject().apply {
            put("isNativeAndroid", true)
            put("settings", storage.getSettingsJson())
            put("games", GameEntry.listToJsonArray(storage.listGames()))
            put("storage", storage.getStorageStats())
            put("runtimes", statuses)
            put("device", getDeviceInfoObj())
        }.toString()
    }

    @JavascriptInterface
    fun saveSettings(jsonStr: String): Boolean {
        return runCatching {
            val obj = JSONObject(jsonStr)
            storage.saveSettingsJson(obj)
            callbacks.onSetKeepScreenOn(obj.optBoolean("keepScreenOn", true))
            callbacks.onSetOrientation(obj.optString("orientation", "auto"))
            true
        }.getOrDefault(false)
    }

    @JavascriptInterface
    fun getLibrary(): String = GameEntry.listToJsonArray(storage.listGames()).toString()

    @JavascriptInterface
    fun updateGame(jsonStr: String): Boolean {
        return runCatching {
            val g = GameEntry.fromJson(JSONObject(jsonStr))
            storage.upsertGame(g)
            true
        }.getOrDefault(false)
    }

    @JavascriptInterface
    fun deleteGame(id: String, deleteFiles: Boolean): Boolean =
        storage.deleteGame(id, deleteFiles)

    @JavascriptInterface
    fun pickGameArchive() {
        callbacks.onPickGameArchive()
    }

    @JavascriptInterface
    fun pickRuntimePack(packId: String) {
        callbacks.onPickRuntimePack(packId)
    }

    @JavascriptInterface
    fun pickSafFolder() {
        callbacks.onPickSafFolder()
    }

    @JavascriptInterface
    fun exportBackup() {
        callbacks.onExportBackup()
    }

    @JavascriptInterface
    fun importBackup() {
        callbacks.onImportBackup()
    }

    @JavascriptInterface
    fun cancelInstall() {
        callbacks.onCancelInstall()
    }

    @JavascriptInterface
    fun getStorageStats(): String = storage.getStorageStats().toString()

    @JavascriptInterface
    fun clearTempCache(): Long = storage.clearTempCache()

    @JavascriptInterface
    fun getRuntimeStatuses(): String {
        val arr = JSONArray()
        runtimeManager.getAllStatuses().forEach { arr.put(it.toJson()) }
        return arr.toString()
    }

    @JavascriptInterface
    fun launchGame(gameId: String, mode: String): String =
        callbacks.onLaunchGame(gameId, mode)

    @JavascriptInterface
    fun prepareDosBundle(gameId: String, mode: String): String {
        val game = storage.listGames().firstOrNull { it.id == gameId }
            ?: return JSONObject().apply {
                put("ok", false)
                put("error", "Game not found in library.")
            }.toString()

        val result = dosPacker.buildBundle(game, mode)
        return result.fold(
            onSuccess = {
                val safeId = storage.safeId(game.id)
                val saveFile = storage.getDosSaveFile(game.id)
                JSONObject().apply {
                    put("ok", true)
                    put("title", game.title)
                    put("bundleUrl", "https://appassets.androidplatform.net/game-bundle/$safeId.jsdos")
                    put("hasSave", saveFile.exists() && saveFile.length() > 0L)
                    put("saveUrl", "https://appassets.androidplatform.net/game-save/$safeId.jsdos")
                }
            },
            onFailure = { err ->
                JSONObject().apply {
                    put("ok", false)
                    put("error", err.message ?: "Failed to build .jsdos bundle.")
                }
            }
        ).toString()
    }

    @JavascriptInterface
    fun saveDosState(gameId: String, base64Data: String): Boolean {
        return runCatching {
            val bytes = Base64.decode(base64Data, Base64.DEFAULT)
            val saveFile = storage.getDosSaveFile(gameId)
            val tmpFile = storage.getDosSaveFile("${gameId}_tmp")
            FileOutputStream(tmpFile).use { it.write(bytes) }
            if (saveFile.exists()) saveFile.delete()
            tmpFile.renameTo(saveFile)
        }.getOrDefault(false)
    }

    @JavascriptInterface
    fun hasDosSave(gameId: String): Boolean {
        val f = storage.getDosSaveFile(gameId)
        return f.exists() && f.length() > 0L
    }

    @JavascriptInterface
    fun deleteDosSave(gameId: String): Boolean {
        return runCatching { storage.getDosSaveFile(gameId).delete() }.getOrDefault(false)
    }

    @JavascriptInterface
    fun stopActiveGame() {
        callbacks.onStopActiveGame()
    }

    @JavascriptInterface
    fun vibrate(durationMs: Long) {
        callbacks.onVibrate(durationMs)
    }

    @JavascriptInterface
    fun setImmersive(enabled: Boolean) {
        callbacks.onSetImmersive(enabled)
    }

    @JavascriptInterface
    fun copyToClipboard(text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("PocketPC Emu", text))
    }

    @JavascriptInterface
    fun getDeviceInfo(): String = getDeviceInfoObj().toString()

    private fun getDeviceInfoObj(): JSONObject = JSONObject().apply {
        put("manufacturer", Build.MANUFACTURER)
        put("model", Build.MODEL)
        put("androidVersion", Build.VERSION.RELEASE)
        put("sdkInt", Build.VERSION.SDK_INT)
        put("abis", Build.SUPPORTED_ABIS.joinToString(", "))
    }
}
