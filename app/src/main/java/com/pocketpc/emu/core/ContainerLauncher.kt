package com.pocketpc.emu.core

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.pocketpc.emu.DosPlayerActivity
import com.pocketpc.emu.model.GameEntry
import com.pocketpc.emu.model.GamePlatform
import java.io.File

/**
 * Launches DOS games directly via bundled offline js-dos engine.
 * For Windows PE games: checks whether native Android-bionic Wine/Box64 .so libs exist;
 * otherwise copies the extracted folder path + Mali-G77 profile and opens Winlator if installed.
 */
object ContainerLauncher {

    fun launch(context: Context, game: GameEntry, onLaunched: () -> Unit) {
        when (game.platform) {
            GamePlatform.DOS, GamePlatform.JSDOS -> {
                if (!PackProvisioner.isDosEngineReady(context)) {
                    AlertDialog.Builder(context)
                        .setTitle("DOS engine missing")
                        .setMessage("Rebuild this APK via GitHub Actions so fetch_runtime_packs.sh bundles create-dosbox (wdosbox.wasm).")
                        .setPositiveButton("OK", null)
                        .show()
                    return
                }
                val bundle = try {
                    JsDosBundler.prepareBundle(context, game)
                } catch (e: Exception) {
                    Toast.makeText(context, "Bundle error: ${e.message}", Toast.LENGTH_LONG).show()
                    return
                }
                onLaunched()
                val intent = Intent(context, DosPlayerActivity::class.java).apply {
                    putExtra(DosPlayerActivity.EXTRA_TITLE, game.title)
                    putExtra(DosPlayerActivity.EXTRA_BUNDLE_PATH, bundle.absolutePath)
                }
                context.startActivity(intent)
            }

            GamePlatform.WINDOWS_PE32, GamePlatform.WINDOWS_PE64 -> {
                val exeFile = File(game.folderPath, game.entryExe)
                val gpu = DeviceProfiler.inspect(context)
                val hasNative = PackProvisioner.hasNativeWine(context)

                val winlatorIntent = context.packageManager.getLaunchIntentForPackage("com.winlator")
                    ?: context.packageManager.getLaunchIntentForPackage("com.winlator.cmod")

                if (hasNative) {
                    AlertDialog.Builder(context)
                        .setTitle("Native Runtime Detected")
                        .setMessage("libwine.so & libbox64.so found. X11 display bridge hook required to launch:\n${exeFile.name}")
                        .setPositiveButton("OK", null)
                        .show()
                    return
                }

                // Copy extracted executable path to clipboard
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Game EXE Path", exeFile.absolutePath))

                val profileText = buildString {
                    appendLine("${game.title} (${game.platform.label}, ${game.dxHint.ifBlank { "Win32" }}) was extracted successfully.")
                    appendLine()
                    appendLine("Path copied:")
                    appendLine(exeFile.absolutePath)
                    appendLine()
                    appendLine("Recommended settings for ${gpu.model}:")
                    appendLine("• Graphics Driver: ${gpu.recommendedDriver}")
                    appendLine("• DX Wrapper: ${gpu.recommendedDxWrapper}")
                    appendLine()
                    append("Note: Android 15 blocks execve() on Linux Wine/Box64 archives stored in writable app storage. " +
                        "PocketPC Emu stages those packs in Settings, and a full PRoot/XServer container APK (Winlator v11.2+) is required to execute Windows 3D EXEs.")
                }

                val builder = AlertDialog.Builder(context)
                    .setTitle("Windows Game Ready")
                    .setMessage(profileText)
                    .setNegativeButton("Close", null)

                if (winlatorIntent != null) {
                    builder.setPositiveButton("Open Winlator") { _, _ ->
                        onLaunched()
                        context.startActivity(winlatorIntent)
                    }
                } else {
                    builder.setPositiveButton("OK") { _, _ ->
                        Toast.makeText(context, "Game path copied to clipboard", Toast.LENGTH_SHORT).show()
                    }
                }
                builder.show()
            }

            GamePlatform.UNKNOWN -> {
                AlertDialog.Builder(context)
                    .setTitle("No Executable Found")
                    .setMessage("Extracted to:\n${game.folderPath}\n\nNo .exe, .com, .bat, or .jsdos entry file was detected inside this archive.")
                    .setPositiveButton("OK", null)
                    .show()
            }
        }
    }
}
