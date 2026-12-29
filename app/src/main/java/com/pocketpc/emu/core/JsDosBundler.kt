package com.pocketpc.emu.core

import android.content.Context
import com.pocketpc.emu.model.GameEntry
import com.pocketpc.emu.model.GamePlatform
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Wraps any extracted DOS game folder into a valid .jsdos archive with
 * .jsdos/dosbox.conf autoexec commands so DosPlayerActivity can boot it offline.
 */
object JsDosBundler {

    fun prepareBundle(context: Context, game: GameEntry): File {
        val gameDir = File(game.folderPath)
        if (game.platform == GamePlatform.JSDOS) {
            val direct = File(gameDir, game.entryExe)
            if (direct.exists()) return direct
            val fallback = gameDir.walkTopDown().firstOrNull { it.extension.equals("jsdos", ignoreCase = true) }
            if (fallback != null) return fallback
        }

        val bundleDir = File(context.filesDir, "dos_bundles").apply { mkdirs() }
        val bundleFile = File(bundleDir, "${game.id}.jsdos")
        if (bundleFile.exists() && bundleFile.length() > 0L) {
            bundleFile.delete()
        }

        val relExe = game.entryExe.replace('/', '\\')
        val exeDir = relExe.substringBeforeLast('\\', "")
        val exeName = relExe.substringAfterLast('\\')

        val dosboxConf = buildString {
            appendLine("[cpu]")
            appendLine("core=auto")
            appendLine("cycles=auto")
            appendLine("[dosbox]")
            appendLine("machine=svga_s3")
            appendLine("[autoexec]")
            appendLine("@echo off")
            appendLine("mount c .")
            appendLine("c:")
            if (exeDir.isNotBlank()) {
                appendLine("cd \\$exeDir")
            }
            if (exeName.isNotBlank()) {
                appendLine(exeName)
            }
        }

        val buf = ByteArray(64 * 1024)
        ZipOutputStream(BufferedOutputStream(FileOutputStream(bundleFile), 64 * 1024)).use { zos ->
            // Write .jsdos/dosbox.conf first
            zos.putNextEntry(ZipEntry(".jsdos/dosbox.conf"))
            zos.write(dosboxConf.toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            // Pack extracted game files
            gameDir.walkTopDown()
                .filter { it.isFile }
                .forEach { file ->
                    val relPath = file.relativeTo(gameDir).path.replace('\\', '/')
                    if (relPath == ".jsdos/dosbox.conf") return@forEach
                    zos.putNextEntry(ZipEntry(relPath))
                    FileInputStream(file).use { fis ->
                        var read: Int
                        while (fis.read(buf).also { read = it } != -1) {
                            zos.write(buf, 0, read)
                        }
                    }
                    zos.closeEntry()
                }
        }
        return bundleFile
    }
}
