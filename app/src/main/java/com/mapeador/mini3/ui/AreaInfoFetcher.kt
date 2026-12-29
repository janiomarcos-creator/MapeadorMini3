package com.mapeador.mini3.ui

import com.mapeador.mini3.core.LatLon
import com.mapeador.mini3.core.SafeHeight
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * Busca, na internet e de graça (sem chave e sem cadastro), o que há em volta da área:
 * - obstáculos no OpenStreetMap, pela API Overpass (overpass-api.de);
 * - altitude do terreno pelo modelo SRTM de 30 m, pela API pública do OpenTopoData.
 *
 * Roda em segundo plano (chamar fora da linha da tela). Precisa de internet no celular.
 */
object AreaInfoFetcher {

    private const val OVERPASS = "https://overpass-api.de/api/interpreter"
    private const val TOPO = "https://api.opentopodata.org/v1/srtm30m"
    private const val UA = "MapeadorMini3/1.1 (Android; app de mapeamento com drone)"
    private const val BUFFER_M = 40.0
    private const val MAX_TOPO_POINTS = 100

    /**
     * @param takeoff ponto de decolagem, se o app já souber (home ou posição do drone)
     */
    fun fetch(area: List<LatLon>, takeoff: LatLon?): SafeHeight.Result {
        val obstacles = runCatching { fetchObstacles(area) }
        val obsList = obstacles.getOrDefault(emptyList())

        // Relevo: decolagem, cantos da área, centro e os objetos mais altos.
        val center = LatLon(area.map { it.lat }.average(), area.map { it.lon }.average())
        val areaPts = area + center
        val tallFirst = obsList.sortedByDescending { it.heightM }
        val room = MAX_TOPO_POINTS - areaPts.size - (if (takeoff != null) 1 else 0)
        val obsForTopo = tallFirst.take(room.coerceAtLeast(0))
        val query = (listOfNotNull(takeoff) + areaPts + obsForTopo.map { it.pos })
        val elev = runCatching { fetchElevations(query) }.getOrNull()

        var takeoffGround: Double? = null
        val areaGround = ArrayList<Double>()
        var withGround = obsList
        var takeoffNote: String
        if (elev != null && elev.size == query.size) {
            var i = 0
            if (takeoff != null) takeoffGround = elev[i++]
            for (k in areaPts.indices) elev[i++]?.let { areaGround += it }
            val obsGround = HashMap<SafeHeight.Obstacle, Double?>()
            for (o in obsForTopo) obsGround[o] = elev[i++]
            withGround = obsList.map { o -> o.copy(groundM = obsGround[o]) }
            if (takeoffGround == null && areaGround.isNotEmpty()) {
                // Sem saber de onde vai decolar: conta a partir do ponto mais baixo (mais seguro).
                takeoffGround = areaGround.min()
                takeoffNote = "Ainda não sei de onde o drone vai decolar: considerei a decolagem no ponto mais baixo da área. " +
                    "Com o drone ligado no local, peça a sugestão de novo."
            } else {
                takeoffNote = "Conta feita a partir do ponto de decolagem do drone."
            }
        } else {
            takeoffNote = if (takeoff != null) "Conta feita a partir do ponto de decolagem do drone." else
                "Ainda não sei de onde o drone vai decolar."
        }

        val result = SafeHeight.suggest(withGround, takeoffGround, areaGround, takeoffNote)
        if (obstacles.isFailure) {
            return result.copy(
                notes = listOf("Não consegui consultar o mapa de prédios e torres (${obstacles.exceptionOrNull()?.message}). Confira a internet.") + result.notes,
            )
        }
        return result
    }

    fun fetchObstacles(area: List<LatLon>): List<SafeHeight.Obstacle> {
        val b = SafeHeight.bbox(area, BUFFER_M)
        val bb = String.format(Locale.US, "%.6f,%.6f,%.6f,%.6f", b[0], b[1], b[2], b[3])
        val q = """
            [out:json][timeout:25];
            (
              way["building"]($bb);
              relation["building"]($bb);
              way["building:part"]($bb);
              node["man_made"~"^(tower|mast|communications_tower|lighthouse|chimney|water_tower|silo|storage_tank)$"]($bb);
              way["man_made"~"^(tower|mast|communications_tower|lighthouse|chimney|water_tower|silo|storage_tank)$"]($bb);
              node["power"~"^(tower|pole)$"]($bb);
              way["power"~"^(line|minor_line)$"]($bb);
              node["natural"="tree"]($bb);
              way["natural"="tree_row"]($bb);
            );
            out tags center;
        """.trimIndent()
        val body = "data=" + URLEncoder.encode(q, "UTF-8")
        val json = JSONObject(http(OVERPASS, body))
        val arr = json.optJSONArray("elements") ?: return emptyList()
        val out = ArrayList<SafeHeight.Obstacle>()
        for (i in 0 until arr.length()) {
            val e = arr.getJSONObject(i)
            val tagsObj = e.optJSONObject("tags") ?: continue
            val tags = HashMap<String, String>()
            tagsObj.keys().forEach { k -> tags[k] = tagsObj.optString(k) }
            val c = e.optJSONObject("center")
            val lat = if (c != null) c.optDouble("lat") else e.optDouble("lat")
            val lon = if (c != null) c.optDouble("lon") else e.optDouble("lon")
            if (lat.isNaN() || lon.isNaN()) continue
            SafeHeight.fromTags(tags, LatLon(lat, lon))?.let { out += it }
        }
        return out
    }

    /** Altitude do terreno (m acima do mar) em cada ponto; null onde não houver dado. */
    fun fetchElevations(points: List<LatLon>): List<Double?> {
        if (points.isEmpty()) return emptyList()
        val locs = points.joinToString("|") { String.format(Locale.US, "%.6f,%.6f", it.lat, it.lon) }
        val json = JSONObject(http("$TOPO?locations=" + URLEncoder.encode(locs, "UTF-8"), null))
        val arr = json.optJSONArray("results") ?: return points.map { null }
        return (0 until arr.length()).map { i ->
            val v = arr.getJSONObject(i).opt("elevation")
            (v as? Number)?.toDouble()
        }
    }

    private fun http(url: String, postBody: String?): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 20_000
            conn.readTimeout = 40_000
            conn.setRequestProperty("User-Agent", UA)
            if (postBody != null) {
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                conn.outputStream.use { it.write(postBody.toByteArray()) }
            }
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("o servidor respondeu $code")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
