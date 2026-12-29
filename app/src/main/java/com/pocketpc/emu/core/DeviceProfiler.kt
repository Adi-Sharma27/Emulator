package com.pocketpc.emu.core

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.StatFs
import java.util.Locale
import com.pocketpc.emu.model.DeviceGpuProfile

object DeviceProfiler {

    fun inspect(context: Context): DeviceGpuProfile {
        val model = Build.MODEL ?: "Android Device"
        val lowerModel = model.lowercase()
        val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (Build.SOC_MODEL ?: "").lowercase()
        } else {
            ""
        }
        val hardware = (Build.HARDWARE ?: "").lowercase()
        val board = (Build.BOARD ?: "").lowercase()

        // Motorola Edge 40 runs MediaTek Dimensity 8020 (MT6891) with ARM Mali-G77 MC9
        val isMali = lowerModel.contains("edge 40") ||
            soc.startsWith("mt") ||
            hardware.startsWith("mt") ||
            board.startsWith("mt") ||
            soc.contains("dimensity") ||
            soc.contains("exynos")
        val isAdreno = soc.contains("sm") || soc.contains("qcom") || hardware.contains("qcom")

        val hasVulkan = context.packageManager.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL)

        val recommendedDriver = when {
            isMali -> "System Vulkan / Vortek (Turnip is Adreno-only)"
            isAdreno -> "Mesa Turnip (Adreno)"
            else -> "System Vulkan / Vortek"
        }

        val recommendedDxWrapper = when {
            isMali -> "DXVK 1.10.3 (low-extension Vulkan) or WineD3D (DX9 OpenGL)"
            else -> "DXVK 2.x / VKD3D-Proton"
        }

        val stat = StatFs(context.filesDir.absolutePath)
        val freeBytes = stat.availableBytes

        return DeviceGpuProfile(
            model = model,
            androidVersion = "Android ${Build.VERSION.RELEASE}",
            abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown",
            isMali = isMali,
            isAdreno = isAdreno,
            hasVulkan = hasVulkan,
            recommendedDriver = recommendedDriver,
            recommendedDxWrapper = recommendedDxWrapper,
            freeBytes = freeBytes
        )
    }

    fun formatBytes(bytes: Long): String {
        return when {
            bytes >= 1_073_741_824L -> String.format(Locale.US, "%.1f GB", bytes / 1_073_741_824.0)
            bytes >= 1_048_576L -> String.format(Locale.US, "%.1f MB", bytes / 1_048_576.0)
            bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
            else -> "$bytes B"
        }
    }
}
