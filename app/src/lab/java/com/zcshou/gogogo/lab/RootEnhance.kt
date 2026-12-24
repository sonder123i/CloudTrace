package com.zcshou.gogogo.lab

import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Lab 的 Root 小工具：只做两件事——用 appops 给 Lab 自己授权模拟定位、检查 LSPosed 是否安装。
 * 任何失败都返回可读文本，不抛异常。
 */
internal object RootEnhance {

    fun shell(command: String, timeoutSeconds: Long = 12): String {
        return try {
            val p = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            p.outputStream.close()
            if (!p.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                p.destroyForcibly()
                "执行超时"
            } else {
                p.inputStream.bufferedReader().use { it.readText() }.trim()
            }
        } catch (_: IOException) {
            "未发现可用的 su"
        } catch (_: SecurityException) {
            "Root 请求受限"
        } catch (_: InterruptedException) {
            "已取消"
        }
    }

    /** appops 的 mock_location 是「选择模拟位置信息应用」背后的同一个开关。 */
    fun grantMockLocation(pkg: String): String {
        shell("appops set $pkg android:mock_location allow")
        val got = shell("appops get $pkg android:mock_location")
        return if (got.contains("allow", ignoreCase = true)) {
            "已通过 Root 授权模拟定位：$pkg"
        } else {
            "授权未确认：$got"
        }
    }

    fun lsposedStatus(): String {
        val out = shell("pm list packages | grep -i lsposed")
        return if (out.contains("package:", ignoreCase = true)) {
            "已安装 LSPosed 管理器"
        } else {
            "未检测到 LSPosed 管理器；需先安装 LSPosed 并启用「云迹 Lab」模块"
        }
    }
}
