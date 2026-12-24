package com.zcshou.gogogo.lab

import java.io.IOException
import java.util.concurrent.TimeUnit

/** Fixed read-only commands. Only booleans and counts leave the system shell. */
internal object RootGpsProbe {
    private const val QUERY = """
        id -u
        cmd location is-location-enabled 2>/dev/null || echo unknown
        dumpsys location 2>/dev/null | awk '
        /^( +)?gps provider:/ { gps=1 }
        /^( +)?[a-z]+ provider:/ && !/gps provider:/ { gps=0 }
        gps && /mock=true|mock provider|mocked=true/ { mock=1 }
        /mStarted=true/ { started=1 }
        /mStarted=false/ { stopped=1 }
        /mGnssCapabilities|GNSS Provider|mGnssHardwareModelName|GnssLocationProvider/ { gnss=1 }
        END {print "gps:" (gps+0) ":" (mock+0) ":" (started ? "on" : stopped ? "off" : "?") ":" (gnss+0)}'
    """

    fun check(): String {
        val process = try {
            ProcessBuilder("su", "-c", QUERY).redirectErrorStream(true).start()
        } catch (_: IOException) {
            return "未发现可用的 su，仍可使用下方 GPS 实测。"
        } catch (_: SecurityException) {
            return "Root 请求受限，仍可使用 GPS 实测。"
        }
        return try {
            process.outputStream.close()
            if (!process.waitFor(15, TimeUnit.SECONDS)) return "Root 请求超时，请确认授权后重试。"
            val text = process.inputStream.bufferedReader().use { it.readText() }
            describe(text)
        } catch (_: IOException) {
            "无法读取系统状态"
        } catch (_: InterruptedException) {
            "已取消"
        } finally {
            process.destroyForcibly()
        }
    }

    fun describe(text: String): String {
        val lines = text.trim().lines().map { it.trim() }
        val uid = lines.indexOf("0")
        if (uid < 0) return "未获得 Root 授权。普通定位功能仍可用。"
        val enabled = when (lines.getOrNull(uid + 1)) {
            "true" -> "已开启"
            "false" -> "已关闭，请打开系统定位"
            else -> "未知"
        }
        val fields = lines.firstOrNull { it.matches(Regex("gps:[01]:[01]:(on|off|[?]):[01]")) }?.split(':')
        val engine = when (fields?.get(3)) {
            "on" -> "运行中"
            "off" -> "未运行"
            else -> "未知"
        }
        return buildString {
            appendLine("Root 已授权  ·  系统定位 $enabled")
            appendLine("GPS 服务段 ${if (fields?.get(1) == "1") "可读" else "未识别"}  ·  引擎状态 $engine")
            if (fields?.get(2) == "1") appendLine("系统报告了模拟定位。请停止模拟后做基线测试。")
            if (fields?.get(4) != "1") append("未识别 GNSS 硬件信息，不能据此判断卫星数量。")
        }.trim()
    }
}
