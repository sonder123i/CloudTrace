package com.zcshou.gogogo.lab

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.zcshou.gogogo.lab.hook.LabHookPolicy
import com.zcshou.gogogo.run.guard.EnvGuardManager
import java.io.File

internal data class LabEnv(
    val root: Boolean = false,
    val zygisk: Boolean = false,
    val lsposed: Boolean = false,
    val lsposedActive: Boolean = false,
    val moduleRegistered: Boolean = false,
    val moduleEnabled: Boolean = false,
    val scope: Set<String> = emptySet(),
    val mockAllowed: Boolean = false,
    val targets: List<String> = emptyList(),
    val hookSeen: Boolean = false,
) {
    val scopeReady: Boolean get() = targets.isNotEmpty() && targets.all { it in scope }
    val ready: Boolean get() = root && zygisk && lsposed && lsposedActive &&
        moduleEnabled && scopeReady && mockAllowed && targets.isNotEmpty()
}

/** Lab 环境检查：只读 root 状态与 LSPosed 配置，不改系统。 */
internal object LabEnvironment {
    private const val LSPD_DB = "/data/adb/lspd/config/modules_config.db"
    private const val ZYGISK_DIR = "/data/adb/modules/zygisksu"
    private const val LSPOSED_DIR = "/data/adb/modules/zygisk_lsposed"

    fun installedTargets(context: Context): List<String> =
        LabHookPolicy.targetPackages.filter { pkg ->
            runCatching { context.packageManager.getPackageInfo(pkg, 0); true }.getOrDefault(false)
        }

    fun check(context: Context): LabEnv {
        val targets = installedTargets(context)
        val mock = EnvGuardManager.isMockLocationAllowed(context)
        val root = RootEnhance.shell("id -u").trim() == "0"
        if (!root) return LabEnv(mockAllowed = mock, targets = targets)

        val zygisk = exists(ZYGISK_DIR) && !exists("$ZYGISK_DIR/disable")
        val lsposed = exists(LSPOSED_DIR) && !exists("$LSPOSED_DIR/disable")
        val active = RootEnhance.shell("$LSPOSED_DIR/lspctl status 2>/dev/null")
            .contains("System server: connected")
        val (registered, enabled, scope) = readLsposedConfig(context)
        val hookSeen = RootEnhance.shell(
            "grep -h 'CloudTraceLab hook loaded' /data/adb/lspd/log/verbose_*.log 2>/dev/null | tail -1"
        ).contains("CloudTraceLab hook loaded")

        return LabEnv(
            root = true,
            zygisk = zygisk,
            lsposed = lsposed,
            lsposedActive = active,
            moduleRegistered = registered,
            moduleEnabled = enabled,
            scope = scope,
            mockAllowed = mock,
            targets = targets,
            hookSeen = hookSeen,
        )
    }

    private fun exists(path: String): Boolean =
        RootEnhance.shell("[ -e '$path' ] && echo 1 || echo 0").trim() == "1"

    private fun readLsposedConfig(context: Context): Triple<Boolean, Boolean, Set<String>> {
        val dbFile = File(context.cacheDir, "lab_lspd.db")
        val walFile = File(context.cacheDir, "lab_lspd.db-wal")
        runCatching {
            dbFile.delete()
            walFile.delete()
            RootEnhance.shell(
                "cp '$LSPD_DB' '${dbFile.absolutePath}' 2>/dev/null; " +
                    "cp '${LSPD_DB}-wal' '${walFile.absolutePath}' 2>/dev/null; " +
                    "chmod 644 '${dbFile.absolutePath}' '${walFile.absolutePath}' 2>/dev/null; true"
            )
        }
        if (!dbFile.exists()) return Triple(false, false, emptySet())
        return try {
            val db = SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
            try {
                val pkg = context.packageName
                val registered = db.rawQuery(
                    "select 1 from modules where module_pkg_name=? limit 1", arrayOf(pkg)
                ).use { it.moveToFirst() }
                val enabled = db.rawQuery(
                    "select enabled from modules_state where module_pkg_name=? and user_id=0",
                    arrayOf(pkg)
                ).use { it.moveToFirst() && it.getInt(0) == 1 }
                val scope = mutableSetOf<String>()
                db.rawQuery(
                    "select app_pkg_name from scope where module_pkg_name=? and user_id=0",
                    arrayOf(pkg)
                ).use { c -> while (c.moveToNext()) scope += c.getString(0) }
                Triple(registered, enabled, scope)
            } finally {
                db.close()
            }
        } catch (_: Throwable) {
            Triple(false, false, emptySet())
        }
    }
}
