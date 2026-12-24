package com.zcshou.gogogo.run.diagnostics

import android.Manifest
import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

internal data class SystemChecks(val text: String, val warnings: List<String>) {
    companion object {
        fun read(context: Context, permission: String): SystemChecks {
            val warnings = mutableListOf<String>()
            fun flag(test: () -> Boolean?) = runCatching(test).getOrNull()
            fun Boolean?.label(yes: String = "开启", no: String = "关闭") = when (this) {
                true -> yes
                false -> no
                null -> "未知"
            }
            val power = context.getSystemService(PowerManager::class.java)
            val manager = context.getSystemService(LocationManager::class.java)
            val modern = Build.VERSION.SDK_INT >= 28
            @Suppress("DEPRECATION")
            val location = flag {
                if (Build.VERSION.SDK_INT >= 28) manager?.isLocationEnabled
                else Settings.Secure.getInt(context.contentResolver, Settings.Secure.LOCATION_MODE) != 0
            }
            val gps = flag { manager?.isProviderEnabled(LocationManager.GPS_PROVIDER) }
            val restricted = flag {
                if (Build.VERSION.SDK_INT >= 28) context.getSystemService(ActivityManager::class.java)?.isBackgroundRestricted
                else null
            }
            val exempt = flag { power?.isIgnoringBatteryOptimizations(context.packageName) }
            val saving = flag { power?.isPowerSaveMode }
            val background = if (Build.VERSION.SDK_INT < 29) "无独立权限"
                else if (context.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
                    PackageManager.PERMISSION_GRANTED) "已授权" else "未授权（前台定位不一定需要）"
            if (permission != "精确") warnings.add("云迹缺少精确定位权限")
            if (location == false || gps == false) warnings.add("系统定位或 GPS 未打开")
            if (restricted == true) warnings.add("系统限制云迹后台运行")
            if (saving == true) warnings.add("省电模式已开启，留意后台更新")
            val body = buildString {
                appendLine("系统环境  ·  云迹")
                appendLine("系统定位 ${location.label()}  ·  GPS ${gps.label()}")
                appendLine("定位权限 $permission  ·  后台定位 $background")
                appendLine("省电模式 ${saving.label()}  ·  电池优化 ${exempt.label("已豁免", "未豁免")}")
                appendLine("系统后台限制  ${if (modern) restricted.label("受限", "未报告限制") else "系统不支持查询"}")
                append("厂商自启动、后台冻结等策略需在系统设置核实。")
            }
            return SystemChecks(body, warnings)
        }
    }
}
