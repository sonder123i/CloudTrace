package com.zcshou.gogogo.run

import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import androidx.core.widget.NestedScrollView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.zcshou.gogogo.R
import com.zcshou.gogogo.run.data.db.RunPreset
import com.zcshou.gogogo.run.data.db.RunRouteEntity
import com.zcshou.gogogo.run.data.db.preset
import com.zcshou.gogogo.run.engine.PaceStrategy
import com.zcshou.gogogo.run.service.RunSessionService
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RunPresetTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun presetAndScheduleIntentsRemainIndependent() {
        val preset = RunPreset(2f, 280, false, false, true, PaceStrategy.INTERVAL, false)
        val manual = RunSessionService.startIntent(context, 3, preset, null, remember = true)
        val quick = RunSessionService.startIntent(context, 3, preset, null)
        for (intent in listOf(manual, quick)) {
            assertEquals(2f, intent.getFloatExtra("km", -1f), 0f)
            assertEquals(280, intent.getIntExtra("pace", -1))
            assertFalse(intent.getBooleanExtra("drift", true))
            assertFalse(intent.getBooleanExtra("cooldown", true))
            assertTrue(intent.getBooleanExtra("reverse_direction", false))
            assertEquals("INTERVAL", intent.getStringExtra("pace_strategy"))
            assertFalse(intent.getBooleanExtra("random_start", true))
        }
        assertTrue(manual.getBooleanExtra("remember_preset", false))
        assertFalse(quick.getBooleanExtra("remember_preset", true))
        val scheduled = RunSessionService.startIntent(context, 3, 4f, 360, true, true)
        assertFalse(scheduled.hasExtra("remember_preset"))
        assertFalse(scheduled.hasExtra("random_start"))
    }

    @Test
    fun openRouteIgnoresRandomStartAndUnknownStrategyFallsBack() {
        val route = RunRouteEntity(name = "A", buildMode = "ROAD_SNAP", singleLapMeters = 200.0,
            denseWaypointsJson = "[]", anchorNodesJson = "[]", isClosedLoop = false,
            lastPaceStrategy = "UNKNOWN", lastRandomStart = true)
        assertFalse(route.preset().randomStart)
        assertEquals(PaceStrategy.STEADY, route.preset().paceStrategy)
    }

    @Test
    fun startButtonReachableInSmallWindow() {
        instrumentation.runOnMainSync {
            val themed = ContextThemeWrapper(context, R.style.Theme_PaceFlow_Light)
            val sheet = LayoutInflater.from(themed).inflate(R.layout.sheet_quick_start, null)
            val density = themed.resources.displayMetrics.density
            fun exact(dp: Int) = View.MeasureSpec.makeMeasureSpec((dp * density).toInt(), View.MeasureSpec.EXACTLY)
            sheet.measure(exact(320), exact(400))
            sheet.layout(0, 0, sheet.measuredWidth, sheet.measuredHeight)
            val button = sheet.findViewById<View>(R.id.btnStartRun)
            val scroll = (button.parent as View).parent as NestedScrollView
            scroll.scrollTo(0, scroll.getChildAt(0).height)
            assertTrue(scroll.scrollY > 0)
            assertTrue(button.bottom - scroll.scrollY <= scroll.height)
            assertTrue(button.height > 0 && button.top >= scroll.scrollY)
        }
    }
}
