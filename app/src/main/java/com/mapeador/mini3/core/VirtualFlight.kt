package com.mapeador.mini3.core

import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

/**
 * "Voo simulado" do app: roda a lógica de missão de verdade ([MissionCore]) com um drone
 * virtual ([SimDrone]), sem drone nenhum ligado. Quando a bateria virtual pede retorno, o drone
 * volta, pousa, a bateria é trocada e a missão continua de onde parou, como seria no campo.
 *
 * Premissas (aproximadas, para planejar): bateria do Mini 3 gastando 0,055% por segundo
 * (cerca de 23 min do cheio até o retorno automático) e vento constante.
 */
class VirtualFlight(
    val plan: MissionPlan,
    val home: LatLon,
    /** Vento em m/s (x = para leste, y = para norte). */
    val windMps: Xy = windFrom(135.0, 4.0),
    private val seed: Long = 7,
) {
    var harness = newHarness()
        private set

    /** Baterias usadas até agora (começa em 1). */
    var batteries = 1
        private set
    private var photosBefore = 0
    private var failedBefore = 0
    private var timeBefore = 0.0
    private var lastResume = 0
    private var alertsSeen = 0

    var finished = false
        private set
    var completed = false
        private set
    /** Avisos novos para a tela (ela os consome com [takeAlerts]). */
    private val newAlerts = ArrayList<String>()

    val core: MissionCore get() = harness.core
    val drone: SimDrone get() = harness.drone
    val totalPhotos: Int get() = photosBefore + harness.core.photosOk
    val totalFailed: Int get() = failedBefore + harness.core.photosFailed
    val elapsedS: Double get() = timeBefore + harness.t

    private fun newHarness(): SimHarness {
        val d = SimDrone(home, seed + batteries)
        d.battery = 100.0
        d.drainPerS = DRAIN_PER_S
        d.windMps = windMps
        return SimHarness(d)
    }

    fun start() {
        harness.core.start(plan, 0, harness.drone.state(), harness.nowMs)
    }

    fun state(): DroneState = harness.drone.state()

    // Os botões da barra de emergência também funcionam na simulação, para treinar.
    fun pause() = harness.core.pause(state(), harness.nowMs)
    fun resume() = harness.core.resume(state(), harness.nowMs)
    fun takeManual() = harness.core.takeManual(null, harness.nowMs)
    fun goHome() = harness.core.goHome(null, harness.nowMs)

    fun takeAlerts(): List<String> {
        val out = ArrayList(newAlerts)
        newAlerts.clear()
        return out
    }

    /** Avança [seconds] de tempo simulado. */
    fun advance(seconds: Double) {
        var left = seconds
        while (left > 0 && !finished) {
            harness.stepOnce()
            left -= 0.1
            collectAlerts()
            if (harness.lastResume >= 0) lastResume = harness.lastResume
            checkLanded()
            if (elapsedS > MAX_SIM_S || batteries > MAX_BATTERIES) {
                finished = true
                newAlerts += "Simulação interrompida: passou de ${MAX_BATTERIES} baterias ou ${(MAX_SIM_S / 3600).toInt()} h de voo."
            }
        }
    }

    private fun collectAlerts() {
        val a = harness.alerts
        while (alertsSeen < a.size) {
            val m = a[alertsSeen++]
            if (m.startsWith("Missão concluída")) completed = true
            newAlerts += m
        }
    }

    private fun checkLanded() {
        val d = harness.drone
        if (d.flying || harness.t < 10) return
        val phase = harness.core.phase
        if (completed) {
            finished = true
            return
        }
        if (phase == MissionCore.Phase.RETURNING && lowBattery) {
            // Troca de bateria e segue de onde parou.
            photosBefore += harness.core.photosOk
            failedBefore += harness.core.photosFailed
            timeBefore += harness.t
            batteries++
            alertsSeen = 0
            harness = newHarness()
            newAlerts += "Bateria trocada (bateria $batteries). A missão continua do ponto ${lastResume + 1}."
            harness.core.start(plan, lastResume, harness.drone.state(), harness.nowMs)
            return
        }
        // Pousou por outro motivo (por exemplo, o usuário tocou em Voltar para casa).
        finished = true
    }

    private val lowBattery: Boolean get() = harness.alerts.any { it.startsWith("Bateria em") }

    companion object {
        const val DRAIN_PER_S = 0.055
        const val MAX_SIM_S = 4 * 3600.0
        const val MAX_BATTERIES = 12
        /** Minutos de voo úteis por bateria, para a estimativa rápida do plano. */
        const val USABLE_MIN_PER_BATTERY = 20.0

        /** Vento vindo de [fromDeg] (0 = do norte, 135 = de sudeste) com [speed] m/s. */
        fun windFrom(fromDeg: Double, speed: Double): Xy {
            val toRad = Math.toRadians(fromDeg + 180.0)
            return Xy(sin(toRad) * speed, cos(toRad) * speed)
        }

        /** Estimativa rápida de baterias pelo tempo previsto do plano. */
        fun batteriesFor(flightTimeS: Double): Int =
            ceil(flightTimeS / (USABLE_MIN_PER_BATTERY * 60.0)).toInt().coerceAtLeast(1)
    }
}
