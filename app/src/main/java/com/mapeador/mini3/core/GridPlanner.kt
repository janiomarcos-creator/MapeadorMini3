package com.mapeador.mini3.core

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/**
 * Câmera do DJI Mini 3, pelos dados da DJI (dji.com/mini-3/specs):
 * FOV diagonal 82,1°, foto única de 12 MP (4000 × 3000, proporção 4:3).
 */
data class CameraModel(
    val name: String = "DJI Mini 3 (12 MP)",
    val diagonalFovDeg: Double = 82.1,
    val imageWidthPx: Int = 4000,
    val imageHeightPx: Int = 3000,
    /** Tempo mínimo entre fotos para o cartão gravar com folga (segundos). */
    val minShotIntervalS: Double = 2.5,
    /** true = modo 48 MP (alta resolução) da câmera. */
    val highRes: Boolean = false,
) {
    /** Texto curto para a tela, por exemplo "12 MP (4000 × 3000)". */
    val label: String get() = (if (highRes) "48 MP" else "12 MP") + " (${imageWidthPx} × ${imageHeightPx})"

    companion object {
        /** Foto normal de 12 MP: grava rápido, serve para fotografar andando. */
        val MP12 = CameraModel()

        /**
         * Foto de 48 MP (8064 × 6048). O sensor do Mini 3 é "Quad Bayer": o ganho real de
         * detalhe fica abaixo de 4 vezes, e cada foto leva alguns segundos para gravar.
         */
        val MP48 = CameraModel(
            name = "DJI Mini 3 (48 MP)",
            imageWidthPx = 8064,
            imageHeightPx = 6048,
            minShotIntervalS = 5.0,
            highRes = true,
        )

        fun of(highRes: Boolean) = if (highRes) MP48 else MP12
    }

    /** Detalhe no chão (cm por pixel) voando a [altitudeM]. */
    fun gsdCmPerPx(altitudeM: Double): Double = altitudeM * widthPerAltitude / imageWidthPx * 100.0

    private val aspectW: Double get() = imageWidthPx.toDouble()
    private val aspectH: Double get() = imageHeightPx.toDouble()
    private val diag: Double get() = kotlin.math.sqrt(aspectW * aspectW + aspectH * aspectH)

    /** Largura no chão dividida pela altura (lado maior da foto). */
    val widthPerAltitude: Double
        get() = 2 * tan(diagonalFovDeg / 2 * PI / 180.0) * aspectW / diag

    /** Comprimento no chão dividido pela altura (lado menor da foto). */
    val heightPerAltitude: Double
        get() = 2 * tan(diagonalFovDeg / 2 * PI / 180.0) * aspectH / diag

    val horizontalFovDeg: Double get() = 2 * atan(widthPerAltitude / 2) * 180.0 / PI
}

data class PlanParams(
    /** Altura de voo acima do ponto de decolagem, em metros. */
    val altitudeM: Double = 40.0,
    /** Sobreposição frontal (0.50 a 0.90). */
    val frontOverlap: Double = 0.80,
    /** Sobreposição lateral (0.50 a 0.90). */
    val sideOverlap: Double = 0.70,
    /** Direção das linhas em graus (0 = norte). Nulo = automático, ao longo do lado mais comprido. */
    val lineAngleDeg: Double? = null,
    /** Repete a grade a 90° para melhorar o modelo 3D (paredes, telhados). */
    val crossGrid: Boolean = false,
    /** Quanto cada linha passa além do contorno, em metros. */
    val overshootM: Double = 10.0,
    /** Velocidade desejada (m/s); o planejador reduz se as fotos ficarem perto demais no tempo. */
    val speedMps: Double = 5.0,
    /** true = para e paira em cada foto (fotos mais nítidas); false = fotografa andando. */
    val stopForPhoto: Boolean = true,
    val camera: CameraModel = CameraModel(),
)

data class MissionPoint(
    val pos: LatLon,
    /** Número da linha (começa em 1). */
    val line: Int,
    val shoot: Boolean = true,
    /** Inclinação da câmera para esta foto (null = reto para baixo, -90°). */
    val gimbalPitchDeg: Double? = null,
    /** Rumo do nariz para esta foto (null = o rumo em que o drone chegou). */
    val faceYawDeg: Double? = null,
)

data class MissionPlan(
    val params: PlanParams,
    val points: List<MissionPoint>,
    val lineCount: Int,
    val lineSpacingM: Double,
    val photoSpacingM: Double,
    val footprintWidthM: Double,
    val footprintHeightM: Double,
    val gsdCmPerPx: Double,
    val pathLengthM: Double,
    val effectiveSpeedMps: Double,
    val estimatedFlightTimeS: Double,
    val areaM2: Double,
    val lineAngleDeg: Double,
    /** true = volta para casa e pousa ao terminar; false = para no último ponto e devolve o controle. */
    val endWithReturnHome: Boolean = true,
    /** Nome mostrado na tela. */
    val name: String = "Mapeamento",
) {
    val photoCount: Int get() = points.count { it.shoot }
}

class PlanException(message: String) : Exception(message)

object GridPlanner {

    const val MAX_ALTITUDE_M = 120.0
    const val MIN_ALTITUDE_M = 10.0
    const val MAX_POINTS = 2000

    fun plan(polygon: List<LatLon>, p: PlanParams): MissionPlan {
        if (polygon.size < 3) throw PlanException("Marque pelo menos 3 pontos na área.")
        if (polygon.any { !it.isValid() }) throw PlanException("Há um ponto com coordenada inválida.")
        if (p.altitudeM < MIN_ALTITUDE_M || p.altitudeM > MAX_ALTITUDE_M) {
            throw PlanException("A altura precisa ficar entre ${MIN_ALTITUDE_M.toInt()} e ${MAX_ALTITUDE_M.toInt()} m.")
        }
        if (p.frontOverlap !in 0.5..0.9 || p.sideOverlap !in 0.5..0.9) {
            throw PlanException("As sobreposições precisam ficar entre 50% e 90%.")
        }
        if (p.speedMps !in 1.0..10.0) throw PlanException("A velocidade precisa ficar entre 1 e 10 m/s.")

        val origin = LatLon(polygon.map { it.lat }.average(), polygon.map { it.lon }.average())
        val frame = LocalFrame(origin)
        val poly = polygon.map { frame.toXy(it) }
        if (Geo.isSelfIntersecting(poly)) {
            throw PlanException("O contorno está cruzado. Marque os cantos em sequência, dando a volta na área.")
        }
        val area = Geo.areaM2(poly)
        if (area < 100.0) throw PlanException("A área é pequena demais (menos de 100 m²).")

        val cam = p.camera
        val fpW = p.altitudeM * cam.widthPerAltitude
        val fpH = p.altitudeM * cam.heightPerAltitude
        val lineSpacing = fpW * (1 - p.sideOverlap)
        val photoSpacing = fpH * (1 - p.frontOverlap)
        val gsdCm = fpW / cam.imageWidthPx * 100.0

        val angle = p.lineAngleDeg ?: longestEdgeBearing(poly)
        val pts = ArrayList<MissionPoint>()
        var lineNo = 0
        lineNo = sweep(poly, angle, lineSpacing, photoSpacing, p.overshootM, frame, lineNo, pts, null)
        if (p.crossGrid) {
            val last = pts.lastOrNull()?.let { frame.toXy(it.pos) }
            lineNo = sweep(poly, angle + 90.0, lineSpacing, photoSpacing, p.overshootM, frame, lineNo, pts, last)
        }
        if (pts.isEmpty()) throw PlanException("Não foi possível traçar linhas nessa área.")
        if (pts.size > MAX_POINTS) {
            throw PlanException("O plano ficou com ${pts.size} fotos. Aumente a altura ou diminua a área.")
        }

        var length = 0.0
        for (i in 1 until pts.size) length += Geo.distanceM(pts[i - 1].pos, pts[i].pos)

        val speed = if (p.stopForPhoto) p.speedMps
        else min(p.speedMps, photoSpacing / cam.minShotIntervalS).coerceAtLeast(1.0)
        // Tempo: deslocamento + (no modo parar) ~4 s por foto para frear, estabilizar e gravar
        // + 8 s por curva entre linhas + subida e descida.
        val perPhoto = if (!p.stopForPhoto) 0.0 else if (cam.highRes) 6.0 else 4.0
        val time = length / speed + pts.size * perPhoto + lineNo * 8.0 + 2 * p.altitudeM / 3.0

        return MissionPlan(
            params = p,
            points = pts,
            lineCount = lineNo,
            lineSpacingM = lineSpacing,
            photoSpacingM = photoSpacing,
            footprintWidthM = fpW,
            footprintHeightM = fpH,
            gsdCmPerPx = gsdCm,
            pathLengthM = length,
            effectiveSpeedMps = speed,
            estimatedFlightTimeS = time,
            areaM2 = area,
            lineAngleDeg = Geo.normalizeDeg(angle),
        )
    }

    /** Rumo (graus) do lado mais comprido do polígono: linhas paralelas a ele dão menos curvas. */
    fun longestEdgeBearing(poly: List<Xy>): Double {
        var best = 0.0
        var bestLen = -1.0
        for (i in poly.indices) {
            val a = poly[i]
            val b = poly[(i + 1) % poly.size]
            val d = b - a
            val len = d.length()
            if (len > bestLen) {
                bestLen = len
                best = Math.toDegrees(kotlin.math.atan2(d.x, d.y))
            }
        }
        return best
    }

    /**
     * Varre o polígono com linhas paralelas na direção [angleDeg].
     * Gira o polígono para que as linhas fiquem horizontais, corta e gira de volta.
     */
    private fun sweep(
        poly: List<Xy>,
        angleDeg: Double,
        lineSpacing: Double,
        photoSpacing: Double,
        overshoot: Double,
        frame: LocalFrame,
        startLineNo: Int,
        out: MutableList<MissionPoint>,
        startNear: Xy?,
    ): Int {
        // Direção das linhas como vetor (x = leste, y = norte).
        val th = angleDeg * PI / 180.0
        val dir = Xy(sin(th), cos(th))
        val nrm = Xy(-dir.y, dir.x) // perpendicular

        // Coordenadas no sistema (u ao longo da linha, v perpendicular).
        val uv = poly.map { Xy(it.dot(dir), it.dot(nrm)) }
        val vMin = uv.minOf { it.y }
        val vMax = uv.maxOf { it.y }
        val span = vMax - vMin
        val nLines = max(1, ceil(span / lineSpacing).toInt() + 1)
        // Centraliza as linhas na faixa para cobrir as duas bordas por igual.
        val used = (nLines - 1) * lineSpacing
        val v0 = vMin - (used - span) / 2

        val lines = ArrayList<Pair<Xy, Xy>>() // em (u, v)
        for (k in 0 until nLines) {
            val v = v0 + k * lineSpacing
            val xs = intersections(uv, v.coerceIn(vMin + 1e-6, vMax - 1e-6))
            if (xs.size < 2) continue
            val uA = xs.first() - overshoot
            val uB = xs.last() + overshoot
            lines.add(Xy(uA, v) to Xy(uB, v))
        }
        if (lines.isEmpty()) return startLineNo

        // Escolhe a ponta de partida mais próxima de onde a grade anterior terminou.
        var order: List<Pair<Xy, Xy>> = lines
        var flipFirst = false
        if (startNear != null) {
            val s = Xy(startNear.dot(dir), startNear.dot(nrm))
            val cands = listOf(
                Triple(false, false, lines.first().first),
                Triple(false, true, lines.first().second),
                Triple(true, false, lines.last().first),
                Triple(true, true, lines.last().second),
            )
            val best = cands.minBy { (it.third - s).length() }
            if (best.first) order = lines.reversed()
            flipFirst = best.second
        }

        var lineNo = startLineNo
        order.forEachIndexed { idx, seg ->
            lineNo++
            val forward = (idx % 2 == 0) != flipFirst
            val a = if (forward) seg.first else seg.second
            val b = if (forward) seg.second else seg.first
            val len = (b - a).length()
            val n = max(1, ceil(len / photoSpacing).toInt())
            for (i in 0..n) {
                val t = i.toDouble() / n
                val q = a + (b - a) * t
                val world = dir * q.x + nrm * q.y
                out.add(MissionPoint(frame.toLatLon(world), lineNo, shoot = true))
            }
        }
        return lineNo
    }

    /** Pontos (u) onde a reta v = const corta o contorno, em ordem crescente. */
    private fun intersections(uv: List<Xy>, v: Double): List<Double> {
        val xs = ArrayList<Double>()
        for (i in uv.indices) {
            val a = uv[i]
            val b = uv[(i + 1) % uv.size]
            if ((a.y <= v && b.y > v) || (b.y <= v && a.y > v)) {
                val t = (v - a.y) / (b.y - a.y)
                xs.add(a.x + t * (b.x - a.x))
            }
        }
        xs.sort()
        return xs
    }

    /**
     * Voo de teste curto, sem fotos: anda [distanceM] para o norte na altura atual, a 2 m/s,
     * volta ao ponto de partida e devolve o controle. Serve para conferir, com o drone perto e
     * baixo, se ele anda para o lado certo antes de confiar numa missão inteira.
     */
    fun directionTest(here: LatLon, altitudeM: Double, distanceM: Double = 15.0): MissionPlan {
        val frame = LocalFrame(here)
        val north = frame.toLatLon(Xy(0.0, distanceM))
        val params = PlanParams(altitudeM = altitudeM, speedMps = 2.0, stopForPhoto = true)
        val cam = params.camera
        return MissionPlan(
            params = params,
            points = listOf(MissionPoint(north, 1, shoot = false), MissionPoint(here, 1, shoot = false)),
            lineCount = 1,
            lineSpacingM = 0.0,
            photoSpacingM = 0.0,
            footprintWidthM = altitudeM * cam.widthPerAltitude,
            footprintHeightM = altitudeM * cam.heightPerAltitude,
            gsdCmPerPx = altitudeM * cam.widthPerAltitude / cam.imageWidthPx * 100,
            pathLengthM = 2 * distanceM,
            effectiveSpeedMps = 2.0,
            estimatedFlightTimeS = 2 * distanceM / 2.0 + 20,
            areaM2 = 0.0,
            lineAngleDeg = 0.0,
            endWithReturnHome = false,
            name = "Teste de direção",
        )
    }

    /**
     * Voo de reconhecimento: sobe na vertical no ponto de decolagem até uma altura alta
     * ([altitudeM], até 120 m), percorre o contorno da área tirando uma foto a cada
     * [spacingM] metros e termina sobre o centro da área, antes de voltar para casa.
     * Serve para ver o local de cima e decidir a altura do levantamento.
     */
    fun recon(
        polygon: List<LatLon>,
        altitudeM: Double,
        spacingM: Double = 30.0,
        speedMps: Double = 6.0,
        camera: CameraModel = CameraModel.MP48,
    ): MissionPlan {
        if (polygon.size < 3) throw PlanException("Marque pelo menos 3 pontos na área.")
        if (altitudeM < MIN_ALTITUDE_M || altitudeM > MAX_ALTITUDE_M) {
            throw PlanException("A altura precisa ficar entre ${MIN_ALTITUDE_M.toInt()} e ${MAX_ALTITUDE_M.toInt()} m.")
        }
        val origin = LatLon(polygon.map { it.lat }.average(), polygon.map { it.lon }.average())
        val frame = LocalFrame(origin)
        val poly = polygon.map { frame.toXy(it) }
        val c = Xy(poly.map { it.x }.average(), poly.map { it.y }.average())
        val pts = ArrayList<MissionPoint>()
        for (i in poly.indices) {
            val a = poly[i]
            val b = poly[(i + 1) % poly.size]
            // Foto inclinada no canto, olhando para o centro da área: mostra a altura de torres,
            // postes e árvores, que de cima, reto para baixo, aparecem quase como um ponto.
            val toC = c - a
            val d = toC.length()
            if (d > 1.0) {
                val near = a + toC * (min(OBLIQUE_OFFSET_M, d / 2) / d)
                val yaw = Math.toDegrees(kotlin.math.atan2(toC.x, toC.y))
                pts.add(MissionPoint(frame.toLatLon(near), i + 1, shoot = true, gimbalPitchDeg = OBLIQUE_PITCH_DEG, faceYawDeg = yaw))
            }
            val n = max(1, ceil((b - a).length() / spacingM).toInt())
            for (k in 0 until n) {
                pts.add(MissionPoint(frame.toLatLon(a + (b - a) * (k.toDouble() / n)), i + 1, shoot = true))
            }
        }
        pts.add(MissionPoint(frame.toLatLon(poly[0]), poly.size, shoot = true))
        pts.add(MissionPoint(frame.toLatLon(c), poly.size, shoot = true))
        if (pts.size > MAX_POINTS) throw PlanException("Área grande demais para o reconhecimento.")

        var length = 0.0
        for (i in 1 until pts.size) length += Geo.distanceM(pts[i - 1].pos, pts[i].pos)
        val params = PlanParams(altitudeM = altitudeM, speedMps = speedMps, stopForPhoto = true, camera = camera)
        val cam = params.camera
        // + uns 6 s por foto inclinada para girar o drone e a câmera.
        val time = length / speedMps + pts.size * (if (camera.highRes) 6.0 else 4.0) + poly.size * 14.0 + 2 * altitudeM / 3.0
        return MissionPlan(
            params = params,
            points = pts,
            lineCount = poly.size,
            lineSpacingM = 0.0,
            photoSpacingM = spacingM,
            footprintWidthM = altitudeM * cam.widthPerAltitude,
            footprintHeightM = altitudeM * cam.heightPerAltitude,
            gsdCmPerPx = altitudeM * cam.widthPerAltitude / cam.imageWidthPx * 100,
            pathLengthM = length,
            effectiveSpeedMps = speedMps,
            estimatedFlightTimeS = time,
            areaM2 = Geo.areaM2(poly),
            lineAngleDeg = 0.0,
            endWithReturnHome = true,
            name = RECON_NAME,
        )
    }

    const val RECON_NAME = "Reconhecimento"
    const val OBLIQUE_PITCH_DEG = -45.0
    const val OBLIQUE_OFFSET_M = 4.0

    /** Formata segundos como "12 min 30 s". */
    fun formatDuration(s: Double): String {
        val total = s.toInt()
        val m = total / 60
        val r = total % 60
        return if (m > 0) "$m min ${r} s" else "$r s"
    }
}
