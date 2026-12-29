package com.mapeador.mini3.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Comando calculado para um ciclo de controle (10 vezes por segundo). */
data class GuidanceCmd(
    /** Velocidade para a frente do drone (m/s). */
    val forwardMps: Double,
    /** Rumo absoluto que o nariz do drone deve apontar (graus, -180..180, 0 = norte). */
    val yawDeg: Double,
    val distToTargetM: Double,
    val crossTrackM: Double,
    val headingErrorDeg: Double,
    val arrived: Boolean,
)

/**
 * Navegação por "cenoura": o drone mira um ponto um pouco à frente na linha entre o ponto
 * anterior e o próximo, e anda para a frente com o nariz apontado para ele. Usa só o
 * movimento para a frente e o giro, que são os eixos mais simples do "virtual stick".
 */
object Guidance {

    /** Aceleração usada para calcular a frenagem antes de um ponto de parada (m/s²). */
    const val BRAKE_ACCEL = 1.0

    /** Acima deste erro de rumo o drone só gira, sem andar. */
    const val MAX_HEADING_ERROR_TO_MOVE = 35.0

    fun compute(
        cur: LatLon,
        headingDeg: Double,
        from: LatLon?,
        to: LatLon,
        cruiseMps: Double,
        stopAtTarget: Boolean,
        arriveTolM: Double = 1.0,
        lookaheadM: Double = 6.0,
    ): GuidanceCmd {
        val origin = from ?: cur
        val frame = LocalFrame(origin)
        val pc = frame.toXy(cur)
        val pt = frame.toXy(to)
        val seg = pt // from = origem
        val segLen = seg.length()
        val distToTarget = (pt - pc).length()

        val carrot: Xy
        val cross: Double
        val remaining: Double
        if (from == null || segLen < 0.5) {
            carrot = pt
            cross = 0.0
            remaining = distToTarget
        } else {
            val u = seg * (1.0 / segLen)
            val n = Xy(-u.y, u.x)
            val along = pc.dot(u)
            cross = pc.dot(n)
            remaining = segLen - along
            val carrotAlong = min(max(along, 0.0) + lookaheadM, segLen)
            carrot = u * carrotAlong
        }

        val toCarrot = carrot - pc
        val bearing = if (toCarrot.length() < 0.8) {
            if (from != null && segLen >= 0.5) Math.toDegrees(atan2(seg.x, seg.y))
            else headingDeg
        } else {
            Math.toDegrees(atan2(toCarrot.x, toCarrot.y))
        }
        val yaw = Geo.normalizeDeg(bearing)
        val err = Geo.angleDiffDeg(headingDeg, yaw)

        val arrived = distToTarget <= arriveTolM ||
            (from != null && segLen >= 0.5 && remaining <= arriveTolM && abs(cross) <= 3.0)

        var speed = cruiseMps
        if (stopAtTarget) {
            // v = raiz(2·a·d): chega ao ponto já freando.
            speed = min(speed, sqrt(2 * BRAKE_ACCEL * max(distToTarget, 0.0)))
            speed = max(speed, if (distToTarget > arriveTolM) 0.3 else 0.0)
        }
        speed = if (abs(err) > MAX_HEADING_ERROR_TO_MOVE) 0.0 else speed * cos(err * PI / 180.0)
        if (arrived && stopAtTarget) speed = 0.0

        return GuidanceCmd(
            forwardMps = speed.coerceIn(0.0, cruiseMps),
            yawDeg = yaw,
            distToTargetM = distToTarget,
            crossTrackM = cross,
            headingErrorDeg = err,
            arrived = arrived,
        )
    }
}
