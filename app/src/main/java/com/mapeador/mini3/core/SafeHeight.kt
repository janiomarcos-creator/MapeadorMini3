package com.mapeador.mini3.core

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Sugestão de altura segura para o voo, a partir de dados gratuitos:
 * - obstáculos do OpenStreetMap (prédios, torres, postes, árvores, linhas de energia);
 * - relevo do terreno (modelo SRTM de 30 m).
 *
 * É uma SUGESTÃO para conferir no local: o mapa pode não ter todos os prédios e árvores, e o
 * DJI Mini 3 não tem sensores de obstáculo. A altura do app é medida a partir do ponto de
 * decolagem, então o relevo entra na conta.
 */
object SafeHeight {

    enum class Kind(val label: String, val defaultHeightM: Double) {
        BUILDING("prédio ou galpão", 9.0),
        TOWER("torre ou mastro", 40.0),
        CHIMNEY("chaminé ou caixa d'água", 25.0),
        POWER_TOWER("torre de energia", 30.0),
        POWER_POLE("poste", 10.0),
        POWER_LINE("linha de energia", 25.0),
        TREE("árvore", 20.0),
    }

    data class Obstacle(
        val kind: Kind,
        val pos: LatLon,
        /** Altura do objeto acima do chão dele (m). */
        val heightM: Double,
        /** false = o mapa não diz a altura; usamos um valor típico. */
        val known: Boolean,
        val name: String? = null,
        /** Chão no lugar do objeto, em metros acima do mar (null = sem dado). */
        val groundM: Double? = null,
    ) {
        /** Topo do objeto em relação ao ponto de decolagem. */
        fun topAboveTakeoff(takeoffGroundM: Double?): Double {
            val g = if (groundM != null && takeoffGroundM != null) groundM - takeoffGroundM else 0.0
            return heightM + g
        }
    }

    data class Result(
        /** Altura sugerida acima do ponto de decolagem (m), já arredondada. */
        val suggestedM: Int,
        val tallest: Obstacle?,
        val tallestTopM: Double,
        val obstacleCount: Int,
        val knownCount: Int,
        /** Quanto o terreno da área sobe (+) ou desce (-) em relação à decolagem (m). */
        val terrainRiseM: Double?,
        val terrainDropM: Double?,
        /** Altura sobre o ponto mais baixo do terreno ao voar na sugestão (m). */
        val maxAboveGroundM: Double?,
        val exceedsLimit: Boolean,
        val notes: List<String>,
    )

    const val MARGIN_MIN_M = 10.0
    const val MARGIN_FRACTION = 0.2
    const val FLOOR_M = 30.0
    const val LIMIT_M = 120.0

    /**
     * Converte o valor de "height" do OpenStreetMap em metros.
     * Aceita "12", "12.5", "12,5", "12 m", "40'" (pés) e "12 ft".
     */
    fun parseHeight(raw: String?): Double? {
        if (raw.isNullOrBlank()) return null
        val s = raw.trim().lowercase().replace(',', '.')
        val num = Regex("^[0-9]+(\\.[0-9]+)?").find(s)?.value?.toDoubleOrNull() ?: return null
        val rest = s.substring(Regex("^[0-9]+(\\.[0-9]+)?").find(s)!!.value.length).trim()
        val m = if (rest.startsWith("ft") || rest.startsWith("'")) num * 0.3048 else num
        return m.takeIf { it in 0.5..700.0 }
    }

    /**
     * Altura de um objeto do OpenStreetMap pelas etiquetas dele.
     * Devolve null quando o objeto não interessa (não é obstáculo).
     */
    fun fromTags(tags: Map<String, String>, pos: LatLon): Obstacle? {
        val kind = when {
            tags["power"] == "tower" -> Kind.POWER_TOWER
            tags["power"] == "pole" -> Kind.POWER_POLE
            tags["power"] == "line" || tags["power"] == "minor_line" -> Kind.POWER_LINE
            tags["man_made"] in setOf("tower", "mast", "communications_tower", "lighthouse") -> Kind.TOWER
            tags["man_made"] in setOf("chimney", "water_tower", "silo", "storage_tank") -> Kind.CHIMNEY
            tags["natural"] == "tree" || tags["natural"] == "tree_row" -> Kind.TREE
            tags.containsKey("building") || tags.containsKey("building:part") -> Kind.BUILDING
            else -> return null
        }
        val name = tags["name"]
        parseHeight(tags["height"])?.let { return Obstacle(kind, pos, it, true, name) }
        parseHeight(tags["est_height"])?.let { return Obstacle(kind, pos, it, true, name) }
        tags["building:levels"]?.replace(',', '.')?.toDoubleOrNull()?.let { lv ->
            val roof = tags["roof:levels"]?.toDoubleOrNull() ?: 0.0
            if (lv in 0.5..200.0) return Obstacle(kind, pos, (lv + roof) * 3.0 + 1.5, true, name)
        }
        return Obstacle(kind, pos, kind.defaultHeightM, false, name)
    }

    /**
     * Calcula a sugestão.
     * @param takeoffGroundM chão do ponto de decolagem (m acima do mar), se conhecido
     * @param areaGroundM chão medido em vários pontos da área
     */
    fun suggest(
        obstacles: List<Obstacle>,
        takeoffGroundM: Double?,
        areaGroundM: List<Double>,
        takeoffNote: String,
    ): Result {
        val notes = ArrayList<String>()
        notes += takeoffNote

        var tallest: Obstacle? = null
        var tallestTop = 0.0
        for (o in obstacles) {
            val top = o.topAboveTakeoff(takeoffGroundM)
            if (tallest == null || top > tallestTop) {
                tallest = o
                tallestTop = top
            }
        }
        val rise = if (takeoffGroundM != null && areaGroundM.isNotEmpty()) areaGroundM.max() - takeoffGroundM else null
        val drop = if (takeoffGroundM != null && areaGroundM.isNotEmpty()) takeoffGroundM - areaGroundM.min() else null

        // O que precisa ser vencido: o objeto mais alto ou o próprio terreno, o que for maior.
        val needed = max(tallestTop, rise ?: 0.0)
        val margin = max(MARGIN_MIN_M, needed * MARGIN_FRACTION)
        var suggested = max(FLOOR_M, needed + margin)
        suggested = ceil(suggested / 5.0) * 5.0
        val exceeds = suggested > LIMIT_M
        if (exceeds) {
            notes += "Para passar com folga sobre o obstáculo mais alto seria preciso mais de ${LIMIT_M.toInt()} m, " +
                "que é o limite. Deixe esse trecho fora da área ou decole de um ponto mais alto."
        }
        suggested = min(suggested, LIMIT_M)

        val aboveGround = if (drop != null) suggested + max(0.0, drop) else null
        if (aboveGround != null && aboveGround > LIMIT_M) {
            notes += "O terreno da área fica até ${drop!!.toInt()} m abaixo da decolagem: voando a ${suggested.toInt()} m, " +
                "o drone passaria de ${LIMIT_M.toInt()} m sobre o chão nesse ponto."
        }

        val known = obstacles.count { it.known }
        if (obstacles.isEmpty()) {
            notes += "O mapa não mostra prédios, torres ou árvores nesta área. Isso não quer dizer que não existam: confira no local."
        } else if (known < obstacles.size) {
            notes += "${obstacles.size - known} de ${obstacles.size} objetos não têm altura no mapa; " +
                "usei valores típicos (prédio 9 m, árvore 20 m, poste 10 m, torre 40 m)."
        }
        if (takeoffGroundM == null) notes += "Não consegui o relevo do terreno; a conta considera o chão plano."
        notes += "Árvores e coqueiros quase nunca estão no mapa. O Mini 3 não desvia de obstáculos: olhe a área antes de voar."

        return Result(
            suggestedM = suggested.toInt(),
            tallest = tallest,
            tallestTopM = tallestTop,
            obstacleCount = obstacles.size,
            knownCount = known,
            terrainRiseM = rise,
            terrainDropM = drop,
            maxAboveGroundM = aboveGround,
            exceedsLimit = exceeds,
            notes = notes,
        )
    }

    /** Retângulo (sul, oeste, norte, leste) em volta da área, com [bufferM] de folga. */
    fun bbox(points: List<LatLon>, bufferM: Double): DoubleArray {
        val dLat = bufferM / 111_320.0
        val midLat = points.map { it.lat }.average()
        val dLon = bufferM / (111_320.0 * kotlin.math.cos(Math.toRadians(midLat)).coerceAtLeast(0.01))
        return doubleArrayOf(
            points.minOf { it.lat } - dLat,
            points.minOf { it.lon } - dLon,
            points.maxOf { it.lat } + dLat,
            points.maxOf { it.lon } + dLon,
        )
    }
}
