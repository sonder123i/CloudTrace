package com.zcshou.gogogo.lab

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.AttributeSet
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.FileProvider
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.zcshou.gogogo.BuildConfig
import com.zcshou.gogogo.R
import com.zcshou.gogogo.lab.hook.LabGaitConfig
import com.zcshou.gogogo.lab.hook.LabGaitState
import com.zcshou.gogogo.run.diagnostics.InjectionJournal
import com.zcshou.gogogo.run.diagnostics.LocationProbe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class RootGpsPanel(context: Context, attrs: AttributeSet) :
    LinearLayout(context, attrs), DefaultLifecycleObserver {
    private val manager = context.getSystemService(LocationManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val result = label("停止所有模拟后，保持此页打开 20–60 秒。自动重新获取定位，不需要 Root。")
    private val startButton = button("重新获取 GPS 并检测") {
        if (window == null) begin() else finish("已手动停止")
    }
    private val bar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 60
        visibility = GONE
    }
    private val settings = button("打开定位设置") { goToSettings() }
    private val share = button("分享本轮完整报告") { send() }
    private val rootText = label("可选 · 仅查看系统定位服务，不修改系统。")
    private val rootButton = button("只读 Root 检查") { inspectRoot() }
    private val enhanceText = label("Root 增强（实验） · 可一键授权模拟定位；LSPosed 模块见下方说明。")
    private val grantButton = button("Root 一键授权模拟定位") { grantMockLocation() }
    private val lsposedButton = button("检查 LSPosed") { checkLsposed() }
    private val gaitText = label("步频模拟：读取中…")
    private val gaitButton = button("步频模拟：读取中…") { toggleGait() }
    private val gaitCadenceButton = button("切换步频") { cycleGaitCadence() }
    private var rootResult = "未请求"
    private var window: GpsWindow? = null
    private var listener: LocationListener? = null
    private var satellites: GnssStatus.Callback? = null
    private var settingAction = Settings.ACTION_LOCATION_SOURCE_SETTINGS
    private var resumeCheck = false
    private var returnFromSettings = false
    private var before = ""
    private var report = ""
    private var startedAt = 0L

    init {
        orientation = VERTICAL
        setBackgroundResource(R.drawable.bg_capsule)
        val pad = (16 * resources.displayMetrics.density).toInt()
        setPadding(pad,pad,pad,pad)
        result.id = R.id.labGpsResult
        share.id = R.id.labGpsShare
        startButton.id = R.id.labGpsStart
        share.visibility = GONE
        settings.visibility = GONE
        addView(label("Lab  ·  GPS 恢复").apply { textSize = 18f })
        addView(result)
        addView(bar)
        addView(startButton)
        addView(settings)
        addView(share)
        addView(label("仅保留最近一次检测。报告含机型、时间、精度和相对距离，不含坐标。").apply { textSize = 12f })
        addView(rootText)
        addView(rootButton)
        addView(label("Lab · Root 增强（实验）").apply { textSize = 18f })
        addView(enhanceText)
        addView(grantButton)
        addView(lsposedButton)
        addView(label("Lab · 步频模拟（校园跑）").apply { textSize = 18f })
        addView(gaitText)
        addView(gaitButton)
        addView(gaitCadenceButton)
        addView(label("LSPosed 用法：安装 LSPosed → 启用「云迹 Lab」→ 作用域只勾选 运动世界校园 / 步道乐跑 → 重启目标应用。模块只对这两个应用生效。").apply { textSize = 12f })
        addView(button("打开一键乐跑向导") {
            context.startActivity(Intent(context, LabOnboardingActivity::class.java))
        })
        val saved = context.getSharedPreferences("lab_gps", Context.MODE_PRIVATE)
        report = saved.getString("report", "").orEmpty()
        if (report.isNotEmpty()) {
            result.text = "上次检测 · " + saved.getString("summary", "")
            share.text = "分享上次完整报告"
            share.visibility = VISIBLE
        }
        refreshGait()
    }

    private fun label(value: String) = TextView(context).apply {
        text = value
        setTextColor(context.getColor(R.color.pf_text_primary))
        setPadding(0,8,0,8)
        setLineSpacing(5f, 1f)
    }
    private fun button(value: String, action: () -> Unit) = Button(context).apply {
        text = value
        isAllCaps = false
        setOnClickListener { action() }
    }

    private fun inspectRoot() {
        val owner = findViewTreeLifecycleOwner() ?: return
        rootButton.isEnabled = false
        startButton.isEnabled = false
        rootText.text = "等待授权，最长 15 秒…"
        owner.lifecycleScope.launch {
            try {
                rootResult = withContext(Dispatchers.IO) { RootGpsProbe.check() }
                rootText.text = rootResult
            } finally {
                rootButton.isEnabled = true
                startButton.isEnabled = true
            }
        }
    }

    private fun grantMockLocation() {
        val owner = findViewTreeLifecycleOwner() ?: return
        grantButton.isEnabled = false
        enhanceText.text = "等待 Root 授权，最长 12 秒…"
        owner.lifecycleScope.launch {
            try {
                enhanceText.text = withContext(Dispatchers.IO) {
                    RootEnhance.grantMockLocation(context.packageName)
                }
            } finally {
                grantButton.isEnabled = true
            }
        }
    }

    private fun checkLsposed() {
        val owner = findViewTreeLifecycleOwner() ?: return
        lsposedButton.isEnabled = false
        owner.lifecycleScope.launch {
            try {
                enhanceText.text = withContext(Dispatchers.IO) { RootEnhance.lsposedStatus() }
            } finally {
                lsposedButton.isEnabled = true
            }
        }
    }

    private fun refreshGait() {
        val state = LabGaitConfig.read()
        gaitButton.text = if (state.enabled) {
            "步频模拟：开（${state.cadenceSpm} 步/分）"
        } else {
            "步频模拟：关"
        }
        gaitCadenceButton.text = "切换步频（当前 ${state.cadenceSpm} 步/分）"
        gaitText.text = "开启后，运动世界校园 / 步道乐跑会收到设定步频的加速度波形与计步事件。修改后重启目标 App 生效。"
    }

    private fun toggleGait() {
        val current = LabGaitConfig.read()
        applyGait(current.copy(enabled = !current.enabled))
    }

    private fun cycleGaitCadence() {
        val current = LabGaitConfig.read()
        val options = listOf(170, 176, 180, 186)
        val next = options.firstOrNull { it > current.cadenceSpm } ?: options.first()
        applyGait(current.copy(cadenceSpm = next))
    }

    private fun applyGait(state: LabGaitState) {
        val owner = findViewTreeLifecycleOwner() ?: return
        owner.lifecycleScope.launch {
            gaitButton.isEnabled = false
            gaitCadenceButton.isEnabled = false
            try {
                val text = LabGaitConfig.serialize(state)
                val escaped = text.replace("'", "'\\''")
                val out = withContext(Dispatchers.IO) {
                    RootEnhance.shell(
                        "printf '$escaped' > ${LabGaitState.PATH}; " +
                            "chmod 666 ${LabGaitState.PATH}"
                    )
                }
                refreshGait()
                gaitText.text = buildString {
                    append("已写入 ${LabGaitState.PATH}")
                    if (out.isNotBlank()) append("（$out）")
                    append("\n重启目标 App 后生效。")
                }
            } finally {
                gaitButton.isEnabled = true
                gaitCadenceButton.isEnabled = true
            }
        }
    }

    private fun offer(action: String, title: String) {
        settingAction = action
        settings.text = title
        settings.visibility = VISIBLE
    }

    private fun goToSettings() {
        val intent = Intent(settingAction)
        if (settingAction == Settings.ACTION_APPLICATION_DETAILS_SETTINGS) {
            intent.data = Uri.fromParts("package", context.packageName, null)
        }
        returnFromSettings = true
        runCatching { context.startActivity(intent) }.onFailure {
            returnFromSettings = false
            result.append("\n此系统没有对应入口，请手动检查设置。")
        }
    }

    private fun busy() = when (InjectionJournal.shared.snapshot().state) {
        InjectionJournal.State.ACTIVE, InjectionJournal.State.SUSPENDED -> true
        else -> false
    }

    private fun precise() = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

    private fun snapshot() = runCatching { LocationProbe.read(context.applicationContext).text() }
        .getOrDefault("无法读取系统缓存")

    @SuppressLint("MissingPermission")
    private fun begin() {
        if (window != null) return
        settings.visibility = GONE
        if (busy()) {
            result.text = "请先在 Lab 正式结束跑圈或漫游，再重新获取 GPS。"
            return
        }
        startedAt = System.currentTimeMillis()
        before = snapshot()
        share.visibility = GONE
        if (!precise()) {
            offer(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "去权限设置开启精确定位")
            finish("需要云迹 Lab 的精确定位权限。设置后返回将自动检测。")
            return
        }
        val gps = manager
        if (gps == null || !runCatching { gps.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)) {
            offer(Settings.ACTION_LOCATION_SOURCE_SETTINGS, "打开系统定位设置")
            finish("GPS 未开启或不可用。设置后返回将自动检测。")
            return
        }
        val sample = GpsWindow(SystemClock.elapsedRealtime())
        window = sample
        val status = object : GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(s: GnssStatus) {
                if (window !== sample) return
                sample.satellites(SystemClock.elapsedRealtime(), s.satelliteCount,
                    (0 until s.satelliteCount).count { s.usedInFix(it) })
            }
        }
        sample.satelliteListener = runCatching { gps.registerGnssStatusCallback(status, main) }.getOrDefault(false)
        if (sample.satelliteListener) satellites = status
        startButton.text = "停止本轮检测"
        rootButton.isEnabled = false
        bar.visibility = VISIBLE
        if (request(sample)) tick.run()
    }

    @SuppressLint("MissingPermission")
    private fun request(sample: GpsWindow): Boolean {
        val gps = manager ?: return false
        val callback = object : LocationListener {
            @Suppress("DEPRECATION")
            override fun onLocationChanged(location: Location) {
                if (window !== sample || listener !== this) return
                sample.fix(location.elapsedRealtimeNanos / 1_000_000, SystemClock.elapsedRealtime(),
                    location.isFromMockProvider, if (location.hasAccuracy()) location.accuracy else null,
                    location.time.takeIf { it > 0 }?.let { System.currentTimeMillis() - it })
            }
            override fun onProviderDisabled(provider: String) {
                if (listener === this) {
                    offer(Settings.ACTION_LOCATION_SOURCE_SETTINGS, "打开系统定位设置")
                    finish("GPS 已关闭。设置后返回将自动检测。")
                }
            }
            override fun onProviderEnabled(provider: String) {}
            @Deprecated("legacy")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        }
        return try {
            listener?.let { gps.removeUpdates(it) }
            listener = callback
            gps.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, callback, Looper.getMainLooper())
            true
        } catch (_: RuntimeException) {
            finish("系统未接受 GPS 请求，请检查权限与系统服务。")
            false
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            val sample = window ?: return
            val now = SystemClock.elapsedRealtime()
            val elapsed = now - sample.start
            when {
                busy() -> finish("检测期间启动了模拟，已中止本轮检测。")
                !precise() -> {
                    offer(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "去权限设置开启精确定位")
                    finish("精确定位权限已关闭。")
                }
                sample.mock > 0 -> {
                    offer(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, "去开发者选项关闭模拟")
                    finish(sample.result(now))
                }
                elapsed >= 60_000 || sample.ready(now) -> finish(sample.result(now))
                else -> {
                    if (sample.retryOnce(now) && !request(sample)) return
                    bar.progress = (elapsed / 1000).toInt()
                    result.text = "正在获取 GPS  ·  最长还需 ${60 - bar.progress} 秒\n" + sample.summary(now)
                    main.postDelayed(this, 1000)
                }
            }
        }
    }

    private fun finish(reason: String) {
        val sample = window
        val now = SystemClock.elapsedRealtime()
        window = null
        main.removeCallbacks(tick)
        listener?.let { runCatching { manager?.removeUpdates(it) } }
        listener = null
        satellites?.let { runCatching { manager?.unregisterGnssStatusCallback(it) } }
        satellites = null
        val summary = reason + (sample?.let { "\n\n" + it.summary(now) } ?: "")
        val time = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.ROOT)
            .format(java.util.Date(startedAt))
        report = buildString {
            appendLine("云迹 Lab ${BuildConfig.VERSION_NAME} · $time")
            appendLine("系统 ABI  " + Build.SUPPORTED_ABIS.joinToString())
            appendLine(summary)
            appendLine("可选 Root 检查（检测前最近一次） · $rootResult")
            appendLine("仅按本机回调判断。虚拟机可能合成定位数据，不代表实际卫星接收或其他应用的结果。")
            appendLine("\n开始时\n$before")
            appendLine("\n结束时\n" + snapshot())
        }
        context.getSharedPreferences("lab_gps", Context.MODE_PRIVATE).edit()
            .putString("report", report).putString("summary", "$time\n$summary").apply()
        result.text = summary
        bar.visibility = GONE
        startButton.text = "重新获取 GPS 并检测"
        rootButton.isEnabled = true
        share.visibility = VISIBLE
        share.text = "分享本轮完整报告"
    }

    private fun send() {
        if (report.isEmpty()) return
        runCatching {
            val file = File(context.filesDir, "diagnostics/Lab_GPS.txt")
            file.parentFile?.mkdirs()
            file.writeText(report)
            val uri = FileProvider.getUriForFile(context, context.packageName + ".fileProvider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri("Lab GPS", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, "选择报告接收方"))
        }.onFailure {
            android.widget.Toast.makeText(context, "分享失败，请检查文件共享服务", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        findViewTreeLifecycleOwner()?.lifecycle?.addObserver(this)
    }
    override fun onResume(owner: LifecycleOwner) {
        if (resumeCheck) {
            resumeCheck = false
            begin()
        }
    }
    override fun onPause(owner: LifecycleOwner) {
        if (returnFromSettings) {
            resumeCheck = true
            returnFromSettings = false
        }
    }
    override fun onStop(owner: LifecycleOwner) {
        if (window != null) finish("检测未完成 · 已离开页面。")
    }
    override fun onDetachedFromWindow() {
        if (window != null) finish("检测未完成 · 页面已关闭。")
        findViewTreeLifecycleOwner()?.lifecycle?.removeObserver(this)
        super.onDetachedFromWindow()
    }
}
