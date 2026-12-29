package com.mapeador.mini3.ui

import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.util.MapTileIndex

/**
 * Imagem de satélite da Esri (World Imagery), sem chave.
 * A Esri exige mostrar a fonte na tela; o texto abaixo aparece no canto do mapa.
 * As imagens já vistas ficam guardadas no celular e servem sem internet no campo.
 */
object SatelliteTiles : OnlineTileSourceBase(
    "EsriWorldImagery",
    1,
    19,
    256,
    "",
    arrayOf("https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/"),
    "Imagens: Esri, Maxar, Earthstar Geographics e comunidade GIS",
) {
    // A Esri usa a ordem zoom/linha/coluna (z/y/x).
    override fun getTileURLString(pMapTileIndex: Long): String =
        baseUrl + MapTileIndex.getZoom(pMapTileIndex) + "/" +
            MapTileIndex.getY(pMapTileIndex) + "/" + MapTileIndex.getX(pMapTileIndex)
}
