package com.pocketpc.emu.core

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import com.github.junrar.Archive
import com.pocketpc.emu.model.GameEntry
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import java.util.zip.ZipInputStream

/**
 * Streaming SAF-safe extractor supporting .zip, .rar (up to RAR7 via junrar 8.1.2),
 * .7z, .tar, .tar.gz/.tgz, .tar.xz/.txz, .tar.bz2, and .jsdos bundles.
 * Reports exact exception class & message instead of generic "game import failed".
 */
object ArchiveInstaller {

    data class Result(
        val entry: GameEntry?,
        val errorMessage: String?
    )

    fun importFromUri(
        context: Context,
        uri: Uri,
        onProgress: (String, String) -> Unit
    ): Result {
        val (displayName, reportedSize) = queryFileMeta(context, uri)
        val lowerName = displayName.lowercase()
        val id = UUID.randomUUID().toString().take(8)
        val title = displayName
            .replace(Regex("""\.(tar\.gz|tar\.xz|tar\.bz2|tgz|txz|zip|rar|7z|tar|jsdos)$""", RegexOption.IGNORE_CASE), "")
            .replace('_', ' ')
            .trim()
            .ifBlank { "PC Game $id" }

        val gamesRoot = File(context.filesDir, "games").apply { mkdirs() }
        val gameDir = File(gamesRoot, id).apply { mkdirs() }
        val cacheDir = File(context.cacheDir, "imports").apply { mkdirs() }
        var tempArchive: File? = null

        return try {
            val freeBytes = StatFs(context.filesDir.absolutePath).availableBytes
            if (reportedSize > 0 && freeBytes < reportedSize * 2L) {
                throw IOException(
                    "Low storage: need ~${DeviceProfiler.formatBytes(reportedSize * 2L)}, " +
                        "have ${DeviceProfiler.formatBytes(freeBytes)} free."
                )
            }

            var scanName = displayName
            if (lowerName.endsWith(".jsdos")) {
                onProgress("Importing JS-DOS bundle", displayName)
                val safeFileName = displayName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                scanName = safeFileName
                val dest = File(gameDir, safeFileName)
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(dest).use { out -> input.copyTo(out, 64 * 1024) }
                } ?: throw IOException("Cannot open content URI stream for $displayName")
            } else if (lowerName.endsWith(".rar") || lowerName.endsWith(".7z")) {
                // Copy SAF stream to a local temp file because RAR/7z need seekable/random reads
                tempArchive = File(cacheDir, "tmp_$id.arc")
                onProgress("Staging archive", "Reading $displayName...")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(tempArchive).use { out -> input.copyTo(out, 64 * 1024) }
                } ?: throw IOException("Cannot open content URI stream for $displayName")

                if (lowerName.endsWith(".rar")) {
                    extractRar(tempArchive, gameDir, onProgress)
                } else {
                    extract7z(tempArchive, gameDir, onProgress)
                }
            } else if (lowerName.endsWith(".zip")) {
                context.contentResolver.openInputStream(uri)?.use { raw ->
                    extractZip(raw, gameDir, onProgress)
                } ?: throw IOException("Cannot open content URI stream for $displayName")
            } else if (
                lowerName.endsWith(".tar") || lowerName.endsWith(".tar.gz") ||
                lowerName.endsWith(".tgz") || lowerName.endsWith(".tar.xz") ||
                lowerName.endsWith(".txz") || lowerName.endsWith(".tar.bz2")
            ) {
                context.contentResolver.openInputStream(uri)?.use { raw ->
                    extractTar(raw, lowerName, gameDir, onProgress)
                } ?: throw IOException("Cannot open content URI stream for $displayName")
            } else {
                // Fallback: sniff magic bytes from first 8 bytes
                tempArchive = File(cacheDir, "tmp_$id.bin")
                onProgress("Detecting archive format", displayName)
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(tempArchive).use { out -> input.copyTo(out, 64 * 1024) }
                } ?: throw IOException("Cannot open content URI stream for $displayName")
                val magic = ByteArray(8)
                FileInputStream(tempArchive).use { it.read(magic) }
                when {
                    magic[0] == 0x52.toByte() && magic[1] == 0x61.toByte() && magic[2] == 0x72.toByte() ->
                        extractRar(tempArchive, gameDir, onProgress)
                    magic[0] == 0x50.toByte() && magic[1] == 0x4B.toByte() ->
                        FileInputStream(tempArchive).use { extractZip(it, gameDir, onProgress) }
                    magic[0] == 0x37.toByte() && magic[1] == 0x7A.toByte() ->
                        extract7z(tempArchive, gameDir, onProgress)
                    else -> throw IOException("Unsupported format: $displayName. Use .zip, .rar, .7z, .tar*, or .jsdos.")
                }
            }

            onProgress("Scanning game files", "Detecting executables...")
            val scan = GameScanner.scan(gameDir, scanName)
            val totalSize = gameDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            if (totalSize == 0L) {
                throw IOException("Archive extracted 0 bytes (empty or password-protected).")
            }

            val entry = GameEntry(
                id = id,
                title = title,
                folderPath = gameDir.absolutePath,
                entryExe = scan.primaryExe,
                candidateExes = scan.allCandidates,
                platform = scan.platform,
                sizeBytes = totalSize,
                addedAtMs = System.currentTimeMillis(),
                dxHint = scan.dxHint
            )
            Result(entry = entry, errorMessage = null)
        } catch (t: Throwable) {
            gameDir.deleteRecursively()
            val msg = "${t.javaClass.simpleName}: ${t.message ?: "unexpected error"}"
            Result(entry = null, errorMessage = msg)
        } finally {
            tempArchive?.delete()
        }
    }

    private fun extractZip(
        raw: java.io.InputStream,
        destDir: File,
        onProgress: (String, String) -> Unit
    ) {
        val canonicalRoot = destDir.canonicalPath + File.separator
        var count = 0
        ZipInputStream(BufferedInputStream(raw, 64 * 1024)).use { zis ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val entry = zis.nextEntry ?: break
                if (entry.name.isNullOrBlank()) { zis.closeEntry(); continue }
                val outFile = safeResolve(destDir, canonicalRoot, entry.name)
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { out ->
                        var read: Int
                        while (zis.read(buf).also { read = it } != -1) {
                            out.write(buf, 0, read)
                        }
                    }
                    count++
                    if (count % 25 == 0) {
                        onProgress("Extracting ZIP", "$count files unpacked...")
                    }
                }
                zis.closeEntry()
            }
        }
    }

    private fun extractRar(
        rarFile: File,
        destDir: File,
        onProgress: (String, String) -> Unit
    ) {
        val canonicalRoot = destDir.canonicalPath + File.separator
        var count = 0
        Archive(rarFile).use { archive ->
            while (true) {
                val fh = archive.nextFileHeader() ?: break
                val rawName = fh.fileName
                if (rawName.isNullOrBlank()) continue
                val cleanName = rawName.replace('\\', '/')
                val outFile = safeResolve(destDir, canonicalRoot, cleanName)
                if (fh.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { out ->
                        archive.extractFile(fh, out)
                    }
                    count++
                    if (count % 15 == 0) {
                        onProgress("Extracting RAR", "$count files (${outFile.name})")
                    }
                }
            }
        }
    }

    private fun extract7z(
        sevenZFile: File,
        destDir: File,
        onProgress: (String, String) -> Unit
    ) {
        val canonicalRoot = destDir.canonicalPath + File.separator
        val buf = ByteArray(64 * 1024)
        var count = 0
        SevenZFile.builder().setFile(sevenZFile).get().use { sz ->
            while (true) {
                val entry = sz.nextEntry ?: break
                if (entry.name.isNullOrBlank()) continue
                val outFile = safeResolve(destDir, canonicalRoot, entry.name)
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { out ->
                        var read: Int
                        while (sz.read(buf).also { read = it } != -1) {
                            out.write(buf, 0, read)
                        }
                    }
                    count++
                    if (count % 20 == 0) {
                        onProgress("Extracting 7z", "$count files unpacked...")
                    }
                }
            }
        }
    }

    private fun extractTar(
        raw: java.io.InputStream,
        lowerName: String,
        destDir: File,
        onProgress: (String, String) -> Unit
    ) {
        val buffered = BufferedInputStream(raw, 64 * 1024)
        val compressed = when {
            lowerName.endsWith(".tar.gz") || lowerName.endsWith(".tgz") -> GzipCompressorInputStream(buffered)
            lowerName.endsWith(".tar.xz") || lowerName.endsWith(".txz") -> XZCompressorInputStream(buffered)
            lowerName.endsWith(".tar.bz2") -> BZip2CompressorInputStream(buffered)
            else -> buffered
        }
        val canonicalRoot = destDir.canonicalPath + File.separator
        val buf = ByteArray(64 * 1024)
        var count = 0
        TarArchiveInputStream(compressed).use { tis ->
            while (true) {
                val entry = tis.nextEntry ?: break
                if (entry.name.isNullOrBlank()) continue
                val outFile = safeResolve(destDir, canonicalRoot, entry.name)
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    FileOutputStream(outFile).use { out ->
                        var read: Int
                        while (tis.read(buf).also { read = it } != -1) {
                            out.write(buf, 0, read)
                        }
                    }
                    count++
                    if (count % 20 == 0) {
                        onProgress("Extracting TAR", "$count files unpacked...")
                    }
                }
            }
        }
    }

    private fun safeResolve(destDir: File, canonicalRoot: String, entryName: String): File {
        val sanitized = entryName.replace('\\', '/').trimStart('/')
        val outFile = File(destDir, sanitized)
        val canonicalTarget = outFile.canonicalPath
        if (!canonicalTarget.startsWith(canonicalRoot) && canonicalTarget != destDir.canonicalPath) {
            throw SecurityException("Blocked unsafe archive path: $entryName")
        }
        return outFile
    }

    private fun queryFileMeta(context: Context, uri: Uri): Pair<String, Long> {
        var name = "game_archive.zip"
        var size = -1L
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0 && !c.isNull(nameIdx)) name = c.getString(nameIdx)
                if (sizeIdx >= 0 && !c.isNull(sizeIdx)) size = c.getLong(sizeIdx)
            }
        }
        return name to size
    }
}
