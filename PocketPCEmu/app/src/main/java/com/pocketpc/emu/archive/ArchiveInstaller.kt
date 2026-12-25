package com.pocketpc.emu.archive

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.github.junrar.Archive
import com.pocketpc.emu.model.GameEntry
import com.pocketpc.emu.storage.StorageRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipInputStream

class ArchiveInstaller(
    private val context: Context,
    private val storage: StorageRepository
) {
    private val cancelled = AtomicBoolean(false)

    fun cancel() {
        cancelled.set(true)
    }

    suspend fun installGameArchive(
        uri: Uri,
        onProgress: (phase: String, percent: Int, detail: String, extractedFiles: Int, bytesWritten: Long) -> Unit
    ): Result<GameEntry> = withContext(Dispatchers.IO) {
        cancelled.set(false)
        val settings = storage.getSettingsJson()
        val storageTier = settings.optString("storageTier", "internal")
        val tempRoot = storage.getTempRoot()

        val displayName = queryDisplayName(uri) ?: "imported_game.zip"
        val lowerName = displayName.lowercase(Locale.ROOT)
        val cleanTitle = displayName
            .replace(Regex("\\.(tar\\.gz|tar\\.xz|rar|zip|7z|tgz|txz|tar|jsdos|iso|exe)$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("[_\\.]+"), " ")
            .trim()
            .ifBlank { "PC Game" }

        val gameId = "g_" + UUID.randomUUID().toString().replace("-", "").take(10)
        val targetDir = File(storage.getGamesRoot(storageTier), gameId)
        val tempArchive = File(tempRoot, "${gameId}_${safeFileName(displayName)}")

        try {
            if (!targetDir.exists()) targetDir.mkdirs()

            val totalSize = queryFileSize(uri)
            onProgress("copying", 5, "Staging $displayName...", 0, 0L)
            copyUriToFile(uri, tempArchive, totalSize) { copied ->
                val pct = if (totalSize > 0) 5 + ((copied * 30L) / totalSize).toInt().coerceIn(0, 30) else 20
                onProgress("copying", pct, "Staging $displayName", 0, copied)
            }
            checkCancelled()

            var extractedFiles = 0
            var bytesWritten = 0L

            when {
                lowerName.endsWith(".zip") || lowerName.endsWith(".jsdos") -> {
                    onProgress("extracting", 38, "Extracting ZIP archive...", 0, 0L)
                    val res = extractZip(tempArchive, targetDir) { fileName, files, bytes ->
                        onProgress("extracting", (38 + (files % 50)).coerceAtMost(88), fileName, files, bytes)
                    }
                    extractedFiles = res.first
                    bytesWritten = res.second
                }

                lowerName.endsWith(".rar") -> {
                    onProgress("extracting", 38, "Extracting RAR archive (junrar)...", 0, 0L)
                    val res = extractRar(tempArchive, targetDir) { fileName, files, bytes ->
                        onProgress("extracting", (38 + (files % 50)).coerceAtMost(88), fileName, files, bytes)
                    }
                    extractedFiles = res.first
                    bytesWritten = res.second
                }

                lowerName.endsWith(".7z") -> {
                    onProgress("extracting", 38, "Extracting 7-Zip archive...", 0, 0L)
                    val res = extractSevenZ(tempArchive, targetDir) { fileName, files, bytes ->
                        onProgress("extracting", (38 + (files % 50)).coerceAtMost(88), fileName, files, bytes)
                    }
                    extractedFiles = res.first
                    bytesWritten = res.second
                }

                lowerName.endsWith(".tar.gz") || lowerName.endsWith(".tgz") -> {
                    val res = extractTar(tempArchive, targetDir, "gzip") { fileName, files, bytes ->
                        onProgress("extracting", (38 + (files % 50)).coerceAtMost(88), fileName, files, bytes)
                    }
                    extractedFiles = res.first
                    bytesWritten = res.second
                }

                lowerName.endsWith(".tar.xz") || lowerName.endsWith(".txz") -> {
                    val res = extractTar(tempArchive, targetDir, "xz") { fileName, files, bytes ->
                        onProgress("extracting", (38 + (files % 50)).coerceAtMost(88), fileName, files, bytes)
                    }
                    extractedFiles = res.first
                    bytesWritten = res.second
                }

                lowerName.endsWith(".tar") -> {
                    val res = extractTar(tempArchive, targetDir, "none") { fileName, files, bytes ->
                        onProgress("extracting", (38 + (files % 50)).coerceAtMost(88), fileName, files, bytes)
                    }
                    extractedFiles = res.first
                    bytesWritten = res.second
                }

                lowerName.endsWith(".exe") || lowerName.endsWith(".iso") -> {
                    onProgress("extracting", 60, "Moving $displayName into library...", 1, tempArchive.length())
                    val destFile = File(targetDir, safeFileName(displayName))
                    tempArchive.copyTo(destFile, overwrite = true)
                    extractedFiles = 1
                    bytesWritten = destFile.length()
                }

                else -> throw IllegalArgumentException("Unsupported archive format: $displayName")
            }

            checkCancelled()

            onProgress("scanning", 92, "Scanning executables & auto-adapting controller...", extractedFiles, bytesWritten)
            val analysis = ExeAnalyzer.analyzeDirectory(cleanTitle, targetDir)

            val entry = GameEntry(
                id = gameId,
                title = cleanTitle,
                installDir = targetDir.absolutePath,
                mainExe = analysis.mainExe,
                setupExe = analysis.setupExe,
                exeType = analysis.exeType,
                coreType = analysis.coreType,
                graphicsHint = analysis.graphicsHint,
                controllerProfile = analysis.controllerProfile,
                autoProfileReason = analysis.autoProfileReason,
                aspectOverride = "global",
                storageTier = storageTier,
                sizeBytes = analysis.totalBytes,
                fileCount = analysis.fileCount,
                addedAt = System.currentTimeMillis(),
                lastPlayedAt = 0L,
                dosCore = settings.optString("defaultDosCore", "dosbox-x"),
                windowsCore = settings.optString("defaultWinCore", "proton-arm64ec"),
                translator = settings.optString("defaultTranslator", "box64"),
                graphicsWrapper = if (analysis.coreType == "windows") analysis.graphicsHint else "dosbox",
                gpuDriver = settings.optString("defaultGpuDriver", "turnip"),
                cyclesPreset = settings.optString("cyclesPreset", "balanced")
            )

            storage.upsertGame(entry)
            onProgress("done", 100, "Installed $cleanTitle", analysis.fileCount, analysis.totalBytes)
            Result.success(entry)
        } catch (e: Exception) {
            runCatching { targetDir.deleteRecursively() }
            Result.failure(e)
        } finally {
            runCatching { tempArchive.delete() }
        }
    }

    suspend fun extractArchiveToDir(uri: Uri, destDir: File): Result<Int> = withContext(Dispatchers.IO) {
        cancelled.set(false)
        val displayName = queryDisplayName(uri) ?: "runtime.zip"
        val lowerName = displayName.lowercase(Locale.ROOT)
        val tempArchive = File(storage.getTempRoot(), "rt_${UUID.randomUUID()}_${safeFileName(displayName)}")
        try {
            if (!destDir.exists()) destDir.mkdirs()
            copyUriToFile(uri, tempArchive, queryFileSize(uri)) { }
            val count = when {
                lowerName.endsWith(".zip") -> extractZip(tempArchive, destDir) { _, _, _ -> }.first
                lowerName.endsWith(".rar") -> extractRar(tempArchive, destDir) { _, _, _ -> }.first
                lowerName.endsWith(".7z") -> extractSevenZ(tempArchive, destDir) { _, _, _ -> }.first
                lowerName.endsWith(".tar.gz") || lowerName.endsWith(".tgz") -> extractTar(tempArchive, destDir, "gzip") { _, _, _ -> }.first
                lowerName.endsWith(".tar.xz") || lowerName.endsWith(".txz") -> extractTar(tempArchive, destDir, "xz") { _, _, _ -> }.first
                lowerName.endsWith(".tar") -> extractTar(tempArchive, destDir, "none") { _, _, _ -> }.first
                else -> throw IllegalArgumentException("Unsupported runtime pack format: $displayName")
            }
            Result.success(count)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            runCatching { tempArchive.delete() }
        }
    }

    private fun extractZip(
        src: File,
        destDir: File,
        cb: (String, Int, Long) -> Unit
    ): Pair<Int, Long> {
        var files = 0
        var bytes = 0L
        val buf = ByteArray(64 * 1024)
        ZipInputStream(BufferedInputStream(FileInputStream(src))).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                checkCancelled()
                val outFile = resolveSafeChild(destDir, entry.name)
                if (outFile != null) {
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            var read: Int
                            while (zis.read(buf).also { read = it } != -1) {
                                checkCancelled()
                                fos.write(buf, 0, read)
                                bytes += read
                            }
                        }
                        files++
                        cb(outFile.name, files, bytes)
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return files to bytes
    }

    private fun extractRar(
        src: File,
        destDir: File,
        cb: (String, Int, Long) -> Unit
    ): Pair<Int, Long> {
        var files = 0
        var bytes = 0L
        Archive(src).use { archive ->
            var fh = archive.nextFileHeader()
            while (fh != null) {
                checkCancelled()
                val rawName = fh.fileName ?: ""
                val outFile = resolveSafeChild(destDir, rawName)
                if (outFile != null) {
                    if (fh.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            archive.extractFile(fh, fos)
                        }
                        files++
                        bytes += outFile.length()
                        cb(outFile.name, files, bytes)
                    }
                }
                fh = archive.nextFileHeader()
            }
        }
        return files to bytes
    }

    private fun extractSevenZ(
        src: File,
        destDir: File,
        cb: (String, Int, Long) -> Unit
    ): Pair<Int, Long> {
        var files = 0
        var bytes = 0L
        val buf = ByteArray(64 * 1024)
        SevenZFile.builder().setFile(src).get().use { sz ->
            var entry = sz.nextEntry
            while (entry != null) {
                checkCancelled()
                val outFile = resolveSafeChild(destDir, entry.name)
                if (outFile != null) {
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            var read: Int
                            while (sz.read(buf).also { read = it } != -1) {
                                checkCancelled()
                                fos.write(buf, 0, read)
                                bytes += read
                            }
                        }
                        files++
                        cb(outFile.name, files, bytes)
                    }
                }
                entry = sz.nextEntry
            }
        }
        return files to bytes
    }

    private fun extractTar(
        src: File,
        destDir: File,
        compression: String,
        cb: (String, Int, Long) -> Unit
    ): Pair<Int, Long> {
        var files = 0
        var bytes = 0L
        val buf = ByteArray(64 * 1024)
        val rawIn: InputStream = BufferedInputStream(FileInputStream(src))
        val decompressed: InputStream = when (compression) {
            "gzip" -> GzipCompressorInputStream(rawIn)
            "xz" -> XZCompressorInputStream(rawIn)
            else -> rawIn
        }
        TarArchiveInputStream(decompressed).use { tis ->
            var entry = tis.nextEntry
            while (entry != null) {
                checkCancelled()
                val outFile = resolveSafeChild(destDir, entry.name)
                if (outFile != null) {
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            var read: Int
                            while (tis.read(buf).also { read = it } != -1) {
                                checkCancelled()
                                fos.write(buf, 0, read)
                                bytes += read
                            }
                        }
                        files++
                        cb(outFile.name, files, bytes)
                    }
                }
                entry = tis.nextEntry
            }
        }
        return files to bytes
    }

    private fun resolveSafeChild(destDir: File, rawName: String): File? {
        val normalized = rawName.replace('\\', '/').trimStart('/')
        if (normalized.isBlank()) return null
        val segments = normalized.split("/")
        if (segments.any { it == ".." }) return null

        val rootCanonical = destDir.canonicalPath
        val target = File(destDir, normalized)
        val targetCanonical = target.canonicalPath
        return if (targetCanonical.startsWith(rootCanonical + File.separator)) target else null
    }

    private fun copyUriToFile(uri: Uri, dest: File, totalHint: Long, onCopied: (Long) -> Unit) {
        val buf = ByteArray(128 * 1024)
        var copied = 0L
        var lastEmit = 0L
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(dest).use { output ->
                var read: Int
                while (input.read(buf).also { read = it } != -1) {
                    checkCancelled()
                    output.write(buf, 0, read)
                    copied += read
                    if (copied - lastEmit > 2 * 1024 * 1024 || (totalHint > 0 && copied >= totalHint)) {
                        lastEmit = copied
                        onCopied(copied)
                    }
                }
            }
        } ?: throw IllegalStateException("Could not open selected file stream.")
    }

    private fun checkCancelled() {
        if (cancelled.get()) {
            throw InterruptedException("Installation cancelled by user.")
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }

    private fun queryFileSize(uri: Uri): Long {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L
            } ?: -1L
        }.getOrDefault(-1L)
    }

    private fun safeFileName(name: String): String =
        name.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(80)
}
