package com.mapeador.mini3.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KmlTest {
    @Test
    fun googleEarthPolygon() {
        val kml = """<?xml version="1.0" encoding="UTF-8"?>
<kml xmlns="http://www.opengis.net/kml/2.2"><Document><name>a.kml</name>
<Placemark><name><![CDATA[Galpão 2]]></name><Polygon><outerBoundaryIs><LinearRing><coordinates>
-35.7089,-9.6498,0 -35.7085,-9.6498,0 -35.7085,-9.6502,0 -35.7089,-9.6502,0 -35.7089,-9.6498,0
</coordinates></LinearRing></outerBoundaryIs>
<innerBoundaryIs><LinearRing><coordinates>-35.70875,-9.6499,0 -35.7086,-9.6499,0 -35.7086,-9.6500,0</coordinates></LinearRing></innerBoundaryIs>
</Polygon></Placemark></Document></kml>"""
        val r = Kml.parse(kml)
        assertEquals(4, r.points.size)
        assertEquals("Galpão 2", r.name)
        assertEquals(-9.6498, r.points[0].lat, 1e-9)
        assertEquals(-35.7089, r.points[0].lon, 1e-9)
    }

    @Test
    fun pathAndPoints() {
        val path = "<kml><Placemark><LineString><coordinates>-35.1,-9.1 -35.2,-9.1 -35.2,-9.2</coordinates></LineString></Placemark></kml>"
        assertEquals(3, Kml.parse(path).points.size)
        val pts = "<kml>" + listOf("-35.1,-9.1", "-35.2,-9.1", "-35.2,-9.2", "-35.1,-9.2").joinToString("") {
            "<Placemark><Point><coordinates>$it,0</coordinates></Point></Placemark>"
        } + "</kml>"
        assertEquals(4, Kml.parse(pts).points.size)
    }

    @Test(expected = PlanException::class)
    fun emptyFails() {
        Kml.parse("<kml><Document></Document></kml>")
    }
}

class SafeHeightTest {
    private val p = LatLon(-9.65, -35.71)

    @Test
    fun parseHeights() {
        assertEquals(12.0, SafeHeight.parseHeight("12")!!, 1e-9)
        assertEquals(12.5, SafeHeight.parseHeight("12,5 m")!!, 1e-9)
        assertEquals(30.48, SafeHeight.parseHeight("100 ft")!!, 1e-6)
        assertEquals(null, SafeHeight.parseHeight("alto"))
    }

    @Test
    fun tagsAndSuggestion() {
        val b = SafeHeight.fromTags(mapOf("building" to "yes", "building:levels" to "4"), p)!!
        assertEquals(13.5, b.heightM, 1e-9)
        val t = SafeHeight.fromTags(mapOf("man_made" to "mast"), p)!!
        assertTrue(!t.known)
        assertEquals(null, SafeHeight.fromTags(mapOf("highway" to "residential"), p))

        val r = SafeHeight.suggest(listOf(b, t.copy(heightM = 35.0, known = true)), 10.0, listOf(10.0, 12.0, 9.0), "decolagem")
        // 35 m + 20% = 42 → 45
        assertEquals(45, r.suggestedM)
        val none = SafeHeight.suggest(emptyList(), null, emptyList(), "x")
        assertEquals(30, none.suggestedM)
        val tall = SafeHeight.suggest(listOf(t.copy(heightM = 110.0)), null, emptyList(), "x")
        assertTrue(tall.exceedsLimit)
        assertEquals(120, tall.suggestedM)
    }
}

class ReconAndSimTest {
    private val origin = LatLon(-9.6498, -35.7089)
    private val frame = LocalFrame(origin)
    private fun area(w: Double = 80.0, h: Double = 40.0) =
        listOf(Xy(-w / 2, 20.0), Xy(w / 2, 20.0), Xy(w / 2, 20.0 + h), Xy(-w / 2, 20.0 + h)).map { frame.toLatLon(it) }

    @Test
    fun reconPlanGoesAroundAndHigh() {
        val p = GridPlanner.recon(area(), 90.0)
        assertEquals(90.0, p.params.altitudeM, 1e-9)
        assertTrue(p.params.camera.highRes)
        assertTrue(p.points.size >= 6)
        assertEquals(GridPlanner.RECON_NAME, p.name)
    }

    @Test
    fun gsdFor48mpIsSmaller() {
        val g12 = CameraModel.MP12.gsdCmPerPx(40.0)
        val g48 = CameraModel.MP48.gsdCmPerPx(40.0)
        assertTrue(g48 < g12 * 0.6)
    }

    @Test
    fun virtualFlightFinishesRecon() {
        val v = VirtualFlight(GridPlanner.recon(area(), 80.0), origin)
        v.start()
        var guard = 0
        while (!v.finished && guard++ < 20000) v.advance(1.0)
        assertTrue("alertas ${v.takeAlerts()}", v.completed)
        assertEquals(v.plan.photoCount, v.totalPhotos)
    }

    @Test
    fun virtualFlightSwapsBatteries() {
        // Área grande e baixa: precisa de mais de uma bateria.
        val p = GridPlanner.plan(area(400.0, 300.0), PlanParams(altitudeM = 30.0, stopForPhoto = true))
        val v = VirtualFlight(p, origin)
        v.start()
        var guard = 0
        while (!v.finished && guard++ < 40000) v.advance(1.0)
        val alerts = v.takeAlerts()
        assertTrue("alertas $alerts", v.completed)
        assertTrue("baterias ${v.batteries}", v.batteries >= 2)
        // Ao retomar, o último ponto pode ser fotografado de novo.
        assertTrue("fotos ${v.totalPhotos} de ${p.photoCount}", v.totalPhotos in p.photoCount..p.photoCount + v.batteries)
        println("simulação: ${p.photoCount} fotos, ${v.batteries} baterias, ${(v.elapsedS / 60).toInt()} min; estimativa ${GridPlanner.formatDuration(p.estimatedFlightTimeS)} → ${VirtualFlight.batteriesFor(p.estimatedFlightTimeS)} baterias")
    }
}

class FootprintTest {
    @Test
    fun cornersFollowHeading() {
        val c = LatLon(-9.65, -35.71)
        val f = LocalFrame(c)
        // Nariz para o leste: o topo da foto fica a leste.
        val pts = Footprint.corners(c, 90.0, 40.0, 30.0).map { f.toXy(it) }
        assertEquals(15.0, pts[0].x, 0.01)   // superior esquerdo: 15 m a leste
        assertEquals(20.0, pts[0].y, 0.01)   // e 20 m ao norte (lado esquerdo de quem olha para o leste)
        assertEquals(-15.0, pts[2].x, 0.01)
        assertEquals(-20.0, pts[2].y, 0.01)
    }
}

class ReconObliqueTest {
    private val origin = LatLon(-9.6498, -35.7089)
    private val frame = LocalFrame(origin)

    @Test
    fun cornersGetObliquePhotosFacingTheCenter() {
        val corners = listOf(Xy(-50.0, 20.0), Xy(50.0, 20.0), Xy(60.0, 90.0), Xy(-40.0, 80.0))
        val p = GridPlanner.recon(corners.map { frame.toLatLon(it) }, 80.0)
        val obliques = p.points.withIndex().filter { it.value.gimbalPitchDeg != null }
        assertEquals(4, obliques.size)

        val h = SimHarness(SimDrone(origin, 3).apply { windMps = Xy(2.5, -2.5); drainPerS = 0.02 })
        h.core.start(p, 0, h.drone.state(), h.nowMs)
        h.run(3600.0) { !h.drone.flying && h.t > 10 }
        assertTrue("alertas ${h.alerts}", h.alerts.any { it.startsWith("Missão concluída") })
        assertEquals(p.photoCount, h.core.photosOk)
        assertTrue("pedidos de câmera ${h.gimbalCmds}", h.gimbalCmds.count { it == -45.0 } == 4 && h.gimbalCmds.count { it == -90.0 } == 4)

        val c = Xy(corners.map { it.x }.average(), corners.map { it.y }.average())
        for ((idx, pt) in obliques) {
            val heading = h.photoHeadings.first { it.first == idx }.second
            val pos = frame.toXy(pt.pos)
            val want = Math.toDegrees(kotlin.math.atan2(c.x - pos.x, c.y - pos.y))
            assertTrue("foto $idx rumo $heading, esperado $want", kotlin.math.abs(Geo.angleDiffDeg(heading, want)) < 10.0)
        }
    }
}
