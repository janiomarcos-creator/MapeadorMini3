package com.mapeador.mini3.core

import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin

/**
 * Drone simulado de forma simples, para testar a lógica da missão inteira sem drone
 * (nos testes automáticos e no "Voo simulado" do app):
 * aceleração e giro limitados, vento, ruído no GPS e na bússola, bateria descarregando,
 * atraso nas respostas e falhas provocadas de propósito.
 */
class SimDrone(val origin: LatLon, seed: Long = 1) {
    val frame = LocalFrame(origin)
    private val rnd = Random(seed)

    var pos = Xy(0.0, 0.0)
    var alt = 0.0
    var heading = 0.0
    private var vel = Xy(0.0, 0.0)
    var flying = false
    var stickEnabled = false
    var connected = true
    var gpsLevel = 5
    var gpsSats = 18
    var battery = 95.0
    var drainPerS = 0.04
    var returningHome = false
        set(v) { field = v; if (v) descending = false }
    private var descending = false
    val home = origin

    // Falhas que os testes podem ligar
    var pitchSign = 1.0        // -1 = "para a frente" faz o drone ir para trás
    var yawOffsetDeg = 0.0     // erro na convenção do rumo
    var windMps = Xy(0.0, 0.0)
    var windResidual = 0.15    // fração do vento que o controle de velocidade não compensa
    var refuseTakeoff = false
    var failFirstPhotoTry = false

    private var cmd: DroneCmd? = null
    private var cmdAtS = -10.0
    var timeS = 0.0

    fun command(c: DroneCmd) {
        if (!stickEnabled) return // o drone ignora o virtual stick sem controle
        cmd = c
        cmdAtS = timeS
    }

    fun step(dt: Double) {
        timeS += dt
        if (flying) battery -= drainPerS * dt
        if (!flying) return

        var targetV = Xy(0.0, 0.0)
        var targetAlt = alt
        if (returningHome) {
            val toHome = Xy(0.0, 0.0) - pos
            val d = toHome.length()
            if (d <= 1.0) descending = true
            if (d > 0.3) targetV = toHome * (min(8.0, d) / d)
            targetAlt = if (descending) 0.0 else max(alt, 30.0)
        } else if (stickEnabled && timeS - cmdAtS < 0.5) {
            val c = cmd
            if (c is DroneCmd.Fly) {
                turnToward(c.yawDeg + yawOffsetDeg, dt)
                val h = heading * PI / 180
                targetV = Xy(sin(h), cos(h)) * (c.forwardMps * pitchSign)
                targetAlt = c.altitudeM
            } else if (c is DroneCmd.Hover) {
                c.yawDeg?.let { turnToward(it + yawOffsetDeg, dt) }
                c.altitudeM?.let { targetAlt = it }
            }
        }
        // aceleração limitada a 4 m/s²
        val dv = targetV - vel
        val maxDv = 4.0 * dt
        vel = if (dv.length() > maxDv) vel + dv * (maxDv / dv.length()) else targetV
        pos = pos + (vel + windMps * windResidual) * dt
        val dz = targetAlt - alt
        alt += sign(dz) * min(abs(dz), (if (dz > 0) 3.0 else 2.5) * dt)
        if (returningHome && descending && alt <= 0.05) {
            flying = false
            returningHome = false
            alt = 0.0
        }
    }

    private fun turnToward(yaw: Double, dt: Double) {
        val err = Geo.angleDiffDeg(heading, yaw)
        heading = Geo.normalizeDeg(heading + sign(err) * min(abs(err), 100.0 * dt))
    }

    fun state(): DroneState {
        val noisy = Xy(pos.x + rnd.nextGaussian() * 0.3, pos.y + rnd.nextGaussian() * 0.3)
        return DroneState(
            connected = connected,
            location = frame.toLatLon(noisy),
            altitudeM = alt + rnd.nextGaussian() * 0.1,
            headingDeg = Geo.normalizeDeg(heading + rnd.nextGaussian() * 1.0),
            gpsSatellites = gpsSats,
            gpsLevel = gpsLevel,
            batteryPercent = battery.toInt(),
            batteryNeededToGoHome = 10 + (pos.length() / 100).toInt(),
            isFlying = flying,
            home = home,
            heightLimitM = 120,
            goHomeHeightM = 30,
            virtualStickEnabled = stickEnabled,
        )
    }

    fun takeOff(): Boolean {
        if (refuseTakeoff) return false
        flying = true
        alt = 1.2
        return true
    }

    fun land() {
        flying = false
        alt = 0.0
    }
}

/** Liga a lógica da missão ao drone simulado, com atrasos parecidos com os reais. */
class SimHarness(val drone: SimDrone) : MissionSink {
    val core = MissionCore(this)
    val alerts = ArrayList<String>()
    val cmds = ArrayList<Pair<Double, DroneCmd>>()
    val photoPositions = ArrayList<Pair<Int, Xy>>()
    /** Inclinações de câmera pedidas pela missão. */
    val gimbalCmds = ArrayList<Double>()
    /** Rumo do drone em cada foto (índice do ponto, graus). */
    val photoHeadings = ArrayList<Pair<Int, Double>>()
    var lastResume = -1
    private val pending = ArrayList<Pair<Double, () -> Unit>>()
    private var photoTries = HashMap<Int, Int>()
    var t = 0.0
    val nowMs get() = (t * 1000).toLong()

    private fun later(delayS: Double, f: () -> Unit) { pending += (t + delayS) to f }

    override fun send(cmd: DroneCmd) {
        cmds += t to cmd
        when (cmd) {
            is DroneCmd.Fly, is DroneCmd.Hover -> drone.command(cmd)
            DroneCmd.TakeOff -> later(0.5) {
                val ok = drone.takeOff()
                core.onTakeOffResult(if (ok) null else "recusou", nowMs)
            }
            DroneCmd.EnableStick -> later(0.3) {
                drone.stickEnabled = true
                core.onEnableResult(null, drone.state(), nowMs)
            }
            DroneCmd.ReleaseStick -> drone.stickEnabled = false
            DroneCmd.ReturnHome -> {
                drone.stickEnabled = false
                later(0.3) {
                    drone.returningHome = true
                    core.onReturnHomeResult(null, nowMs)
                }
            }
            DroneCmd.ShootPhoto -> {
                val idx = core.index
                val tries = (photoTries[idx] ?: 0) + 1
                photoTries[idx] = tries
                val fail = drone.failFirstPhotoTry && tries == 1
                if (!fail) {
                    photoPositions += idx to drone.pos
                    photoHeadings += idx to drone.heading
                }
                later(0.5) { core.onPhotoResult(if (fail) "falha simulada" else null, drone.state(), nowMs) }
            }
            DroneCmd.PrepareCamera -> later(1.0) { core.onCameraReady(nowMs) }
            is DroneCmd.Gimbal -> gimbalCmds += cmd.pitchDeg
        }
    }

    override fun alert(message: String) { alerts += message }
    override fun resumeIndex(index: Int) { lastResume = index }
    override fun log(line: String) = Unit

    /** Roda o laço de 10 Hz até [untilS] ou até a condição ser verdadeira. */
    fun run(untilS: Double, stopWhen: () -> Boolean = { false }) {
        while (t < untilS && !stopWhen()) stepOnce()
    }

    /** Avança 0,1 s: o drone se move, as respostas atrasadas chegam e a missão decide. */
    fun stepOnce() {
        t += 0.1
        drone.step(0.1)
        val due = pending.filter { it.first <= t }
        pending.removeAll(due)
        due.forEach { it.second() }
        core.tick(drone.state(), nowMs)
    }

    fun flyCmdsAfter(s: Double) = cmds.count { it.first > s && it.second is DroneCmd.Fly }
}
