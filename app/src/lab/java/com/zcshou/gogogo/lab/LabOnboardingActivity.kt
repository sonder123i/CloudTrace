package com.zcshou.gogogo.lab

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.zcshou.gogogo.R
import com.zcshou.gogogo.run.data.prefs.RunPrefs
import com.zcshou.gogogo.run.guard.EnvGuardManager
import com.zcshou.gogogo.run.ui.theme.ThemeHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Lab 一键乐跑向导：环境检查 → 一键补齐 → 开始乐跑。
 * 只有 Lab 版会从首页首次启动时打开（通过反射调用，标准版不受影响）。
 */
class LabOnboardingActivity : AppCompatActivity() {

    companion object {
        const val PREFS = "lab_onboarding"
        const val KEY_DONE = "done"
    }

    private lateinit var statusView: TextView
    private lateinit var messageView: TextView
    private lateinit var installButton: Button
    private lateinit var grantButton: Button
    private lateinit var lsposedButton: Button
    private lateinit var rebootButton: Button
    private lateinit var targetButton: Button
    private lateinit var startButton: Button
    private lateinit var recheckButton: Button
    private var env: LabEnv? = null

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (EnvGuardManager.hasRuntimeLocation(this)) {
            startRunNow()
        } else {
            messageView.text = "需要定位权限才能开跑（${grants.size} 项请求）。"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.apply(this)
        super.onCreate(savedInstanceState)
        ThemeHelper.enableEdgeToEdge(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ContextCompat.getColor(context, R.color.pf_canvas))
            setPadding(dp(20), dp(20), dp(20), dp(24))
        }
        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)
        ThemeHelper.padForSystemBars(root)

        root.addView(TextView(this).apply {
            text = "云迹 Lab · 一键乐跑"
            textSize = 22f
            setTextColor(ContextCompat.getColor(context, R.color.pf_text_primary))
        })
        root.addView(TextView(this).apply {
            text = "按下面检查补齐环境，点「开始乐跑」会自动开跑并打开运动世界。"
            textSize = 13f
            setPadding(0, dp(6), 0, dp(12))
            setTextColor(ContextCompat.getColor(context, R.color.pf_text_primary))
        })

        statusView = TextView(this).apply {
            textSize = 15f
            setLineSpacing(4f, 1f)
            setTextColor(ContextCompat.getColor(context, R.color.pf_text_primary))
            setPadding(0, dp(4), 0, dp(10))
        }
        root.addView(statusView)

        messageView = TextView(this).apply {
            textSize = 14f
            setPadding(0, dp(4), 0, dp(10))
            setTextColor(ContextCompat.getColor(context, R.color.pf_text_primary))
        }
        root.addView(messageView)

        installButton = button("一键安装缺失组件（内置 Zygisk Next + LSPosed）") { installMissing() }
        grantButton = button("Root 一键授权模拟定位") { grantMock() }
        lsposedButton = button("打开 LSPosed 管理器（启用模块并勾选应用）") { openLsposed() }
        targetButton = button("切换目标 App") { switchTarget() }
        rebootButton = button("重启设备") { confirmReboot() }
        recheckButton = button("重新检查") { refresh() }
        startButton = button("开始乐跑") { beginRunFlow() }.apply { textSize = 18f }

        for (b in listOf(installButton, grantButton, lsposedButton, targetButton, rebootButton, recheckButton)) {
            root.addView(b)
        }
        root.addView(startButton)

        root.addView(TextView(this).apply {
            text = "只在本机生效；不修改运动世界/步道乐跑的数据。"
            textSize = 12f
            setPadding(0, dp(8), 0, 0)
            setTextColor(ContextCompat.getColor(context, R.color.pf_text_primary))
        })

        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun button(text: String, action: () -> Unit): Button = Button(this).apply {
        this.text = text
        isAllCaps = false
        setOnClickListener { action() }
    }

    private fun refresh() {
        lifecycleScope.launch {
            statusView.text = "正在检查环境…"
            val checked = withContext(Dispatchers.IO) { LabEnvironment.check(applicationContext) }
            env = checked
            render(checked)
        }
    }

    private fun render(e: LabEnv) {
        val scopeText = if (e.targets.isEmpty()) {
            "未安装 运动世界校园 / 步道乐跑"
        } else {
            e.targets.joinToString("、") { pkg ->
                val name = LabQuickRun.targetLabel(pkg)
                if (pkg in e.scope) "✔ $name" else "✘ $name"
            }
        }
        statusView.text = buildString {
            appendLine(mark(e.root) + " Root（KernelSU / Magisk）")
            appendLine(mark(e.zygisk) + " Zygisk Next")
            appendLine(mark(e.lsposed) + " LSPosed")
            appendLine(mark(e.lsposedActive) + " LSPosed 已连接系统服务")
            appendLine(mark(e.moduleEnabled) + " 定位模块已启用")
            appendLine(mark(e.scopeReady) + " 作用域：$scopeText")
            appendLine(mark(e.mockAllowed) + " 模拟定位授权")
            appendLine(mark(e.hookSeen) + " 已检测到模块注入记录")
        }

        installButton.visibility =
            if (e.root && (!e.zygisk || !e.lsposed)) View.VISIBLE else View.GONE
        grantButton.visibility = if (e.root && !e.mockAllowed) View.VISIBLE else View.GONE
        lsposedButton.visibility =
            if (e.lsposed && (!e.moduleEnabled || !e.scopeReady)) View.VISIBLE else View.GONE
        targetButton.visibility = if (e.targets.size > 1) View.VISIBLE else View.GONE
        targetButton.text = "切换目标 App：${LabQuickRun.preferredTarget(this)?.let { LabQuickRun.targetLabel(it) } ?: "未安装"}"

        if (e.ready) {
            messageView.text = "环境就绪，可以直接开始乐跑。"
        } else if (!e.root) {
            messageView.text = "当前没有 Root。请先用 KernelSU / Magisk 给云迹 Lab 授权后重新检查。"
        } else if (!e.zygisk || !e.lsposed) {
            messageView.text = "缺少组件，点「一键安装缺失组件」，完成后重启设备。"
        } else if (!e.lsposedActive) {
            messageView.text = "组件已装好，点「重启设备」；若仍显示 LSPosed 未连接，再重启一次。"
        } else if (!e.moduleEnabled || !e.scopeReady) {
            messageView.text = "打开 LSPosed 管理器 → 模块 → 启用「云迹 Lab」，勾选运动世界校园 / 步道乐跑。"
        } else if (!e.mockAllowed) {
            messageView.text = "点「Root 一键授权模拟定位」。"
        }
    }

    private fun mark(ok: Boolean): String = if (ok) "✔" else "✘"

    private fun installMissing() {
        val e = env ?: return
        installButton.isEnabled = false
        messageView.text = "正在安装内置组件…"
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                val lines = mutableListOf<String>()
                if (!e.zygisk) {
                    lines += LabModuleInstaller.install(
                        applicationContext, LabModuleInstaller.ASSET_ZYGISK, "Zygisk Next"
                    )
                }
                if (!e.lsposed) {
                    lines += LabModuleInstaller.install(
                        applicationContext, LabModuleInstaller.ASSET_LSPOSED, "LSPosed"
                    )
                }
                lines.joinToString("\n")
            }
            messageView.text = "$result\n安装完成后请点「重启设备」。"
            installButton.isEnabled = true
            refresh()
        }
    }

    private fun grantMock() {
        grantButton.isEnabled = false
        messageView.text = "等待 Root 授权…"
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                RootEnhance.grantMockLocation(applicationContext.packageName)
            }
            messageView.text = result
            grantButton.isEnabled = true
            refresh()
        }
    }

    private fun openLsposed() {
        val intent = packageManager.getLaunchIntentForPackage("org.lsposed.manager")
        if (intent != null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            return
        }
        // 管理器没装：从 LSPosed 模块目录里装一下（免手动找 apk）
        lifecycleScope.launch {
            val out = withContext(Dispatchers.IO) {
                RootEnhance.shell("pm install -r /data/adb/modules/zygisk_lsposed/manager.apk 2>&1")
            }
            val retry = packageManager.getLaunchIntentForPackage("org.lsposed.manager")
            if (retry != null) {
                retry.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(retry)
            } else {
                messageView.text = "安装 LSPosed 管理器失败：${out.takeLast(120)}"
            }
        }
    }

    private fun switchTarget() {
        val list = LabQuickRun.targets(applicationContext)
        if (list.size < 2) return
        val current = LabQuickRun.preferredTarget(applicationContext)
        val next = list[(list.indexOf(current) + 1) % list.size]
        RunPrefs.setTargetApp(applicationContext, next)
        messageView.text = "目标 App 已切换为 ${LabQuickRun.targetLabel(next)}"
        refresh()
    }

    private fun confirmReboot() {
        AlertDialog.Builder(this)
            .setTitle("重启设备")
            .setMessage("重启后组件和模块才会生效，继续吗？")
            .setPositiveButton("重启") { _, _ ->
                lifecycleScope.launch(Dispatchers.IO) { LabModuleInstaller.reboot() }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun beginRunFlow() {
        val e = env
        if (e != null && !e.mockAllowed && e.root) {
            messageView.text = "先授权模拟定位…"
            lifecycleScope.launch {
                val r = withContext(Dispatchers.IO) {
                    RootEnhance.grantMockLocation(applicationContext.packageName)
                }
                messageView.text = r
                refresh()
            }
            return
        }
        val missing = mutableListOf<String>()
        if (!EnvGuardManager.hasRuntimeLocation(this)) {
            missing += Manifest.permission.ACCESS_FINE_LOCATION
            missing += Manifest.permission.ACCESS_COARSE_LOCATION
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            missing += Manifest.permission.POST_NOTIFICATIONS
        }
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
            return
        }
        startRunNow()
    }

    private fun startRunNow() {
        messageView.text = "正在准备开跑…"
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { LabQuickRun.start(applicationContext) }
                    .getOrElse { "启动失败：${it.message}" }
            }
            messageView.text = result
            android.util.Log.w("LabOnboarding", "start result=$result")
            if (result.startsWith("已开始")) {
                // commit 同步写盘：开跑后界面会立刻被运动世界盖掉，apply 可能来不及落盘
                getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putBoolean(KEY_DONE, true).commit()
            }
        }
    }
}
