package com.pocketpc.emu.runtime

import com.pocketpc.emu.model.GameEntry
import com.pocketpc.emu.storage.StorageRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.atomic.AtomicReference

class ContainerLauncher(
    private val storage: StorageRepository,
    private val runtimeManager: RuntimeManager
) {
    private val activeProcess = AtomicReference<Process?>(null)
    private var readerJob: Job? = null

    fun prepareAndLaunch(
        scope: CoroutineScope,
        game: GameEntry,
        launchMode: String,
        onLog: (String) -> Unit,
        onExit: (Int, String) -> Unit
    ): JSONObject {
        stopActive()

        val settings = storage.getSettingsJson()
        val aspect = if (game.aspectOverride == "global") settings.optString("aspectRatio", "16:9") else game.aspectOverride
        val targetExe = if (launchMode == "setup" && !game.setupExe.isNullOrBlank()) game.setupExe else game.mainExe

        val containerDir = File(storage.getContainersRoot(), game.id)
        if (!containerDir.exists()) containerDir.mkdirs()

        val statuses = runtimeManager.getAllStatuses().associateBy { it.id }

        if (game.coreType == "dos") {
            val confFile = writeDosBoxConfig(containerDir, game, targetExe, aspect)
            onLog("[DOS] Generated config: ${confFile.name} | Aspect: $aspect | Preset: ${game.cyclesPreset}")
            onLog("[DOS] Target executable: ${targetExe.ifBlank { "(none detected)" }}")

            val dosStatus = statuses["dosbox"]
            if (dosStatus == null || !dosStatus.installed) {
                onLog("[INFO] Native DOS runtime pack is NOT installed yet.")
                onLog("[INFO] Open the Cores tab -> Import Pack -> DOS Core (dosbox-x / dosbox).")
                onLog("[INFO] Expected binary path: ${runtimeManager.getPackDir("dosbox").absolutePath}/bin/dosbox-x")
                return JSONObject().apply {
                    put("started", false)
                    put("reason", "missing_runtime")
                    put("missingPacks", "dosbox")
                    put("configPath", confFile.absolutePath)
                }
            }

            return startProcess(
                scope = scope,
                cmd = listOf(dosStatus.binaryPath, "-conf", confFile.absolutePath),
                envOverrides = mapOf("SDL_VIDEODRIVER" to "android"),
                workDir = File(game.installDir),
                onLog = onLog,
                onExit = onExit
            )
        } else {
            val pfxDir = scaffoldWineContainer(containerDir, game, targetExe, aspect)
            onLog("[WIN] Prepared Wine container prefix: ${pfxDir.absolutePath}")
            onLog("[WIN] Profile: ${game.windowsCore} | Translator: ${game.translator} | Wrapper: ${game.graphicsWrapper} | GPU: ${game.gpuDriver}")
            onLog("[WIN] Aspect: $aspect | Target: ${targetExe.ifBlank { "(none detected)" }}")

            val missing = mutableListOf<String>()
            val wine = statuses["wine"]
            val translator = statuses["translator"]
            if (wine == null || !wine.installed) missing.add("wine")
            if (game.exeType != "windows_arm64" && (translator == null || !translator.installed)) {
                missing.add("translator (box64/fex-emu)")
            }

            if (missing.isNotEmpty()) {
                onLog("[INFO] Missing native runtime pack(s): ${missing.joinToString(", ")}")
                onLog("[INFO] Import ARM64 runtime packs inside the Cores tab to execute Windows PE binaries natively.")
                onLog("[INFO] Container configuration & dxvk.conf were saved cleanly and are ready once packs are installed.")
                return JSONObject().apply {
                    put("started", false)
                    put("reason", "missing_runtime")
                    put("missingPacks", missing.joinToString(", "))
                    put("configPath", File(containerDir, "container.json").absolutePath)
                }
            }

            val exeFile = File(game.installDir, targetExe)
            val env = buildMap {
                put("WINEPREFIX", pfxDir.absolutePath)
                put("WINEARCH", if (game.exeType == "windows_pe64") "win64" else "win32")
                put("BOX64_DYNAREC", "1")
                put("BOX64_DYNAREC_SAFEFLAGS", "1")
                put("DXVK_CONFIG_FILE", File(containerDir, "dxvk.conf").absolutePath)
                put("DXVK_HUD", "fps")
                put("MESA_VK_WSI_PRESENT_MODE", "mailbox")
                put("POCKETPC_ASPECT", aspect)
            }
            val cmd = if (game.exeType == "windows_arm64") {
                listOf(wine!!.binaryPath, exeFile.absolutePath)
            } else {
                listOf(translator!!.binaryPath, wine!!.binaryPath, exeFile.absolutePath)
            }
            return startProcess(
                scope = scope,
                cmd = cmd,
                envOverrides = env,
                workDir = exeFile.parentFile ?: File(game.installDir),
                onLog = onLog,
                onExit = onExit
            )
        }
    }

    private fun startProcess(
        scope: CoroutineScope,
        cmd: List<String>,
        envOverrides: Map<String, String>,
        workDir: File,
        onLog: (String) -> Unit,
        onExit: (Int, String) -> Unit
    ): JSONObject {
        return try {
            val pb = ProcessBuilder(cmd)
            pb.directory(if (workDir.exists()) workDir else storage.getContainersRoot())
            pb.redirectErrorStream(true)
            pb.environment().putAll(envOverrides)

            onLog("[EXEC] ${cmd.joinToString(" ")}")
            val proc = pb.start()
            activeProcess.set(proc)

            readerJob = scope.launch(Dispatchers.IO) {
                try {
                    BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                        var line: String?
                        while (reader.readLine().also { line = it } != null) {
                            onLog(line!!)
                        }
                    }
                    val code = proc.waitFor()
                    onExit(code, "Process exited with code $code")
                } catch (e: Exception) {
                    onExit(-1, e.message ?: "Process stopped")
                } finally {
                    activeProcess.compareAndSet(proc, null)
                }
            }
            JSONObject().apply {
                put("started", true)
                put("command", cmd.joinToString(" "))
            }
        } catch (e: Exception) {
            onLog("[ERROR] Failed to launch process: ${e.message}")
            JSONObject().apply {
                put("started", false)
                put("reason", "exec_error")
                put("message", e.message ?: "Unknown launch error")
            }
        }
    }

    fun stopActive() {
        readerJob?.cancel()
        readerJob = null
        val proc = activeProcess.getAndSet(null)
        if (proc != null) {
            runCatching { proc.destroyForcibly() }
        }
    }

    private fun writeDosBoxConfig(
        containerDir: File,
        game: GameEntry,
        targetExe: String,
        aspect: String
    ): File {
        val cycles = when (game.cyclesPreset) {
            "max" -> "max"
            "turbo" -> "fixed 60000"
            "compatible" -> "fixed 3000"
            else -> "auto"
        }
        val aspectFlag = if (aspect == "stretch") "false" else "true"
        val exeWin = targetExe.replace('/', '\\')
        val conf = """
            [sdl]
            fullscreen=true
            output=opengl
            autolock=true

            [render]
            aspect=$aspectFlag
            frameskip=0

            [cpu]
            core=auto
            cputype=auto
            cycles=$cycles

            [autoexec]
            @echo off
            mount c "${game.installDir}"
            c:
            ${if (exeWin.isNotBlank()) exeWin else "dir"}
        """.trimIndent()
        val f = File(containerDir, "dosbox.conf")
        f.writeText(conf, Charsets.UTF_8)
        return f
    }

    private fun scaffoldWineContainer(
        containerDir: File,
        game: GameEntry,
        targetExe: String,
        aspect: String
    ): File {
        val pfx = File(containerDir, "pfx")
        File(pfx, "drive_c/windows/system32").mkdirs()
        File(pfx, "drive_c/users/pocketpc/Documents").mkdirs()

        val resolution = when (aspect) {
            "16:9" -> "1280x720"
            "4:3" -> "1024x768"
            "3:2" -> "1080x720"
            "16:10" -> "1280x800"
            else -> "1280x720"
        }

        val dxvkConf = """
            dxgi.syncInterval = 0
            d3d9.presentInterval = 0
            d3d11.cachedDynamicResources = c
            dxvk.enableAsync = true
        """.trimIndent()
        File(containerDir, "dxvk.conf").writeText(dxvkConf, Charsets.UTF_8)

        val meta = JSONObject().apply {
            put("gameId", game.id)
            put("title", game.title)
            put("targetExe", targetExe)
            put("exeType", game.exeType)
            put("windowsCore", game.windowsCore)
            put("translator", game.translator)
            put("graphicsWrapper", game.graphicsWrapper)
            put("gpuDriver", game.gpuDriver)
            put("aspectRatio", aspect)
            put("virtualDesktop", resolution)
            put("updatedAt", System.currentTimeMillis())
        }
        File(containerDir, "container.json").writeText(meta.toString(2), Charsets.UTF_8)
        return pfx
    }
}
