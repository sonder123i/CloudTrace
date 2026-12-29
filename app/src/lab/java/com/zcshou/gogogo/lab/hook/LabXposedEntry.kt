package com.zcshou.gogogo.lab.hook

import android.location.GnssStatus
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XC_MethodReplacement
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 云迹 Lab 内置的 LSPosed 模块入口（只在 Lab 包里，标准版不包含）。
 *
 * 启用方式：在 LSPosed 管理器里启用「云迹 Lab」，作用域只勾选
 * 「运动世界校园」「步道乐跑」，然后重启这两个应用。
 *
 * 做的事（参考 LocationMockPro 的 hook 思路，只保留与定位信号相关的部分）：
 *  1. 抹掉 Location 的模拟定位标记：isFromMockProvider() / isMock() / extras 里的 mock 键；
 *  2. 把 GnssStatus 回调里的卫星状态换成 12 GPS + 5 北斗、全部参与定位；
 *  3. 主动按秒投递 GnssStatus 与 NMEA（$GPGGA / $GPRMC）回调；
 *  4. isProviderEnabled 对 gps / fused 返回 true。
 */
class LabXposedEntry : IXposedHookLoadPackage {

    private val callbacks = CopyOnWriteArrayList<GnssStatus.Callback>()
    private val nmeaListeners = CopyOnWriteArrayList<Any>()
    private val hookedCallbackClasses = java.util.Collections.synchronizedSet(HashSet<Class<*>>())
    private val hookedNmeaClasses = java.util.Collections.synchronizedSet(HashSet<Class<*>>())
    private val dispatcherStarted = AtomicBoolean(false)
    // LSPosed 在 Zygote 子进程早期实例化模块类，此时主线程 Looper 还没建好，
    // 不能用 Handler(Looper.getMainLooper()) 作为构造期字段，必须懒加载。
    private val main by lazy { Handler(Looper.getMainLooper()) }

    @Volatile private var lastLocation: Location? = null
    @Volatile private var locationManager: LocationManager? = null

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (!LabHookPolicy.isTarget(lpparam.packageName)) return
        try {
            hookMockFlags()
            hookProviderEnabled()
            hookGnssCallbacks()
            hookNmeaListeners()
            if (lpparam.processName == lpparam.packageName) {
                LabSensorHook.install(lpparam.classLoader)
            }
            XposedBridge.log("CloudTraceLab hook loaded: ${lpparam.packageName}")
        } catch (t: Throwable) {
            XposedBridge.log("CloudTraceLab hook error: $t")
        }
    }

    // ---------------------------------------------------------------- mock flag

    private fun hookMockFlags() {
        try {
            for (m in Location::class.java.declaredMethods) {
                if (m.name == "isFromMockProvider" || m.name == "isMock") {
                    XposedBridge.hookMethod(m, XC_MethodReplacement.returnConstant(false))
                }
            }
        } catch (_: Throwable) {
        }
        try {
            XposedBridge.hookAllMethods(Location::class.java, "getExtras", object : XC_MethodHook() {
                override fun afterHookedMethod(param: XC_MethodHook.MethodHookParam) {
                    val extras = param.result as? Bundle ?: return
                    extras.remove("mockLocation")
                    extras.remove("isMock")
                    if (extras.getInt("satellites", 0) < LabHookPolicy.SATELLITE_COUNT) {
                        extras.putInt("satellites", LabHookPolicy.SATELLITE_COUNT)
                        extras.putFloat("meanCn0", 33.5f)
                        extras.putFloat("maxCn0", 41.0f)
                    }
                }
            })
        } catch (_: Throwable) {
        }
        // 定位精度太高（>4.8m）时收紧到 3.2~4.8m，和 LocationMockPro 的“精度充足”思路一致。
        try {
            XposedBridge.hookAllMethods(Location::class.java, "getAccuracy", object : XC_MethodHook() {
                override fun afterHookedMethod(param: XC_MethodHook.MethodHookParam) {
                    val cur = param.result as? Float ?: return
                    if (cur > 4.8f) param.result = 3.2f + (System.currentTimeMillis() % 9) * 0.2f
                }
            })
        } catch (_: Throwable) {
        }
    }

    private fun hookProviderEnabled() {
        try {
            XposedBridge.hookAllMethods(LocationManager::class.java, "isProviderEnabled",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: XC_MethodHook.MethodHookParam) {
                        val p = param.args.firstOrNull() as? String ?: return
                        if (p == LocationManager.GPS_PROVIDER || p == "fused") param.result = true
                    }
                })
        } catch (_: Throwable) {
        }
    }

    // ---------------------------------------------------------------- GnssStatus

    private fun hookGnssCallbacks() {
        try {
            XposedBridge.hookAllMethods(LocationManager::class.java, "registerGnssStatusCallback",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: XC_MethodHook.MethodHookParam) {
                        locationManager = param.thisObject as? LocationManager ?: locationManager
                        val cb = param.args.firstOrNull { it is GnssStatus.Callback } as? GnssStatus.Callback
                            ?: return
                        trackCallback(cb)
                    }
                })
            XposedBridge.hookAllMethods(LocationManager::class.java, "unregisterGnssStatusCallback",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: XC_MethodHook.MethodHookParam) {
                        val cb = param.args.firstOrNull { it is GnssStatus.Callback } as? GnssStatus.Callback
                            ?: return
                        callbacks.remove(cb)
                    }
                })
        } catch (_: Throwable) {
        }
    }

    private fun trackCallback(cb: GnssStatus.Callback) {
        if (callbacks.none { it === cb }) callbacks.add(cb)
        if (hookedCallbackClasses.add(cb.javaClass)) {
            try {
                val method = cb.javaClass.getMethod("onSatelliteStatusChanged", GnssStatus::class.java)
                XposedBridge.hookMethod(method, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: XC_MethodHook.MethodHookParam) {
                        val incoming = param.args.getOrNull(0) as? GnssStatus ?: return
                        val used = (0 until incoming.satelliteCount).count { incoming.usedInFix(it) }
                        if (LabHookPolicy.looksWeak(incoming.satelliteCount, used)) {
                            buildSynthetic()?.let { param.args[0] = it }
                        }
                    }
                })
            } catch (_: Throwable) {
            }
        }
        startDispatcher()
    }

    private fun buildSynthetic(): GnssStatus? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return try {
            val builder = GnssStatus.Builder()
            val epoch = System.currentTimeMillis() / 1000L
            for (s in LabHookPolicy.satellites(epoch)) {
                builder.addSatellite(
                    s.constellation, s.prn, s.cn0DbHz, s.elevationDegrees, s.azimuthDegrees,
                    true, true, true, true, s.carrierFrequencyHz, true, s.basebandCn0DbHz,
                )
            }
            builder.build()
        } catch (_: Throwable) {
            null
        }
    }

    private fun startDispatcher() {
        if (!dispatcherStarted.compareAndSet(false, true)) return
        val thread = Thread {
            while (true) {
                try {
                    Thread.sleep(1000L)
                    val status = buildSynthetic()
                    if (status != null && callbacks.isNotEmpty()) {
                        main.post {
                            for (cb in callbacks) {
                                try { cb.onSatelliteStatusChanged(status) } catch (_: Throwable) {}
                            }
                        }
                    }
                    dispatchNmea()
                } catch (_: Throwable) {
                }
            }
        }
        thread.isDaemon = true
        thread.name = "cloudtrace-lab-gnss"
        thread.start()
    }

    // --------------------------------------------------------------------- NMEA

    private fun hookNmeaListeners() {
        try {
            XposedBridge.hookAllMethods(LocationManager::class.java, "addNmeaListener",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: XC_MethodHook.MethodHookParam) {
                        locationManager = param.thisObject as? LocationManager ?: locationManager
                        for (arg in param.args) {
                            if (arg == null || arg is Handler || arg is java.util.concurrent.Executor) continue
                            val name = arg.javaClass.name
                            if (name.contains("Nmea", ignoreCase = true)) {
                                if (nmeaListeners.none { it === arg }) nmeaListeners.add(arg)
                                hookNmeaClass(arg)
                                startDispatcher()
                            }
                        }
                    }
                })
            XposedBridge.hookAllMethods(LocationManager::class.java, "removeNmeaListener",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: XC_MethodHook.MethodHookParam) {
                        for (arg in param.args) {
                            if (arg != null) nmeaListeners.removeAll { it === arg }
                        }
                    }
                })
        } catch (_: Throwable) {
        }
    }

    private fun hookNmeaClass(arg: Any) {
        if (!hookedNmeaClasses.add(arg.javaClass)) return
        try {
            if (arg is android.location.OnNmeaMessageListener) return // 直接回调即可
            val m = arg.javaClass.getMethod(
                "onNmeaReceived", Long::class.javaPrimitiveType, String::class.java
            )
            XposedBridge.hookMethod(m, object : XC_MethodHook() {})
        } catch (_: Throwable) {
        }
    }

    private fun dispatchNmea() {
        if (nmeaListeners.isEmpty()) return
        val loc = lastLocation ?: try {
            locationManager?.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.also { lastLocation = it }
        } catch (_: Throwable) { null } ?: return
        val now = System.currentTimeMillis()
        val sentences = buildNmea(loc, now)
        main.post {
            for (listener in nmeaListeners.toList()) {
                for (s in sentences) {
                    try {
                        if (listener is android.location.OnNmeaMessageListener) {
                            listener.onNmeaMessage(s, now)
                        } else {
                            val m = listener.javaClass.getMethod(
                                "onNmeaReceived", Long::class.javaPrimitiveType, String::class.java
                            )
                            m.invoke(listener, now, s)
                        }
                    } catch (_: Throwable) {
                    }
                }
            }
        }
    }

    private fun buildNmea(loc: Location, timestamp: Long): List<String> {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = timestamp }
        val utcTime = String.format(
            Locale.US, "%02d%02d%02d.%02d",
            cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE),
            cal.get(Calendar.SECOND), cal.get(Calendar.MILLISECOND) / 10
        )
        val utcDate = String.format(
            Locale.US, "%02d%02d%02d",
            cal.get(Calendar.DAY_OF_MONTH), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.YEAR) % 100
        )
        val latDeg = Math.abs(loc.latitude).toInt()
        val latMin = (Math.abs(loc.latitude) - latDeg) * 60.0
        val latStr = String.format(
            Locale.US, "%02d%07.4f,%s", latDeg, latMin, if (loc.latitude >= 0) "N" else "S"
        )
        val lonDeg = Math.abs(loc.longitude).toInt()
        val lonMin = (Math.abs(loc.longitude) - lonDeg) * 60.0
        val lonStr = String.format(
            Locale.US, "%03d%07.4f,%s", lonDeg, lonMin, if (loc.longitude >= 0) "E" else "W"
        )
        val speed = String.format(Locale.US, "%05.1f", loc.speed * 1.943844f)
        val bearing = String.format(Locale.US, "%05.1f", loc.bearing)
        val alt = String.format(Locale.US, "%.1f", loc.altitude)
        val gga = "GPGGA,$utcTime,$latStr,$lonStr,1,${LabHookPolicy.SATELLITE_COUNT},0.8,$alt,M,0.0,M,,"
        val rmc = "GPRMC,$utcTime,A,$latStr,$lonStr,$speed,$bearing,$utcDate,,,A"
        return listOf(nmea(gga), nmea(rmc))
    }

    private fun nmea(payload: String): String {
        var checksum = 0
        for (ch in payload) checksum = checksum xor ch.code
        return "$" + payload + "*" + String.format(Locale.US, "%02X", checksum)
    }
}
