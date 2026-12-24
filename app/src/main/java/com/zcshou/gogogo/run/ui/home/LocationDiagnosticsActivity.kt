package com.zcshou.gogogo.run.ui.home

import android.graphics.Typeface
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import android.view.View
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.zcshou.gogogo.R
import com.zcshou.gogogo.run.diagnostics.LocationProbe
import com.zcshou.gogogo.run.diagnostics.LocationReport
import com.zcshou.gogogo.run.diagnostics.SatelliteMonitor
import com.zcshou.gogogo.run.ui.glass.GlassFeedback
import com.zcshou.gogogo.run.ui.theme.ThemeHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LocationDiagnosticsActivity : AppCompatActivity() {
    private var current: LocationReport? = null
    private var pending: String? = null

    // 只保存点击时的面板快照，不走会追加原始日志的通用诊断包。
    private val save = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val text = pending
        pending = null
        if (uri == null || text == null) return@registerForActivityResult
        lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    checkNotNull(contentResolver.openOutputStream(uri, "wt")).use {
                        it.write(text.toByteArray(Charsets.UTF_8))
                    }
                }.isSuccess
            }
            toastResult(saved)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.apply(this)
        super.onCreate(savedInstanceState)
        ThemeHelper.enableEdgeToEdge(this)
        setContentView(R.layout.activity_location_diagnostics)
        ThemeHelper.padForSystemBars(findViewById(R.id.locationDiagnosticsRoot))
        pending = savedInstanceState?.getString("report")
        findViewById<View>(R.id.locationDiagnosticsBack).setOnClickListener { finish() }
        val export = findViewById<View>(R.id.locationExport)
        export.setOnClickListener {
            pending = current?.text() ?: return@setOnClickListener
            runCatching { save.launch("CloudTrace_location_v3_${System.currentTimeMillis()}.txt") }
                .onFailure {
                    pending = null
                    toastResult(false)
                }
        }
        val cards = listOf(R.id.locationGps, R.id.locationNetwork, R.id.locationFused)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    val report = withContext(Dispatchers.IO) { LocationProbe.read(applicationContext) }
                    current = report
                    showCard(R.id.locationSummary, report.summary)
                    showCard(R.id.locationSky, report.details[0])
                    showCard(R.id.locationStages, report.details[1])
                    showCard(R.id.locationSystem, report.details[2])
                    report.channels.forEachIndexed { i, text -> showCard(cards[i], text) }
                    showCard(R.id.locationDistances, report.distances)
                    showCard(R.id.locationTrends, report.trends)
                    findViewById<TextView>(R.id.locationEvents).text = report.events
                    findViewById<TextView>(R.id.locationEnvironment).text = report.environment
                    export.isEnabled = true
                    delay(2_000L)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        SatelliteMonitor.page(applicationContext, true)
    }

    override fun onStop() {
        SatelliteMonitor.page(applicationContext, false)
        super.onStop()
    }

    private fun showCard(id: Int, text: String) {
        findViewById<TextView>(id).text = SpannableString(text).apply {
            setSpan(StyleSpan(Typeface.BOLD), 0, text.substringBefore('\n').length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("report", pending)
        super.onSaveInstanceState(outState)
    }

    private fun toastResult(saved: Boolean) {
        val message = if (saved) R.string.location_diagnostics_saved else R.string.feedback_share_failed
        GlassFeedback.toast(this, getString(message))
    }
}
