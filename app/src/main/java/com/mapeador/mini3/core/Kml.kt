package com.mapeador.mini3.core

/**
 * Lê o contorno de uma área de um arquivo KML (por exemplo, um polígono desenhado no
 * Google Earth e salvo como .kml). Aceita, nesta ordem de preferência:
 * 1. o primeiro polígono (contorno externo);
 * 2. o primeiro caminho (LineString) ou anel (LinearRing);
 * 3. três ou mais marcadores (Point), na ordem do arquivo.
 *
 * No KML as coordenadas vêm como "longitude,latitude[,altitude]", separadas por espaços.
 */
object Kml {

    class KmlResult(val points: List<LatLon>, val source: String, val name: String?)

    private val opts = setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
    private const val NS = "(?:[A-Za-z0-9_]+:)?"

    private fun block(tag: String) = Regex("<$NS$tag\\b[^>]*>(.*?)</$NS$tag\\s*>", opts)

    private val coordsRe = block("coordinates")
    private val nameRe = block("name")

    fun parse(text: String): KmlResult {
        val doc = text.replace(Regex("<!--.*?-->", opts), "")

        block("Polygon").find(doc)?.let { poly ->
            val inner = poly.groupValues[1]
            val outer = block("outerBoundaryIs").find(inner)?.groupValues?.get(1) ?: inner
            val pts = coordsRe.find(outer)?.let { parseCoords(it.groupValues[1]) }.orEmpty()
            if (pts.size >= 3) return KmlResult(cleanRing(pts), "polígono", placemarkName(doc, poly.range.first))
        }
        for (tag in listOf("LinearRing", "LineString")) {
            block(tag).find(doc)?.let { m ->
                val pts = coordsRe.find(m.groupValues[1])?.let { parseCoords(it.groupValues[1]) }.orEmpty()
                if (pts.size >= 3) return KmlResult(cleanRing(pts), "caminho", placemarkName(doc, m.range.first))
            }
        }
        val marks = block("Point").findAll(doc).mapNotNull { m ->
            coordsRe.find(m.groupValues[1])?.let { parseCoords(it.groupValues[1]).firstOrNull() }
        }.toList()
        if (marks.size >= 3) return KmlResult(cleanRing(marks), "marcadores", null)

        throw PlanException(
            "O arquivo não tem um polígono, caminho ou pelo menos 3 marcadores. " +
                "No Google Earth, use \"Adicionar polígono\" ou \"Desenhar linha ou forma\" e salve como KML.",
        )
    }

    /** "lon,lat,alt lon,lat,alt ..." → lista de pontos. Ignora trechos que não entender. */
    fun parseCoords(s: String): List<LatLon> =
        s.trim().split(Regex("\\s+")).mapNotNull { tuple ->
            val p = tuple.split(",")
            if (p.size < 2) return@mapNotNull null
            val lon = p[0].trim().toDoubleOrNull() ?: return@mapNotNull null
            val lat = p[1].trim().toDoubleOrNull() ?: return@mapNotNull null
            LatLon(lat, lon).takeIf { it.isValid() }
        }

    /** Tira o último ponto quando ele repete o primeiro (o KML fecha o anel) e pontos repetidos. */
    fun cleanRing(pts: List<LatLon>): List<LatLon> {
        val out = ArrayList<LatLon>()
        for (p in pts) {
            if (out.isNotEmpty() && Geo.distanceM(out.last(), p) < 0.05) continue
            out.add(p)
        }
        if (out.size > 3 && Geo.distanceM(out.first(), out.last()) < 0.5) out.removeAt(out.size - 1)
        return out
    }

    /** Nome do Placemark que contém a forma, se houver. */
    private fun placemarkName(doc: String, at: Int): String? {
        val start = doc.lastIndexOf("<Placemark", at, ignoreCase = true).takeIf { it >= 0 } ?: return null
        return nameRe.find(doc.substring(start, at))?.groupValues?.get(1)
            ?.replace(Regex("<!\\[CDATA\\[|]]>"), "")?.trim()?.takeIf { it.isNotEmpty() }
    }
}
