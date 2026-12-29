package com.mapeador.mini3.core

import kotlin.math.cos
import kotlin.math.sin

/**
 * Retângulo que uma foto cobre no chão, com a câmera apontada reto para baixo.
 * O topo da foto fica para a frente do drone (rumo do nariz).
 */
object Footprint {

    /**
     * Cantos na ordem: superior esquerdo, superior direito, inferior direito, inferior esquerdo.
     * @param widthM largura no chão (lado maior da foto, para os lados do drone)
     * @param heightM comprimento no chão (para a frente do drone)
     */
    fun corners(center: LatLon, headingDeg: Double, widthM: Double, heightM: Double): List<LatLon> {
        val frame = LocalFrame(center)
        val th = Math.toRadians(headingDeg)
        val fwd = Xy(sin(th), cos(th))      // frente
        val right = Xy(cos(th), -sin(th))   // direita
        val hw = widthM / 2
        val hh = heightM / 2
        return listOf(
            fwd * hh - right * hw,
            fwd * hh + right * hw,
            fwd * -hh + right * hw,
            fwd * -hh - right * hw,
        ).map { frame.toLatLon(it) }
    }

    /** Cantos da área coberta por uma foto tirada a [altitudeM] com a câmera [cam]. */
    fun ofPhoto(center: LatLon, headingDeg: Double, altitudeM: Double, cam: CameraModel): List<LatLon> =
        corners(center, headingDeg, altitudeM * cam.widthPerAltitude, altitudeM * cam.heightPerAltitude)
}
