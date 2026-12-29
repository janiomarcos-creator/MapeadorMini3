package com.mapeador.mini3.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin

class MissionSimTest {
    private val origin = LatLon(-9.6498, -35.7089)
    private val frame = LocalFrame(origin)

    /** Galpão de ~80 × 40 m, um pouco ao norte do ponto de decolagem. */
    private fun area(): List<LatLon> =
        listOf(Xy(-40.0, 20.0), Xy(40.0, 20.0), Xy(40.0, 60.0), Xy(-40.0, 60.0)).map { frame.toLatLon(it) }

    private fun plan(stop: Boolean = true, alt: Double = 30.0) =
        GridPlanner.plan(area(), PlanParams(altitudeM = alt, stopForPhoto = stop, speedMps = 5.0))

    private fun harness(seed: Long = 1) = SimHarness(SimDrone(origin, seed))

    @Test
    fun fullMissionStopAndShootWithWind() {
        val h = harness()
        h.drone.windMps = Xy(6.0, 0.0)
        val p = plan(stop = true)
        h.core.start(p, 0, h.drone.state(), h.nowMs)
        h.run(3600.0) { !h.drone.flying && h.t > 10 }

        assertEquals("fotos", p.photoCount, h.core.photosOk)
        assertEquals(0, h.core.photosFailed)
        assertEquals(MissionCore.Phase.RETURNING, h.core.phase)
        assertTrue("alertas: ${h.alerts}", h.alerts.size == 1 && h.alerts[0].startsWith("Missão concluída"))
        // Cada foto foi tirada a menos de 3 m do ponto planejado (vento forte e GPS com ruído).
        h.photoPositions.forEach { (idx, xy) ->
            val planned = frame.toXy(p.points[idx].pos)
            assertTrue("foto $idx a ${(xy - planned).length()} m", (xy - planned).length() < 3.0)
        }
        assertTrue("pousou em casa", h.drone.pos.length() < 2.0)
        // O tempo simulado ficou dentro do previsto (+60%).
        assertTrue("tempo ${h.t} s, previsto ${p.estimatedFlightTimeS}", h.t < p.estimatedFlightTimeS * 1.6 + 60)
    }

    @Test
    fun manyWindsAndAreasAllFinish() {
        val rnd = Random(42)
        repeat(16) { run ->
            val h = harness(100L + run)
            h.drone.drainPerS = 0.01 // aqui o foco é a navegação, não a bateria
            val ang = rnd.nextDouble() * 2 * PI
            val w = rnd.nextDouble() * 8.0
            h.drone.windMps = Xy(sin(ang) * w, cos(ang) * w)
            // Quadriláteros irregulares, girados em qualquer direção.
            val rot = rnd.nextDouble() * 2 * PI
            val raw = listOf(Xy(-50.0, 10.0), Xy(45.0, 25.0), Xy(55.0, 80.0), Xy(-35.0, 70.0))
                .map { Xy(it.x + rnd.nextGaussian() * 8, it.y + rnd.nextGaussian() * 8) }
                .map { Xy(it.x * cos(rot) - it.y * sin(rot), it.x * sin(rot) + it.y * cos(rot)) }
            val stop = run % 2 == 0
            val p = GridPlanner.plan(raw.map { frame.toLatLon(it) }, PlanParams(altitudeM = 25.0 + run * 3, stopForPhoto = stop, crossGrid = run % 5 == 0))
            h.core.start(p, 0, h.drone.state(), h.nowMs)
            h.run(5400.0) { !h.drone.flying && h.t > 10 }
            assertTrue("rodada $run (vento ${"%.1f".format(w)} m/s): fase ${h.core.phase}, alertas ${h.alerts}",
                h.core.phase == MissionCore.Phase.RETURNING && h.alerts.size == 1 && h.alerts[0].startsWith("Missão concluída"))
            assertEquals("rodada $run fotos", p.photoCount, h.core.photosOk)
        }
    }

    @Test
    fun fullMissionContinuousShooting() {
        val h = harness(2)
        val p = plan(stop = false)
        h.core.start(p, 0, h.drone.state(), h.nowMs)
        h.run(3600.0) { !h.drone.flying && h.t > 10 }
        assertEquals(p.photoCount, h.core.photosOk)
        h.photoPositions.forEach { (idx, xy) ->
            val planned = frame.toXy(p.points[idx].pos)
            assertTrue("foto $idx a ${(xy - planned).length()} m", (xy - planned).length() < 3.0)
        }
    }

    @Test
    fun neverClimbsAboveMissionAltitude() {
        val h = harness(3)
        val p = plan(alt = 40.0)
        h.core.start(p, 0, h.drone.state(), h.nowMs)
        var maxAlt = 0.0
        h.run(3600.0) {
            if (!h.drone.returningHome) maxAlt = max(maxAlt, h.drone.alt)
            !h.drone.flying && h.t > 10
        }
        assertTrue("altura máxima $maxAlt", maxAlt <= 40.5)
    }

    @Test
    fun lowBatteryReturnsHomeAndResumeFinishesTheRest() {
        val h = harness(4)
        h.drone.battery = 40.0
        h.drone.drainPerS = 0.25 // descarrega rápido para forçar o retorno no meio
        val p = plan()
        h.core.start(p, 0, h.drone.state(), h.nowMs)
        h.run(3600.0) { !h.drone.flying && h.t > 10 }
        assertTrue("alertas: ${h.alerts}", h.alerts.any { it.startsWith("Bateria em") })
        val resume = h.lastResume
        assertTrue("retomada em $resume", resume in 1 until p.points.size)
        val firstPart = h.core.photosOk

        // Troca a bateria e retoma.
        h.drone.battery = 95.0
        h.drone.drainPerS = 0.04
        h.core.start(p, resume, h.drone.state(), h.nowMs)
        h.run(h.t + 3600.0) { !h.drone.flying && h.core.phase == MissionCore.Phase.RETURNING }
        assertTrue("fotos ${firstPart + h.core.photosOk} de ${p.photoCount}", firstPart + h.core.photosOk >= p.photoCount)
    }

    @Test
    fun remoteControllerTakeoverStopsTheApp() {
        val h = harness(5)
        h.core.start(plan(), 0, h.drone.state(), h.nowMs)
        h.run(60.0)
        assertTrue(h.core.isActive)
        h.drone.stickEnabled = false // piloto mudou a chave de modo
        val at = h.t
        h.run(at + 3.0)
        assertEquals(MissionCore.Phase.MANUAL, h.core.phase)
        // O app percebe em até 2 s e para de mandar comandos.
        assertEquals("comandos depois de assumir", 0, h.flyCmdsAfter(at + 2.0))
        h.run(at + 30.0)
        assertEquals(0, h.flyCmdsAfter(at + 2.0))
    }

    @Test
    fun appButtonGivesControlBack() {
        val h = harness(6)
        h.core.start(plan(), 0, h.drone.state(), h.nowMs)
        h.run(50.0)
        h.core.takeManual(null, h.nowMs)
        assertEquals(MissionCore.Phase.MANUAL, h.core.phase)
        assertTrue(!h.drone.stickEnabled)
        val at = h.t
        h.run(at + 20.0)
        assertEquals(0, h.flyCmdsAfter(at))
        // Continuar retoma a missão
        h.core.resume(h.drone.state(), h.nowMs)
        h.run(h.t + 3600.0) { !h.drone.flying }
        assertTrue(h.core.photosOk >= plan().photoCount - h.core.index)
    }

    @Test
    fun signalLossHandsControlBack() {
        val h = harness(7)
        h.core.start(plan(), 0, h.drone.state(), h.nowMs)
        h.run(60.0)
        h.drone.connected = false
        val at = h.t
        h.run(at + 5.0)
        assertEquals(MissionCore.Phase.MANUAL, h.core.phase)
        assertEquals(0, h.flyCmdsAfter(at + 0.2))
    }

    @Test
    fun weakGpsHandsControlBack() {
        val h = harness(8)
        h.core.start(plan(), 0, h.drone.state(), h.nowMs)
        h.run(60.0)
        h.drone.gpsLevel = 1
        h.drone.gpsSats = 4
        val at = h.t
        h.run(at + 6.0)
        assertEquals(MissionCore.Phase.MANUAL, h.core.phase)
        assertTrue(h.alerts.last().startsWith("O GPS"))
    }

    @Test
    fun invertedForwardAxisIsCaughtQuickly() {
        val h = harness(9)
        h.drone.pitchSign = -1.0 // se a convenção do eixo estiver errada, ele andaria de ré
        val p = plan()
        h.core.start(p, 0, h.drone.state(), h.nowMs)
        var maxAway = 0.0
        h.run(600.0) {
            val nearest = p.points.minOf { (frame.toXy(it.pos) - h.drone.pos).length() }
            if (h.drone.alt > 5) maxAway = max(maxAway, nearest)
            h.core.phase == MissionCore.Phase.MANUAL
        }
        assertEquals(MissionCore.Phase.MANUAL, h.core.phase)
        assertTrue(h.alerts.last().contains("afastando"))
        // Parou antes de se afastar mais de ~40 m da área (a decolagem fica 20 m fora dela).
        assertTrue("afastou $maxAway m", maxAway < 40.0)
    }

    @Test
    fun wrongHeadingConventionIsCaught() {
        for (offset in listOf(90.0, 180.0, -90.0)) {
            val h = harness(10)
            h.drone.yawOffsetDeg = offset
            val p = plan()
            h.core.start(p, 0, h.drone.state(), h.nowMs)
            var maxAway = 0.0
            h.run(900.0) {
                val nearest = p.points.minOf { (frame.toXy(it.pos) - h.drone.pos).length() }
                maxAway = max(maxAway, nearest)
                h.core.phase in setOf(MissionCore.Phase.MANUAL, MissionCore.Phase.PAUSED)
            }
            assertTrue("offset $offset: fase ${h.core.phase}", h.core.phase in setOf(MissionCore.Phase.MANUAL, MissionCore.Phase.PAUSED))
            assertTrue("offset $offset: afastou $maxAway m", maxAway < 60.0)
        }
    }

    @Test
    fun photoRetriedOnceWhenItFails() {
        val h = harness(11)
        h.drone.failFirstPhotoTry = true
        val p = plan()
        h.core.start(p, 0, h.drone.state(), h.nowMs)
        h.run(3600.0) { !h.drone.flying && h.t > 10 }
        assertEquals(p.photoCount, h.core.photosOk)
        assertEquals(0, h.core.photosFailed)
    }

    @Test
    fun takeoffRefusedAborts() {
        val h = harness(12)
        h.drone.refuseTakeoff = true
        h.core.start(plan(), 0, h.drone.state(), h.nowMs)
        h.run(40.0)
        assertEquals(MissionCore.Phase.ABORTED, h.core.phase)
        assertEquals(0, h.flyCmdsAfter(0.0))
    }

    @Test
    fun directionTestGoesNorthAndComesBack() {
        val h = harness(13)
        h.drone.takeOff()
        h.drone.alt = 10.0
        val start = h.drone.state().location!!
        val p = GridPlanner.directionTest(start, 10.0)
        h.core.start(p, 0, h.drone.state(), h.nowMs)
        var maxNorth = 0.0
        var maxSide = 0.0
        h.run(120.0) {
            maxNorth = max(maxNorth, h.drone.pos.y)
            maxSide = max(maxSide, abs(h.drone.pos.x))
            h.core.phase == MissionCore.Phase.FINISHED
        }
        assertEquals(MissionCore.Phase.FINISHED, h.core.phase)
        assertTrue("foi ao norte $maxNorth m", maxNorth in 13.5..17.0)
        assertTrue("desvio lateral $maxSide m", maxSide < 3.0)
        assertTrue("voltou ${h.drone.pos.length()} m", h.drone.pos.length() < 2.0)
        assertTrue(!h.drone.stickEnabled)
        assertEquals(0, h.core.photosOk)
    }

    @Test
    fun preflightBlocksUnsafeStarts() {
        val core = MissionCore(object : MissionSink {
            override fun send(cmd: DroneCmd) = Unit
            override fun alert(message: String) = Unit
            override fun resumeIndex(index: Int) = Unit
            override fun log(line: String) = Unit
        })
        val p = plan(alt = 60.0)
        val good = SimDrone(origin).state()
        assertTrue(core.preflight(p, 0, good).errors.isEmpty())
        assertTrue(core.preflight(p, 0, good.copy(gpsSatellites = 7)).errors.any { it.startsWith("GPS fraco") })
        assertTrue(core.preflight(p, 0, good.copy(batteryPercent = 30)).errors.any { it.startsWith("Bateria") })
        assertTrue(core.preflight(p, 0, good.copy(heightLimitM = 50)).errors.any { it.contains("limite de altura") })
        assertTrue(core.preflight(p, 0, good.copy(connected = false)).errors.isNotEmpty())
        assertTrue(core.preflight(p, 0, good.copy(sdkRegistered = false)).errors.isNotEmpty())
        val far = good.copy(location = frame.toLatLon(Xy(0.0, -900.0)), home = frame.toLatLon(Xy(0.0, -900.0)))
        assertTrue(core.preflight(p, 0, far).errors.any { it.contains("m do drone") || it.contains("decolagem") })
    }
}
