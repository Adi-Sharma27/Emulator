package com.pocketpc.emu.archive

import com.pocketpc.emu.model.AnalysisResult
import java.io.File
import java.io.RandomAccessFile
import java.util.Locale

object ExeAnalyzer {

    private val SETUP_NAMES = setOf(
        "setup.exe", "config.exe", "cfg.exe", "settings.exe", "launcher.exe",
        "options.exe", "install.exe", "sound.exe", "setsound.exe", "configure.exe",
        "setup.bat", "config.bat", "videocfg.exe"
    )

    private val IGNORED_EXES = setOf(
        "unins000.exe", "uninstall.exe", "uninst.exe", "vc_redist.x64.exe",
        "vc_redist.x86.exe", "dxsetup.exe", "dotnetfx.exe", "oalinst.exe",
        "crashhandler.exe", "crashreporter.exe", "dos4gw.exe"
    )

    fun analyzeDirectory(gameTitle: String, rootDir: File): AnalysisResult {
        val allFiles = rootDir.walkTopDown().filter { it.isFile }.toList()
        val totalBytes = allFiles.sumOf { it.length() }
        val fileCount = allFiles.size

        val isoFile = allFiles.firstOrNull { it.extension.lowercase(Locale.ROOT) == "iso" }
        val execFiles = allFiles.filter {
            val ext = it.extension.lowercase(Locale.ROOT)
            ext == "exe" || ext == "com" || ext == "bat"
        }

        val setupFile = execFiles.firstOrNull { SETUP_NAMES.contains(it.name.lowercase(Locale.ROOT)) }
        val candidateMains = execFiles.filter {
            val lower = it.name.lowercase(Locale.ROOT)
            !IGNORED_EXES.contains(lower) && !SETUP_NAMES.contains(lower)
        }

        val mainFile = candidateMains
            .sortedWith(
                compareBy<File> { it.parentFile?.absolutePath?.length ?: Int.MAX_VALUE }
                    .thenByDescending { it.length() }
            )
            .firstOrNull()
            ?: execFiles.firstOrNull()
            ?: isoFile

        val exeType = when {
            mainFile == null -> "unknown"
            mainFile.extension.lowercase(Locale.ROOT) == "iso" -> "iso"
            else -> inspectBinaryHeader(mainFile)
        }

        val coreType = when (exeType) {
            "windows_pe32", "windows_pe64", "windows_arm64" -> "windows"
            "dos" -> "dos"
            "iso" -> if (totalBytes > 750L * 1024L * 1024L) "windows" else "dos"
            else -> if (totalBytes > 120L * 1024L * 1024L) "windows" else "dos"
        }

        val graphicsHint = detectGraphicsWrapper(allFiles, coreType)
        val (profile, reason) = detectControllerProfile(gameTitle, allFiles, coreType)

        val relMain = mainFile?.relativeToOrSelf(rootDir)?.path?.replace('\\', '/') ?: ""
        val relSetup = setupFile?.relativeToOrSelf(rootDir)?.path?.replace('\\', '/')

        return AnalysisResult(
            mainExe = relMain,
            setupExe = relSetup,
            exeType = exeType,
            coreType = coreType,
            graphicsHint = graphicsHint,
            controllerProfile = profile,
            autoProfileReason = reason,
            totalBytes = totalBytes,
            fileCount = fileCount
        )
    }

    fun inspectBinaryHeader(file: File): String {
        val ext = file.extension.lowercase(Locale.ROOT)
        if (ext == "com" || ext == "bat") return "dos"
        if (file.length() < 2) return "unknown"

        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val b0 = raf.readUnsignedByte()
                val b1 = raf.readUnsignedByte()
                if (b0 != 0x4D || b1 != 0x5A) {
                    return@use "unknown"
                }
                if (raf.length() < 0x40) return@use "dos"
                raf.seek(0x3C)
                val peOffset = Integer.reverseBytes(raf.readInt()).toLong() and 0xFFFFFFFFL
                if (peOffset <= 0L || peOffset + 6L > raf.length()) {
                    return@use "dos"
                }
                raf.seek(peOffset)
                val sig = ByteArray(4)
                raf.readFully(sig)
                if (sig[0] == 0x50.toByte() && sig[1] == 0x45.toByte() && sig[2] == 0.toByte() && sig[3] == 0.toByte()) {
                    val machineLo = raf.readUnsignedByte()
                    val machineHi = raf.readUnsignedByte()
                    val machine = machineLo or (machineHi shl 8)
                    when (machine) {
                        0x8664 -> "windows_pe64"
                        0xAA64 -> "windows_arm64"
                        0x014C -> "windows_pe32"
                        else -> "windows_pe32"
                    }
                } else {
                    "dos"
                }
            }
        }.getOrDefault("unknown")
    }

    private fun detectGraphicsWrapper(files: List<File>, coreType: String): String {
        if (coreType == "dos") return "dosbox"
        val names = files.map { it.name.lowercase(Locale.ROOT) }.toSet()
        return when {
            names.any { it.contains("d3d12") } -> "vkd3d"
            names.any { it.contains("d3d11") || it.contains("d3d10") || it.contains("d3d9") || it.contains("d3d8") || it.contains("dxgi") } -> "dxvk"
            names.any { it.contains("ddraw") } -> "cnc-ddraw"
            names.any { it.contains("opengl") } -> "wined3d"
            else -> "dxvk"
        }
    }

    private fun detectControllerProfile(
        gameTitle: String,
        files: List<File>,
        coreType: String
    ): Pair<String, String> {
        val lowerTitle = gameTitle.lowercase(Locale.ROOT)
        val cfgText = StringBuilder()

        files.filter {
            val ext = it.extension.lowercase(Locale.ROOT)
            (ext == "cfg" || ext == "ini" || ext == "conf" || ext == "xml") && it.length() < 64 * 1024L
        }.take(8).forEach { f ->
            runCatching { cfgText.append(' ').append(f.readText(Charsets.UTF_8).lowercase(Locale.ROOT)) }
        }

        val combined = "$lowerTitle $cfgText"
        val hasSetup = files.any { SETUP_NAMES.contains(it.name.lowercase(Locale.ROOT)) }
        val setupNote = if (hasSetup) " (Control Panel detected)" else ""

        return when {
            Regex("halo|doom|quake|duke|wolf|fps|counter|shoot|mouselook|strafe|crosshair|sensitivity")
                .containsMatchIn(combined) -> "fps" to "FPS / mouselook keywords detected$setupNote"

            Regex("nfs|race|rally|drift|car|throttle|brake|steer|motor|grid|forza|burnout")
                .containsMatchIn(combined) -> "racing" to "Racing / steering keywords detected$setupNote"

            Regex("mortal|kombat|street|fighter|tekken|injustice|punch|kick|combo|arcade.*fight")
                .containsMatchIn(combined) -> "fighting" to "Fighting / combo input profile$setupNote"

            Regex("civ|age of|empire|craft|command|conquer|strategy|rts|simcity|tycoon|unit|minimap")
                .containsMatchIn(combined) -> "strategy" to "Strategy / pointer controls detected$setupNote"

            Regex("text|adventure|zork|quest|rpg.*dialog|terminal|dos prompt|console")
                .containsMatchIn(combined) && coreType == "dos" -> "keyboard" to "Keyboard-heavy DOS title detected$setupNote"

            else -> "arcade" to "Balanced universal touch layout$setupNote"
        }
    }
}
