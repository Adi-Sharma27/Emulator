package com.pocketpc.emu.core

import com.pocketpc.emu.model.GamePlatform
import java.io.File
import java.io.RandomAccessFile

data class ScanResult(
    val platform: GamePlatform,
    val primaryExe: String,
    val allCandidates: List<String>,
    val dxHint: String
)

/**
 * Inspects an extracted game directory without rejecting Windows PE games.
 * Import ALWAYS succeeds; platform detection only chooses the right launcher path.
 */
object GameScanner {

    private val IGNORED_EXES = setOf(
        "unins000.exe", "uninstall.exe", "dxsetup.exe", "vcredist_x86.exe",
        "vcredist_x64.exe", "vc_redist.x86.exe", "vc_redist.x64.exe", "setup.exe"
    )

    fun scan(gameDir: File, originalName: String): ScanResult {
        if (originalName.lowercase().endsWith(".jsdos")) {
            return ScanResult(GamePlatform.JSDOS, originalName, listOf(originalName), "")
        }

        val allFiles = gameDir.walkTopDown()
            .filter { it.isFile }
            .toList()

        val jsdosFile = allFiles.firstOrNull { it.extension.equals("jsdos", ignoreCase = true) }
        if (jsdosFile != null) {
            val rel = jsdosFile.relativeTo(gameDir).path
            return ScanResult(GamePlatform.JSDOS, rel, listOf(rel), "")
        }

        val exeCandidates = allFiles
            .filter {
                it.extension.equals("exe", ignoreCase = true) ||
                    it.extension.equals("com", ignoreCase = true) ||
                    it.extension.equals("bat", ignoreCase = true)
            }
            .sortedWith(
                compareBy<File>(
                    { it.name.lowercase() in IGNORED_EXES },
                    { it.relativeTo(gameDir).path.count { ch -> ch == File.separatorChar } },
                    { -it.length() }
                )
            )

        val relCandidates = exeCandidates.map { it.relativeTo(gameDir).path }

        val peExe = exeCandidates.firstOrNull {
            it.extension.equals("exe", ignoreCase = true) && detectPeBitness(it) != null
        }

        if (peExe != null) {
            val bits = detectPeBitness(peExe)
            val platform = if (bits == 64) GamePlatform.WINDOWS_PE64 else GamePlatform.WINDOWS_PE32
            val dxHint = detectDirectXHint(allFiles)
            return ScanResult(
                platform = platform,
                primaryExe = peExe.relativeTo(gameDir).path,
                allCandidates = relCandidates,
                dxHint = dxHint
            )
        }

        val dosExe = exeCandidates.firstOrNull()
        return if (dosExe != null) {
            ScanResult(
                platform = GamePlatform.DOS,
                primaryExe = dosExe.relativeTo(gameDir).path,
                allCandidates = relCandidates,
                dxHint = ""
            )
        } else {
            ScanResult(
                platform = GamePlatform.UNKNOWN,
                primaryExe = "",
                allCandidates = emptyList(),
                dxHint = ""
            )
        }
    }

    private fun detectPeBitness(file: File): Int? {
        return try {
            RandomAccessFile(file, "r").use { raf ->
                if (raf.length() < 0x100) return null
                val mz0 = raf.read()
                val mz1 = raf.read()
                if (mz0 != 0x4D || mz1 != 0x5A) return null // Not "MZ"
                raf.seek(0x3C)
                val b0 = raf.read()
                val b1 = raf.read()
                val b2 = raf.read()
                val b3 = raf.read()
                val peOffset = (b0 and 0xFF) or ((b1 and 0xFF) shl 8) or
                    ((b2 and 0xFF) shl 16) or ((b3 and 0xFF) shl 24)
                if (peOffset < 0 || peOffset + 6 >= raf.length()) return null
                raf.seek(peOffset.toLong())
                val sig = ByteArray(4)
                raf.readFully(sig)
                if (sig[0] != 'P'.code.toByte() || sig[1] != 'E'.code.toByte() ||
                    sig[2] != 0.toByte() || sig[3] != 0.toByte()
                ) {
                    return null
                }
                val m0 = raf.read()
                val m1 = raf.read()
                val machine = (m0 and 0xFF) or ((m1 and 0xFF) shl 8)
                when (machine) {
                    0x8664, 0xAA64 -> 64
                    0x014C -> 32
                    else -> 32
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun detectDirectXHint(files: List<File>): String {
        val names = files.map { it.name.lowercase() }.toSet()
        return when {
            names.any { it.startsWith("d3d12") } -> "DirectX 12"
            names.any { it.startsWith("d3d11") } -> "DirectX 11"
            names.any { it.startsWith("d3d10") } -> "DirectX 10"
            names.any { it.startsWith("d3d9") } -> "DirectX 9"
            names.any { it.startsWith("d3d8") } -> "DirectX 8"
            names.any { it.startsWith("ddraw") } -> "DirectDraw"
            else -> "Win32/DirectX"
        }
    }
}
