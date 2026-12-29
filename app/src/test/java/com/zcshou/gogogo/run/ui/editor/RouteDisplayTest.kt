package com.zcshou.gogogo.run.ui.editor

import com.zcshou.gogogo.run.engine.TrackMathUtils
import com.zcshou.gogogo.run.engine.TrackMathUtils.LatLng
import com.zcshou.gogogo.run.engine.TrackTemplates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteDisplayTest {
    @Test fun templatesKeepShapeAndEndpointsInBothDirections() {
        for (id in TrackTemplates.ids) {
            val template = TrackTemplates.template(id)
            for (angle in listOf(0.0, 37.0, 90.0)) {
                val route = TrackTemplates.transform(template.localPoints, 36.0, 117.0, 1.0, angle)
                for (points in listOf(route, route.reversed())) {
                    val display = RouteDisplay.vertices(points)
                    assertTrue(display.size < points.size)
                    val error = maxError(points, display)
                    assertTrue("$id $angle: $error", error <= 0.1)
                    if (angle == 0.0 && points === route) {
                        println("$id: ${points.size} -> ${display.size}, error=$error m")
                    }
                }
            }
        }
    }

    @Test fun preservesCollinearTurnaroundAndRepeatedPoints() {
        val out = (0..101).map { LatLng(36.0, 117.0 + it * 0.00002) }
        val points = out + out.reversed()
        val display = RouteDisplay.vertices(points)
        assertTrue(out.last() in display)
        assertTrue(maxError(points, display) < 0.1)
    }

    @Test fun longStraightUsesOneVertexPerBlockAndKeepsPartialTail() {
        val points = List(200_000) { LatLng(36.0 + it * 0.00001, 117.0) }
        val display = RouteDisplay.vertices(points)
        assertEquals(6251, display.size)
        assertTrue(maxError(points, display) < 0.1)
        assertEquals(200_000, points.size)
    }

    @Test fun shortStrokesNeedNoCopy() {
        val points = listOf(LatLng(0.0, 1.0), LatLng(0.0, 2.0))
        assertSame(points, RouteDisplay.vertices(points))
        assertTrue(RouteDisplay.vertices(emptyList()).isEmpty())
    }

    private fun maxError(source: List<LatLng>, display: List<LatLng>): Double {
        assertSame(source.first(), display.first())
        assertSame(source.last(), display.last())
        var start = 0
        var error = 0.0
        for (b in display.drop(1)) {
            val a = source[start]
            var end = start + 1
            while (source[end] !== b) end++
            for (i in start + 1 until end) {
                val f = (i - start).toDouble() / (end - start)
                val p = LatLng(a.lat + (b.lat - a.lat) * f, a.lng + (b.lng - a.lng) * f)
                error = maxOf(error, TrackMathUtils.distanceMeters(source[i], p))
            }
            start = end
        }
        assertEquals(source.lastIndex, start)
        return error
    }
}
