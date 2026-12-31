package com.mapeador.mini3.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ManualGuideTest {
    private val area = listOf(
        LatLon(-9.6500, -35.7350), LatLon(-9.6500, -35.7330),
        LatLon(-9.6515, -35.7330), LatLon(-9.6515, -35.7350),
    )

    @Test fun usaUmIntervaloDoDjiFlyEVelocidadeSegura() {
        val plan = GridPlanner.plan(area, PlanParams(altitudeM = 50.0))
        val g = ManualGuideBuilder.build(plan)
        assertTrue(g.intervalS in ManualGuideBuilder.INTERVALS_S)
        assertTrue(g.intervalS >= 3)
        assertTrue(g.speedMps in 0.5..ManualGuideBuilder.MAX_MANUAL_SPEED)
        // Nunca deixa as fotos mais longe do que o plano pede.
        assertTrue(g.photoSpacingM <= plan.photoSpacingM + 1e-9)
        assertTrue(g.frontOverlapPct >= 80)
        assertEquals(plan.lineCount, g.lines.size)
        assertEquals(0.0, g.lines.first().fromTakeoffM, 1e-6)
    }

    @Test fun linhasAlternamOSentido() {
        val plan = GridPlanner.plan(area, PlanParams(altitudeM = 40.0))
        val g = ManualGuideBuilder.build(plan)
        assertTrue(g.lines.size >= 3)
        val diff = Geo.normalizeDeg(g.lines[1].bearingDeg - g.lines[0].bearingDeg)
        assertTrue(kotlin.math.abs(kotlin.math.abs(diff) - 180.0) < 5.0)
        val txt = ManualGuideBuilder.text(g)
        assertTrue(txt.contains("Linha 1: comece no ponto de decolagem"))
        assertTrue(txt.contains("a cada ${g.intervalS} s"))
    }

    @Test fun altaResolucaoUsaIntervaloMinimoDe5s() {
        val plan = GridPlanner.plan(area, PlanParams(altitudeM = 60.0, camera = CameraModel.MP48))
        val g = ManualGuideBuilder.build(plan)
        assertTrue(g.intervalS >= 5)
        assertEquals("48 MP", g.resolution)
    }

    @Test fun pontosCardeais() {
        assertEquals("norte", ManualGuideBuilder.cardinal(0.0))
        assertEquals("leste", ManualGuideBuilder.cardinal(91.0))
        assertEquals("sudoeste", ManualGuideBuilder.cardinal(-135.0))
        assertEquals("noroeste", ManualGuideBuilder.cardinal(320.0))
    }
}
