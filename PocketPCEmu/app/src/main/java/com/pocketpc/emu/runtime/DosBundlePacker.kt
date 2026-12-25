package com.pocketpc.emu.runtime

import com.pocketpc.emu.model.GameEntry
import com.pocketpc.emu.storage.StorageRepository
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DosBundlePacker(private val storage: StorageRepository) {

    companion object {
        private const val MAX_BUNDLE_SOURCE_BYTES = 150L * 1024L * 1024L
    }

    fun buildBundle(game: GameEntry, mode: String): Result<File> {
        return runCatching {
            val installDir = File(game.installDir)
            require(installDir.exists() && installDir.isDirectory) {
                "Game folder not found on disk."
            }

            val totalBytes = storage.dirSize(installDir)
            require(totalBytes <= MAX_BUNDLE_SOURCE_BYTES) {
                "Game is ${totalBytes / (1024 * 1024)} MB. Embedded offline js-dos targets classic DOS games under 150 MB."
            }

            val settings = storage.getSettingsJson()
            val aspect = if (game.aspectOverride == "global") {
                settings.optString("aspectRatio", "4:3")
            } else {
                game.aspectOverride
            }

            val allFiles = installDir.walkTopDown().filter { it.isFile }.toList()
            val relPaths = allFiles.map { it.relativeTo(installDir).path.replace('\\', '/') }

            // Strip a single common top-level wrapper folder (common in .zip/.rar downloads)
            // so DOSBox mounts game files straight at C:\ and avoids long folder name issues.
            val firstSegments = relPaths.mapNotNull { path ->
                val slash = path.indexOf('/')
                if (slash > 0) path.substring(0, slash) else null
            }
            val stripPrefix = if (relPaths.isNotEmpty() && firstSegments.size == relPaths.size) {
                val distinctRoots = firstSegments.distinct()
                if (distinctRoots.size == 1 && !distinctRoots[0].equals(".jsdos", ignoreCase = true)) {
                    distinctRoots[0] + "/"
                } else {
                    ""
                }
            } else {
                ""
            }

            val rawTargetExe = if (mode == "setup" && !game.setupExe.isNullOrBlank()) {
                game.setupExe
            } else {
                game.mainExe
            }
            val normalizedExe = rawTargetExe.replace('\\', '/').trimStart('/')
            val effectiveTargetExe = if (stripPrefix.isNotEmpty() && normalizedExe.startsWith(stripPrefix)) {
                normalizedExe.removePrefix(stripPrefix)
            } else {
                normalizedExe
            }

            val existingConfFile = if (stripPrefix.isNotEmpty()) {
                val wrappedConf = File(installDir, "${stripPrefix}.jsdos/dosbox.conf")
                if (wrappedConf.exists()) wrappedConf else File(installDir, ".jsdos/dosbox.conf")
            } else {
                File(installDir, ".jsdos/dosbox.conf")
            }

            val generatedConf = if (mode != "setup" && existingConfFile.exists()) {
                existingConfFile.readText(Charsets.UTF_8)
            } else {
                buildDosBoxConf(game, effectiveTargetExe, aspect)
            }

            val safeId = storage.safeId(game.id)
            val bundleFile = File(storage.getBundlesRoot(), "$safeId.jsdos")
            val tempFile = File(storage.getBundlesRoot(), "$safeId.tmp.jsdos")

            ZipOutputStream(BufferedOutputStream(FileOutputStream(tempFile))).use { zos ->
                // Write required .jsdos/dosbox.conf first
                zos.putNextEntry(ZipEntry(".jsdos/dosbox.conf"))
                zos.write(generatedConf.toByteArray(Charsets.UTF_8))
                zos.closeEntry()

                val buf = ByteArray(64 * 1024)
                allFiles.forEachIndexed { idx, file ->
                    val rawRel = relPaths[idx]
                    val rel = if (stripPrefix.isNotEmpty() && rawRel.startsWith(stripPrefix)) {
                        rawRel.removePrefix(stripPrefix)
                    } else {
                        rawRel
                    }
                    if (rel.isBlank() || rel.equals(".jsdos/dosbox.conf", ignoreCase = true)) {
                        return@forEachIndexed
                    }
                    zos.putNextEntry(ZipEntry(rel))
                    FileInputStream(file).use { fis ->
                        var read: Int
                        while (fis.read(buf).also { read = it } != -1) {
                            zos.write(buf, 0, read)
                        }
                    }
                    zos.closeEntry()
                }
            }

            if (bundleFile.exists()) bundleFile.delete()
            check(tempFile.renameTo(bundleFile)) {
                "Failed to finalize .jsdos bundle."
            }
            bundleFile
        }
    }

    private fun buildDosBoxConf(
        game: GameEntry,
        targetExe: String,
        aspect: String
    ): String {
        val cycles = when (game.cyclesPreset) {
            "max" -> "max"
            "turbo" -> "fixed 60000"
            "compatible" -> "fixed 3000"
            else -> "auto"
        }
        val aspectFlag = if (aspect == "stretch") "false" else "true"

        val normalized = targetExe.replace('\\', '/').trimStart('/')
        val lastSlash = normalized.lastIndexOf('/')
        val autoExecLines = if (normalized.isBlank()) {
            "dir"
        } else if (lastSlash > 0) {
            val subDir = normalized.substring(0, lastSlash).replace('/', '\\')
            val exeName = normalized.substring(lastSlash + 1)
            "cd \"$subDir\"\n$exeName"
        } else {
            normalized
        }

        return """
            [sdl]
            autolock=false

            [dosbox]
            memsize=16

            [render]
            aspect=$aspectFlag
            frameskip=0

            [cpu]
            core=auto
            cputype=auto
            cycles=$cycles

            [mixer]
            rate=44100
            blocksize=1024

            [sblaster]
            sbtype=sb16
            irq=7
            dma=1
            hdma=5

            [autoexec]
            @echo off
            mount c .
            c:
            $autoExecLines
        """.trimIndent()
    }
}
