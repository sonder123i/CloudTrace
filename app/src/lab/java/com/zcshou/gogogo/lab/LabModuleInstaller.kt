package com.zcshou.gogogo.lab

import android.content.Context
import java.io.File

/**
 * 把 Lab 内置的 Zygisk Next / LSPosed zip 通过 KernelSU 或 Magisk 的模块安装器装进系统。
 * 只在 Lab 版里可用，需要 root 授权。
 */
internal object LabModuleInstaller {

    const val ASSET_ZYGISK = "lab/zygisk-next.zip"
    const val ASSET_LSPOSED = "lab/lsposed.zip"

    fun install(context: Context, assetPath: String, label: String): String {
        val out = File(context.cacheDir, File(assetPath).name)
        try {
            context.assets.open(assetPath).use { input ->
                out.outputStream().use { output -> input.copyTo(output) }
            }
        } catch (e: Exception) {
            return "$label：读取内置组件失败（${e.message}）"
        }
        val ksud = RootEnhance.shell("ls /data/adb/ksud 2>/dev/null").trim()
        val command = if (ksud.isNotEmpty()) {
            "/data/adb/ksud module install '${out.absolutePath}'"
        } else {
            "magisk --install-module '${out.absolutePath}'"
        }
        val result = RootEnhance.shell(command, 180)
        val ok = result.contains("success", ignoreCase = true) ||
            result.contains("Done", ignoreCase = true)
        if (ok && label.contains("LSPosed")) {
            // LSPosed 的 manager.apk 不会自动装成普通应用。顺手装上，新手才找得到「LSPosed 管理器」。
            for (path in listOf(
                "/data/adb/modules_update/zygisk_lsposed/manager.apk",
                "/data/adb/modules/zygisk_lsposed/manager.apk",
            )) {
                val r = RootEnhance.shell("pm install -r '$path' 2>&1")
                if (r.contains("Success", ignoreCase = true)) break
            }
        }
        return if (ok) {
            "$label 已安装，重启后生效"
        } else {
            "$label 安装失败：${result.takeLast(160).replace('\n', ' ')}"
        }
    }

    fun reboot(): String = RootEnhance.shell("reboot", 5).ifBlank { "正在重启…" }
}
