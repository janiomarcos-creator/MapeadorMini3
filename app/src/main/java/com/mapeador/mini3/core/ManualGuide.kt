package com.mapeador.mini3.core

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Guia para voar a grade à mão pelo DJI Fly, com a foto por intervalo do próprio drone.
 * Usa o mesmo plano do app: as mesmas linhas, a mesma altura e o mesmo espaçamento entre fotos.
 */
data class GuideLine(
    val number: Int,
    val start: LatLon,
    val end: LatLon,
    val bearingDeg: Double,
    val lengthM: Double,
    val timeS: Double,
    /** Do ponto de decolagem (início da linha 1) até o início desta linha. */
    val fromTakeoffM: Double,
    val fromTakeoffBearingDeg: Double,
    /** Do fim da linha anterior até o início desta (0 na linha 1). */
    val shiftM: Double = 0.0,
    val shiftBearingDeg: Double = 0.0,
)

data class ManualGuide(
    val altitudeM: Double,
    val intervalS: Int,
    val speedMps: Double,
    val photoSpacingM: Double,
    val lineSpacingM: Double,
    val lines: List<GuideLine>,
    val expectedPhotos: Int,
    val flightTimeS: Double,
    val batteries: Int,
    val resolution: String,
    val frontOverlapPct: Int,
)

object ManualGuideBuilder {
    /** Intervalos da foto por intervalo (Timed Shot) do DJI Fly. */
    val INTERVALS_S = listOf(2, 3, 5, 7, 10, 15, 20, 30, 60)

    /** Mais rápido que isso fica difícil manter a linha reta à mão e as fotos borram. */
    const val MAX_MANUAL_SPEED = 5.0

    fun build(plan: MissionPlan): ManualGuide {
        val cam = plan.params.camera
        val minInterval = if (cam.highRes) 5.0 else cam.minShotIntervalS
        val spacing = plan.photoSpacingM
        val options = INTERVALS_S.filter { it >= minInterval }
        // Menor intervalo cuja velocidade não passa do limite para voo à mão.
        val interval = options.firstOrNull { spacing / it <= MAX_MANUAL_SPEED } ?: options.first()
        // Arredonda a velocidade para baixo de 0,5 em 0,5: as fotos ficam um pouco mais juntas, nunca mais longe.
        val speed = (floor(spacing / interval * 2.0) / 2.0).coerceIn(0.5, MAX_MANUAL_SPEED)
        val realSpacing = speed * interval
        val front = ((1.0 - realSpacing / plan.footprintHeightM) * 100.0).roundToInt()

        val byLine = plan.points.groupBy { it.line }.toSortedMap()
        val takeoff = byLine.values.firstOrNull()?.firstOrNull()?.pos
            ?: throw PlanException("O plano não tem linhas.")
        val lines = byLine.entries.mapIndexed { i, (_, pts) ->
            val s = pts.first().pos
            val e = pts.last().pos
            val len = Geo.distanceM(s, e)
            GuideLine(
                number = i + 1,
                start = s,
                end = e,
                bearingDeg = compass(Geo.bearingDeg(s, e)),
                lengthM = len,
                timeS = len / speed,
                fromTakeoffM = Geo.distanceM(takeoff, s),
                fromTakeoffBearingDeg = compass(Geo.bearingDeg(takeoff, s)),
            )
        }
            .let { ls ->
                ls.mapIndexed { i, l ->
                    if (i == 0) l else l.copy(
                        shiftM = Geo.distanceM(ls[i - 1].end, l.start),
                        shiftBearingDeg = compass(Geo.bearingDeg(ls[i - 1].end, l.start)),
                    )
                }
            }
        var travel = lines.sumOf { it.lengthM }
        for (i in 1 until lines.size) travel += Geo.distanceM(lines[i - 1].end, lines[i].start)
        val photos = ceil(lines.sumOf { it.lengthM } / realSpacing).toInt() + lines.size
        // Deslocamento + 15 s por curva (à mão é mais lento) + subida e descida.
        val time = travel / speed + lines.size * 15.0 + 2 * plan.params.altitudeM / 3.0
        return ManualGuide(
            altitudeM = plan.params.altitudeM,
            intervalS = interval,
            speedMps = speed,
            photoSpacingM = realSpacing,
            lineSpacingM = plan.lineSpacingM,
            lines = lines,
            expectedPhotos = photos,
            flightTimeS = time,
            batteries = VirtualFlight.batteriesFor(time),
            resolution = if (cam.highRes) "48 MP" else "12 MP",
            frontOverlapPct = front,
        )
    }

    /** Rumo de bússola, 0 a 360. */
    fun compass(deg: Double): Double = ((deg % 360.0) + 360.0) % 360.0

    fun cardinal(deg: Double): String {
        val names = listOf("norte", "nordeste", "leste", "sudeste", "sul", "sudoeste", "oeste", "noroeste")
        return names[((compass(deg) + 22.5) / 45.0).toInt() % 8]
    }

    fun text(g: ManualGuide): String = buildString {
        fun m(v: Double) = "${v.roundToInt()} m"
        fun d(v: Double) = "${compass(v).roundToInt()}° (${cardinal(v)})"
        val sp = if (g.speedMps % 1.0 == 0.0) "${g.speedMps.toInt()}" else "${g.speedMps}".replace('.', ',')
        appendLine("AJUSTES NO DJI FLY")
        appendLine("• Altura: ${g.altitudeM.roundToInt()} m (o H na tela do DJI Fly)")
        appendLine("• Câmera: Foto > Por intervalo (Timed Shot), a cada ${g.intervalS} s, ${g.resolution}")
        appendLine("• Câmera apontada para baixo: -90° (segure a rodinha do controle até o fim)")
        appendLine("• Velocidade: $sp m/s (o H.S. na tela). Use o modo Cine para ficar mais fácil de manter")
        appendLine("• Nariz do drone sempre no sentido da linha")
        appendLine("• Fotos a cada ${m(g.photoSpacingM)}, sobreposição frontal de ${g.frontOverlapPct}%")
        appendLine("• Linhas a cada ${m(g.lineSpacingM)} uma da outra")
        appendLine()
        appendLine("RESUMO")
        appendLine("• ${g.lines.size} linhas, cerca de ${g.expectedPhotos} fotos")
        appendLine("• Cerca de ${GridPlanner.formatDuration(g.flightTimeS)} de voo, ${g.batteries} bateria(s)")
        appendLine("• Decole no início da linha 1, que aparece no mapa do Mapeador")
        appendLine()
        appendLine("COMO VOAR")
        appendLine("1. Decole, suba até ${g.altitudeM.roundToInt()} m e aponte a câmera para baixo.")
        appendLine("2. No começo de cada linha, ligue a foto por intervalo e empurre só o manche para frente, em linha reta.")
        appendLine("3. No fim da linha, pare as fotos, vá até o começo da próxima e repita.")
        appendLine("4. Se a bateria baixar, volte, troque e recomece da linha em que parou.")
        appendLine()
        appendLine("LINHAS")
        for (l in g.lines) {
            val ini = if (l.number == 1) "comece no ponto de decolagem"
            else "desloque ${m(l.shiftM)} para ${cardinal(l.shiftBearingDeg)} (a ${m(l.fromTakeoffM)} da decolagem, rumo ${compass(l.fromTakeoffBearingDeg).roundToInt()}°)"
            appendLine("Linha ${l.number}: $ini; voe ${m(l.lengthM)} rumo ${d(l.bearingDeg)}, cerca de ${l.timeS.roundToInt()} s.")
        }
    }
}
