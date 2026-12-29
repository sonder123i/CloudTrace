package com.zcshou.gogogo.lab.hook

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.lang.reflect.Method
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.floor

/**
 * Lab 步频接管。
 *
 * 目标校园跑 App（运动世界校园 / 步道乐跑）用加速度计峰数估算步频；MuMu
 * 等模拟器只有加速度计、没有 TYPE_STEP_COUNTER / TYPE_STEP_DETECTOR。
 * 这里做三件事：
 *
 *  1. Hook SensorManager.registerListener / unregisterListener，记录监听器；
 *  2. Hook 监听器的 onSensorChanged，把真实加速度计事件改写成设定步频的
 *     跑步波形；真实计步器事件也按同一时间轴改写；
 *  3. 模拟器没有计步传感器时，补一个假的 STEP_COUNTER / STEP_DETECTOR，
 *     按步频主动投递事件。
 *
 * 只由 Lab 的 LSPosed 入口调用；标准版不包含这些类。
 */
internal object LabSensorHook {
    private const val TAG = "CloudTraceLab/Gait"
    private val ACCEL = Sensor.TYPE_ACCELEROMETER
    private val STEP_COUNTER = Sensor.TYPE_STEP_COUNTER
    private val STEP_DETECTOR = Sensor.TYPE_STEP_DETECTOR

    private val hookedListenerClasses = Collections.synchronizedSet(HashSet<Class<*>>())
    private val hookedManagerClasses = Collections.synchronizedSet(HashSet<Class<*>>())
    private val listeners = CopyOnWriteArrayList<ListenerEntry>()
    private val fakeSensors = ConcurrentHashMap<Int, Sensor>()
    private val fakeDispatcherStarted = AtomicBoolean(false)
    private val configWatcherStarted = AtomicBoolean(false)
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    @Volatile private var config: LabGaitState = LabGaitState()
    @Volatile private var gaitStartMs: Long = 0L
    @Volatile private var realStepBase: Float? = null

    private data class ListenerEntry(
        val listener: SensorEventListener,
        val type: Int,
        val handler: Handler?,
        val fake: Boolean,
        @Volatile var active: Boolean = true,
        @Volatile var lastStep: Long = -1L,
    )

    fun install(cl: ClassLoader) {
        try {
            config = LabGaitConfig.read()
            hookManager(SensorManager::class.java)
            runCatching {
                val system = Class.forName("android.hardware.SystemSensorManager", false, cl)
                hookManager(system)
            }
            hookFakeSensorQueries(cl)
            hookStepFeature(cl)
            startConfigWatcher()
            XposedBridge.log("$TAG installed")
        } catch (t: Throwable) {
            XposedBridge.log("$TAG install error: $t")
        }
    }

    // ---------------------------------------------------------------- register

    private fun hookManager(clazz: Class<*>) {
        if (!hookedManagerClasses.add(clazz)) return
        try {
            XposedBridge.hookAllMethods(clazz, "registerListener", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val entry = parseListener(param.args) ?: return
                    if (isFakeSensor(entry.sensor)) {
                        // 假传感器不在系统 SensorService 里，不能交给原实现。
                        remember(entry.listener, entry.sensor, entry.handler)
                        param.result = true
                    }
                }

                override fun afterHookedMethod(param: MethodHookParam) {
                    val entry = parseListener(param.args) ?: return
                    if (!isFakeSensor(entry.sensor)) {
                        remember(entry.listener, entry.sensor, entry.handler)
                    }
                }
            })
            XposedBridge.hookAllMethods(clazz, "unregisterListener", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val listener = param.args.firstOrNull { it is SensorEventListener } as? SensorEventListener
                        ?: return
                    val sensor = param.args.firstOrNull { it is Sensor } as? Sensor
                    if (sensor != null && isFakeSensor(sensor)) {
                        forget(listener, sensor.type)
                        val m = param.method as? Method
                        param.result = if (m?.returnType == Void.TYPE) null else true
                    }
                }

                override fun afterHookedMethod(param: MethodHookParam) {
                    val listener = param.args.firstOrNull { it is SensorEventListener } as? SensorEventListener
                        ?: return
                    val sensor = param.args.firstOrNull { it is Sensor } as? Sensor
                    forget(listener, sensor?.type)
                }
            })
        } catch (t: Throwable) {
            XposedBridge.log("$TAG hookManager ${clazz.name} error: $t")
        }
    }

    private data class ParsedListener(
        val listener: SensorEventListener,
        val sensor: Sensor,
        val handler: Handler?,
    )

    private fun parseListener(args: Array<Any?>?): ParsedListener? {
        if (args == null) return null
        val listener = args.firstOrNull { it is SensorEventListener } as? SensorEventListener ?: return null
        val sensor = args.firstOrNull { it is Sensor } as? Sensor ?: return null
        val handler = args.firstOrNull { it is Handler } as? Handler
        return ParsedListener(listener, sensor, handler)
    }

    private fun remember(listener: SensorEventListener, sensor: Sensor, handler: Handler?) {
        if (sensor.type != ACCEL && sensor.type != STEP_COUNTER && sensor.type != STEP_DETECTOR) return
        if (gaitStartMs == 0L) gaitStartMs = SystemClock.elapsedRealtime()
        hookListenerClass(listener.javaClass)
        val existing = listeners.firstOrNull {
            it.listener === listener && it.type == sensor.type
        }
        if (existing != null) {
            existing.active = true
            return
        }
        val entry = ListenerEntry(listener, sensor.type, handler, isFakeSensor(sensor))
        listeners.add(entry)
        if (entry.fake) startFakeDispatcher()
    }

    private fun forget(listener: SensorEventListener, type: Int?) {
        for (entry in listeners) {
            if (entry.listener !== listener) continue
            if (type == null || entry.type == type) {
                entry.active = false
                listeners.remove(entry)
            }
        }
    }

    // ---------------------------------------------------------------- event rewrite

    private fun hookListenerClass(clazz: Class<*>) {
        if (!hookedListenerClasses.add(clazz)) return
        var cur: Class<*>? = clazz
        while (cur != null && cur != Any::class.java) {
            val method = try {
                cur.getDeclaredMethod("onSensorChanged", SensorEvent::class.java)
            } catch (_: NoSuchMethodException) {
                null
            }
            if (method != null) {
                runCatching {
                    XposedBridge.hookMethod(method, object : XC_MethodHook() {
                        override fun beforeHookedMethod(param: MethodHookParam) {
                            rewrite(param.args.getOrNull(0) as? SensorEvent)
                        }
                    })
                }.onFailure {
                    XposedBridge.log("$TAG hook onSensorChanged ${cur.name} error: $it")
                }
                return
            }
            cur = cur.superclass
        }
    }

    private fun rewrite(event: SensorEvent?) {
        if (event == null) return
        val cfg = config
        if (!cfg.enabled) return
        val type = event.sensor?.type ?: return
        if (type != ACCEL && type != STEP_COUNTER && type != STEP_DETECTOR) return
        val start = gaitStartMs.takeIf { it > 0L } ?: SystemClock.elapsedRealtime()
        val tSec = ((SystemClock.elapsedRealtime() - start).coerceAtLeast(0L)) / 1000.0
        val steps = LabGaitEngine.stepsAt(tSec, cfg.cadence)
        when (type) {
            ACCEL -> {
                if (event.values != null && event.values.size >= 3) {
                    val v = LabGaitEngine.accelerometer(steps)
                    event.values[0] = v[0]
                    event.values[1] = v[1]
                    event.values[2] = v[2]
                }
            }

            STEP_COUNTER -> {
                if (event.values != null && event.values.isNotEmpty()) {
                    val base = realStepBase ?: event.values[0].also { realStepBase = it }
                    event.values[0] = LabGaitEngine.stepCounter(steps, base.toDouble())
                }
            }

            STEP_DETECTOR -> {
                if (event.values != null && event.values.isNotEmpty()) {
                    event.values[0] = LabGaitEngine.stepDetector()
                }
            }
        }
    }

    // ---------------------------------------------------------------- fake step sensors

    private fun isFakeSensor(sensor: Sensor?): Boolean =
        sensor != null && fakeSensors.values.any { it === sensor }

    private fun hookFakeSensorQueries(cl: ClassLoader) {
        try {
            val classes = listOfNotNull(
                SensorManager::class.java,
                runCatching { Class.forName("android.hardware.SystemSensorManager", false, cl) }.getOrNull(),
            )
            for (clazz in classes) {
                XposedBridge.hookAllMethods(clazz, "getDefaultSensor", object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val type = param.args.firstOrNull() as? Int ?: return
                        if (type == STEP_COUNTER || type == STEP_DETECTOR) {
                            if (param.result == null) param.result = fakeStepSensor(type)
                        }
                    }
                })
                XposedBridge.hookAllMethods(clazz, "getSensorList", object : XC_MethodHook() {
                    @Suppress("UNCHECKED_CAST")
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val type = param.args.firstOrNull() as? Int ?: return
                        if (type != STEP_COUNTER && type != STEP_DETECTOR && type != Sensor.TYPE_ALL) return
                        val list = (param.result as? List<Sensor>)?.toMutableList() ?: mutableListOf()
                        if ((type == STEP_COUNTER || type == Sensor.TYPE_ALL) &&
                            list.none { it.type == STEP_COUNTER }
                        ) {
                            fakeStepSensor(STEP_COUNTER)?.let { list.add(it) }
                        }
                        if ((type == STEP_DETECTOR || type == Sensor.TYPE_ALL) &&
                            list.none { it.type == STEP_DETECTOR }
                        ) {
                            fakeStepSensor(STEP_DETECTOR)?.let { list.add(it) }
                        }
                        param.result = list
                    }
                })
            }
        } catch (t: Throwable) {
            XposedBridge.log("$TAG fake sensor query hook error: $t")
        }
    }

    private fun hookStepFeature(cl: ClassLoader) {
        try {
            val pm = Class.forName("android.app.ApplicationPackageManager", false, cl)
            XposedBridge.hookAllMethods(pm, "hasSystemFeature", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val feature = param.args.firstOrNull() as? String ?: return
                    if (feature == "android.hardware.sensor.stepcounter" ||
                        feature == "android.hardware.sensor.stepdetector"
                    ) {
                        param.result = true
                    }
                }
            })
        } catch (_: Throwable) {
        }
    }

    private fun fakeStepSensor(type: Int): Sensor? {
        fakeSensors[type]?.let { return it }
        val sensor = runCatching {
            XposedHelpers.newInstance(Sensor::class.java) as Sensor
        }.getOrNull() ?: return null
        runCatching { XposedHelpers.setIntField(sensor, "mType", type) }
        runCatching {
            XposedHelpers.setObjectField(
                sensor, "mName",
                if (type == STEP_COUNTER) "BOSCH Step Counter Sensor"
                else "BOSCH Step Detector Sensor",
            )
        }
        runCatching { XposedHelpers.setObjectField(sensor, "mVendor", "Bosch Sensortec") }
        runCatching { XposedHelpers.setIntField(sensor, "mVersion", 1) }
        runCatching { XposedHelpers.setFloatField(sensor, "mMaxRange", 100000.0f) }
        runCatching { XposedHelpers.setFloatField(sensor, "mResolution", 1.0f) }
        runCatching { XposedHelpers.setFloatField(sensor, "mPower", 0.05f) }
        runCatching { XposedHelpers.setIntField(sensor, "mMinDelay", 0) }
        runCatching { XposedHelpers.setIntField(sensor, "mHandle", if (type == STEP_COUNTER) -101 else -102) }
        fakeSensors[type] = sensor
        return sensor
    }

    private fun startFakeDispatcher() {
        if (!fakeDispatcherStarted.compareAndSet(false, true)) return
        Thread {
            var lastCounterAt = 0L
            while (true) {
                try {
                    Thread.sleep(10L)
                    val cfg = config
                    if (!cfg.enabled) continue
                    val active = listeners.filter { it.active && it.fake && it.type != ACCEL }
                    if (active.isEmpty()) continue
                    val start = gaitStartMs.takeIf { it > 0L } ?: SystemClock.elapsedRealtime()
                    val tSec = ((SystemClock.elapsedRealtime() - start).coerceAtLeast(0L)) / 1000.0
                    val steps = LabGaitEngine.stepsAt(tSec, cfg.cadence)
                    val hasCounter = active.any { it.type == STEP_COUNTER }
                    val now = SystemClock.elapsedRealtime()
                    if (hasCounter && now - lastCounterAt >= 1000L) {
                        lastCounterAt = now
                        val value = LabGaitEngine.stepCounter(steps, 0.0)
                        active.filter { it.type == STEP_COUNTER }.forEach { emit(it, value) }
                    }
                    if (!hasCounter) {
                        val cur = floor(steps).toLong()
                        for (entry in active) {
                            if (entry.type != STEP_DETECTOR) continue
                            if (entry.lastStep < 0L) {
                                entry.lastStep = cur
                                continue
                            }
                            if (cur > entry.lastStep) {
                                var n = entry.lastStep + 1
                                while (n <= cur) {
                                    emit(entry, LabGaitEngine.stepDetector())
                                    n++
                                }
                                entry.lastStep = cur
                            } else if (cur < entry.lastStep) {
                                entry.lastStep = cur
                            }
                        }
                    }
                } catch (_: Throwable) {
                }
            }
        }.apply {
            isDaemon = true
            name = "cloudtrace-lab-gait"
            start()
        }
    }

    private fun emit(entry: ListenerEntry, value: Float) {
        if (!entry.active) return
        val sensor = fakeSensors[entry.type] ?: return
        val event = buildSensorEvent(sensor, value) ?: return
        val handler = entry.handler ?: mainHandler
        handler.post {
            if (!entry.active) return@post
            runCatching { entry.listener.onSensorChanged(event) }
        }
    }

    private fun buildSensorEvent(sensor: Sensor, value: Float): SensorEvent? = runCatching {
        val ctor = SensorEvent::class.java.getDeclaredConstructor(Int::class.javaPrimitiveType)
        ctor.isAccessible = true
        val event = ctor.newInstance(1) as SensorEvent
        val valuesField = SensorEvent::class.java.getDeclaredField("values")
        valuesField.isAccessible = true
        (valuesField.get(event) as FloatArray)[0] = value
        XposedHelpers.setObjectField(event, "sensor", sensor)
        XposedHelpers.setIntField(event, "accuracy", SensorManager.SENSOR_STATUS_ACCURACY_HIGH)
        XposedHelpers.setLongField(event, "timestamp", SystemClock.elapsedRealtimeNanos())
        event
    }.getOrNull()

    private fun startConfigWatcher() {
        if (!configWatcherStarted.compareAndSet(false, true)) return
        Thread {
            while (true) {
                try {
                    Thread.sleep(1000L)
                    config = LabGaitConfig.read()
                } catch (_: Throwable) {
                }
            }
        }.apply {
            isDaemon = true
            name = "cloudtrace-lab-gait-cfg"
            start()
        }
    }
}
