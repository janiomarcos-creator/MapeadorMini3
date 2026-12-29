package com.mapeador.mini3.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Coordenada geográfica em graus decimais (WGS84). */
data class LatLon(val lat: Double, val lon: Double) {
    fun isValid(): Boolean =
        !lat.isNaN() && !lon.isNaN() && lat in -90.0..90.0 && lon in -180.0..180.0 &&
            !(lat == 0.0 && lon == 0.0)
}

/** Ponto num plano local em metros: x = leste, y = norte. */
data class Xy(val x: Double, val y: Double) {
    operator fun plus(o: Xy) = Xy(x + o.x, y + o.y)
    operator fun minus(o: Xy) = Xy(x - o.x, y - o.y)
    operator fun times(k: Double) = Xy(x * k, y * k)
    fun length(): Double = sqrt(x * x + y * y)
    fun dot(o: Xy): Double = x * o.x + y * o.y
}

object Geo {
    const val EARTH_RADIUS_M = 6_378_137.0

    private fun rad(d: Double) = d * PI / 180.0
    private fun deg(r: Double) = r * 180.0 / PI

    /** Distância em metros entre dois pontos (haversine). */
    fun distanceM(a: LatLon, b: LatLon): Double {
        val dLat = rad(b.lat - a.lat)
        val dLon = rad(b.lon - a.lon)
        val h = sin(dLat / 2) * sin(dLat / 2) +
            cos(rad(a.lat)) * cos(rad(b.lat)) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * EARTH_RADIUS_M * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    /** Rumo de a para b, em graus de -180 a 180 (0 = norte, 90 = leste). */
    fun bearingDeg(a: LatLon, b: LatLon): Double {
        val phi1 = rad(a.lat)
        val phi2 = rad(b.lat)
        val dLon = rad(b.lon - a.lon)
        val y = sin(dLon) * cos(phi2)
        val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLon)
        return normalizeDeg(deg(atan2(y, x)))
    }

    /** Leva um ângulo para o intervalo -180..180. */
    fun normalizeDeg(d: Double): Double {
        var a = d % 360.0
        if (a > 180.0) a -= 360.0
        if (a <= -180.0) a += 360.0
        return a
    }

    /** Diferença angular b - a, em -180..180. */
    fun angleDiffDeg(a: Double, b: Double): Double = normalizeDeg(b - a)

    /** Área em m² de um polígono no plano local (fórmula do laço). */
    fun areaM2(poly: List<Xy>): Double {
        if (poly.size < 3) return 0.0
        var s = 0.0
        for (i in poly.indices) {
            val p = poly[i]
            val q = poly[(i + 1) % poly.size]
            s += p.x * q.y - q.x * p.y
        }
        return abs(s) / 2.0
    }

    /** Verifica se as arestas do polígono se cruzam (polígono "torcido"). */
    fun isSelfIntersecting(poly: List<Xy>): Boolean {
        val n = poly.size
        if (n < 4) return false
        for (i in 0 until n) {
            val a1 = poly[i]
            val a2 = poly[(i + 1) % n]
            for (j in i + 1 until n) {
                if (j == i || (j + 1) % n == i || (i + 1) % n == j) continue
                val b1 = poly[j]
                val b2 = poly[(j + 1) % n]
                if (segmentsCross(a1, a2, b1, b2)) return true
            }
        }
        return false
    }

    private fun cross(o: Xy, a: Xy, b: Xy) = (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x)

    private fun segmentsCross(p1: Xy, p2: Xy, q1: Xy, q2: Xy): Boolean {
        val d1 = cross(q1, q2, p1)
        val d2 = cross(q1, q2, p2)
        val d3 = cross(p1, p2, q1)
        val d4 = cross(p1, p2, q2)
        return ((d1 > 0 && d2 < 0) || (d1 < 0 && d2 > 0)) &&
            ((d3 > 0 && d4 < 0) || (d3 < 0 && d4 > 0))
    }
}

/**
 * Plano local tangente (aproximação equiretangular), preciso o bastante para áreas de
 * alguns quilômetros, que é muito mais do que um Mini 3 cobre numa bateria.
 */
class LocalFrame(val origin: LatLon) {
    private val cosLat = cos(origin.lat * PI / 180.0)
    private val mPerDeg = Geo.EARTH_RADIUS_M * PI / 180.0

    fun toXy(p: LatLon): Xy =
        Xy((p.lon - origin.lon) * mPerDeg * cosLat, (p.lat - origin.lat) * mPerDeg)

    fun toLatLon(p: Xy): LatLon =
        LatLon(origin.lat + p.y / mPerDeg, origin.lon + p.x / (mPerDeg * cosLat))
}
