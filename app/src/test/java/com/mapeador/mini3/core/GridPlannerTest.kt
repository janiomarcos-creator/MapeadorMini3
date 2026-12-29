package com.mapeador.mini3.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.math.abs

class GridPlannerTest {

    // Retângulo de ~100 m (leste-oeste) por ~60 m (norte-sul) perto de Maceió.
    private val origin = LatLon(-9.6498, -35.7089)
    private val frame = LocalFrame(origin)
    private val rect = listOf(Xy(0.0, 0.0), Xy(100.0, 0.0), Xy(100.0, 60.0), Xy(0.0, 60.0)).map { frame.toLatLon(it) }

    @Test
    fun cameraFootprintMatchesFov() {
        val cam = CameraModel()
        // FOV horizontal de um 4:3 com 82,1° na diagonal fica perto de 69,7°.
        assertEquals(69.7, cam.horizontalFovDeg, 0.5)
        val p = GridPlanner.plan(rect, PlanParams(altitudeM = 40.0))
        assertEquals(40.0 * cam.widthPerAltitude, p.footprintWidthM, 1e-6)
        // GSD a 40 m: ~1,4 cm/px
        assertEquals(1.4, p.gsdCmPerPx, 0.1)
    }

    @Test
    fun linesFollowLongestEdgeAndCoverArea() {
        val p = GridPlanner.plan(rect, PlanParams(altitudeM = 40.0, sideOverlap = 0.7, frontOverlap = 0.8))
        // Lado mais comprido é leste-oeste: linhas a 90° (ou -90°).
        assertEquals(90.0, abs(p.lineAngleDeg), 1.0)
        // Faixa de 60 m com linhas a cada ~16,7 m: 5 linhas.
        val expected = kotlin.math.ceil(60.0 / p.lineSpacingM).toInt() + 1
        assertEquals(expected, p.lineCount)
        // Todo ponto fica dentro do retângulo, mais a sobra de 10 m nas pontas.
        p.points.forEach {
            val xy = frame.toXy(it.pos)
            assertTrue("x=${xy.x}", xy.x in -10.5..110.5)
            assertTrue("y=${xy.y}", xy.y in -p.lineSpacingM..60.0 + p.lineSpacingM)
        }
        // As linhas cobrem as bordas norte e sul.
        val ys = p.points.map { frame.toXy(it.pos).y }
        assertTrue(ys.min() <= 0.5)
        assertTrue(ys.max() >= 59.5)
    }

    @Test
    fun consecutivePhotosRespectSpacingAndSnake() {
        val p = GridPlanner.plan(rect, PlanParams(altitudeM = 40.0))
        val byLine = p.points.groupBy { it.line }
        byLine.values.forEach { pts ->
            for (i in 1 until pts.size) {
                val d = Geo.distanceM(pts[i - 1].pos, pts[i].pos)
                assertTrue("passo $d maior que ${p.photoSpacingM}", d <= p.photoSpacingM + 0.01)
            }
        }
        // Zigue-zague: o fim de uma linha fica perto do começo da seguinte.
        for (l in 1 until p.lineCount) {
            val end = byLine[l]!!.last().pos
            val nextStart = byLine[l + 1]!!.first().pos
            assertTrue(Geo.distanceM(end, nextStart) < p.lineSpacingM + 1.0)
        }
    }

    @Test
    fun crossGridDoublesLines() {
        val single = GridPlanner.plan(rect, PlanParams(altitudeM = 40.0))
        val cross = GridPlanner.plan(rect, PlanParams(altitudeM = 40.0, crossGrid = true))
        assertTrue(cross.lineCount > single.lineCount)
        assertTrue(cross.photoCount > single.photoCount)
    }

    @Test
    fun continuousModeLimitsSpeedByShotInterval() {
        val p = GridPlanner.plan(rect, PlanParams(altitudeM = 20.0, frontOverlap = 0.85, stopForPhoto = false, speedMps = 10.0))
        // 2,5 s entre fotos no mínimo
        assertTrue(p.photoSpacingM / p.effectiveSpeedMps >= 2.5 - 1e-9 || p.effectiveSpeedMps == 1.0)
    }

    @Test
    fun rejectsBadInput() {
        expectFail { GridPlanner.plan(rect.take(2), PlanParams()) }
        expectFail { GridPlanner.plan(rect, PlanParams(altitudeM = 121.0)) }
        expectFail { GridPlanner.plan(rect, PlanParams(altitudeM = 5.0)) }
        expectFail { GridPlanner.plan(rect, PlanParams(frontOverlap = 0.95)) }
        // Contorno cruzado (gravata-borboleta)
        val bow = listOf(Xy(0.0, 0.0), Xy(100.0, 60.0), Xy(100.0, 0.0), Xy(0.0, 60.0)).map { frame.toLatLon(it) }
        expectFail { GridPlanner.plan(bow, PlanParams()) }
    }

    @Test
    fun rotatedPolygonWorks() {
        // Quadrilátero inclinado ~30°, como um galpão fora do norte.
        val pts = listOf(Xy(0.0, 0.0), Xy(86.6, 50.0), Xy(61.6, 93.3), Xy(-25.0, 43.3)).map { frame.toLatLon(it) }
        val p = GridPlanner.plan(pts, PlanParams(altitudeM = 30.0))
        assertEquals(60.0, p.lineAngleDeg, 1.0)
        assertTrue(p.photoCount > 10)
    }

    private fun expectFail(block: () -> Unit) {
        try {
            block(); fail("devia ter recusado")
        } catch (_: PlanException) {
        }
    }
}

class GuidanceTest {
    private val o = LatLon(-9.6498, -35.7089)
    private val f = LocalFrame(o)

    @Test
    fun pointsNoseAtTargetAndMovesForward() {
        val to = f.toLatLon(Xy(0.0, 50.0)) // 50 m ao norte
        val c = Guidance.compute(cur = o, headingDeg = 0.0, from = null, to = to, cruiseMps = 5.0, stopAtTarget = false)
        assertEquals(0.0, c.yawDeg, 1.0)
        assertEquals(5.0, c.forwardMps, 0.01)
        assertTrue(!c.arrived)
    }

    @Test
    fun turnsInPlaceWhenFacingWrongWay() {
        val to = f.toLatLon(Xy(50.0, 0.0)) // leste
        val c = Guidance.compute(cur = o, headingDeg = -90.0, from = null, to = to, cruiseMps = 5.0, stopAtTarget = false)
        assertEquals(90.0, c.yawDeg, 1.0)
        assertEquals(0.0, c.forwardMps, 1e-9)
    }

    @Test
    fun correctsCrossTrackTowardLine() {
        val from = f.toLatLon(Xy(0.0, 0.0))
        val to = f.toLatLon(Xy(0.0, 100.0))
        val cur = f.toLatLon(Xy(5.0, 20.0)) // 5 m a leste da linha
        val c = Guidance.compute(cur = cur, headingDeg = 0.0, from = from, to = to, cruiseMps = 5.0, stopAtTarget = false)
        assertTrue("deve virar para oeste, yaw=${c.yawDeg}", c.yawDeg < -5.0)
    }

    @Test
    fun brakesBeforeStopPoint() {
        val to = f.toLatLon(Xy(0.0, 2.0))
        val c = Guidance.compute(cur = o, headingDeg = 0.0, from = null, to = to, cruiseMps = 8.0, stopAtTarget = true)
        assertTrue(c.forwardMps <= 2.1)
        val arrived = Guidance.compute(cur = f.toLatLon(Xy(0.0, 1.5)), headingDeg = 0.0, from = null, to = to, cruiseMps = 8.0, stopAtTarget = true)
        assertTrue(arrived.arrived)
        assertEquals(0.0, arrived.forwardMps, 1e-9)
    }
}
