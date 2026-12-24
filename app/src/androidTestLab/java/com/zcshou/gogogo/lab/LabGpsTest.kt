package com.zcshou.gogogo.lab

import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import com.zcshou.gogogo.R
import com.zcshou.gogogo.run.ui.home.LocationDiagnosticsActivity
import org.junit.Assert.*
import org.junit.Test

class LabGpsTest {
    @Test fun systemStatus() {
        val inst = InstrumentationRegistry.getInstrumentation()
        val ctx = inst.targetContext
        fun open() = inst.startActivitySync(Intent(ctx, LocationDiagnosticsActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val activity = open()
        try {
            val share = activity.findViewById<View>(R.id.labGpsShare)
            inst.runOnMainSync { activity.findViewById<View>(R.id.labGpsStart).performClick() }
            var complete = false
            for (i in 1..70) {
                Thread.sleep(1000)
                inst.runOnMainSync { complete = share.visibility == View.VISIBLE }
                if (complete) break
            }
            assertTrue("test did not complete", complete)
            inst.runOnMainSync {
                val fix = activity.findViewById<TextView>(R.id.labGpsResult).text.toString()
                android.util.Log.i("LabGpsTest", fix)
                assertTrue(fix.contains("新定位") || fix.contains("GPS 未开启") || fix.contains("需要云迹"))
                val report = ctx.getSharedPreferences("lab_gps", Context.MODE_PRIVATE).getString("report", "").orEmpty()
                assertTrue(report.contains(fix))
                assertTrue(report.contains("开始时") && report.contains("结束时"))
                assertFalse(report.contains("latitude=") || report.contains("longitude="))
            }
        } finally { inst.runOnMainSync { activity.finish() } }
        inst.waitForIdleSync()
        val reopened = open()
        try {
            inst.runOnMainSync {
                assertTrue(reopened.findViewById<TextView>(R.id.labGpsResult).text.startsWith("上次检测"))
            }
        } finally { inst.runOnMainSync { reopened.finish() } }
    }
}
