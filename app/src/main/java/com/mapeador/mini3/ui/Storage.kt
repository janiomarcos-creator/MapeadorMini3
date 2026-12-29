package com.mapeador.mini3.ui

import android.content.Context
import com.mapeador.mini3.core.CameraModel
import com.mapeador.mini3.core.LatLon
import com.mapeador.mini3.core.PlanParams
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Guarda a área, os ajustes e o ponto de retomada entre um uso e outro do app. */
class Storage(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("mapeador", Context.MODE_PRIVATE)

    fun savePolygon(points: List<LatLon>) {
        prefs.edit().putString("polygon", points.joinToString(";") { "${it.lat},${it.lon}" }).apply()
    }

    fun loadPolygon(): List<LatLon> {
        val s = prefs.getString("polygon", null) ?: return emptyList()
        return s.split(";").mapNotNull { parseLatLon(it) }
    }

    fun saveParams(p: PlanParams) {
        prefs.edit()
            .putFloat("alt", p.altitudeM.toFloat())
            .putFloat("front", p.frontOverlap.toFloat())
            .putFloat("side", p.sideOverlap.toFloat())
            .putFloat("speed", p.speedMps.toFloat())
            .putString("angle", p.lineAngleDeg?.toString() ?: "")
            .putBoolean("cross", p.crossGrid)
            .putBoolean("stop", p.stopForPhoto)
            .putBoolean("hires", p.camera.highRes)
            .apply()
    }

    fun loadParams(): PlanParams {
        val d = PlanParams()
        return d.copy(
            altitudeM = prefs.getFloat("alt", d.altitudeM.toFloat()).toDouble(),
            frontOverlap = prefs.getFloat("front", d.frontOverlap.toFloat()).toDouble(),
            sideOverlap = prefs.getFloat("side", d.sideOverlap.toFloat()).toDouble(),
            speedMps = prefs.getFloat("speed", d.speedMps.toFloat()).toDouble(),
            lineAngleDeg = prefs.getString("angle", "")?.toDoubleOrNull(),
            crossGrid = prefs.getBoolean("cross", d.crossGrid),
            stopForPhoto = prefs.getBoolean("stop", d.stopForPhoto),
            camera = CameraModel.of(prefs.getBoolean("hires", false)),
        )
    }

    /** Ponto de retomada e uma "assinatura" do plano, para não retomar um plano diferente. */
    fun saveResume(index: Int, planKey: String) {
        prefs.edit().putInt("resume", index).putString("resumeKey", planKey).apply()
    }

    fun loadResume(planKey: String): Int {
        if (prefs.getString("resumeKey", null) != planKey) return 0
        return prefs.getInt("resume", 0)
    }

    /** Satélite é o padrão: ajuda a ver o telhado e marcar os cantos do galpão. */
    /** Janela com o vídeo ao vivo da câmera, ligada por padrão. */
    fun showVideo(): Boolean = prefs.getBoolean("video", true)

    fun setShowVideo(on: Boolean) {
        prefs.edit().putBoolean("video", on).apply()
    }

    fun useSatellite(): Boolean = prefs.getBoolean("satellite", true)

    fun setSatellite(on: Boolean) {
        prefs.edit().putBoolean("satellite", on).apply()
    }

    companion object {
        /** Aceita "-9.6498, -35.7089" ou "-9.6498 -35.7089". */
        fun parseLatLon(s: String): LatLon? {
            val parts = s.trim().split(Regex("[,;\\s]+")).filter { it.isNotBlank() }
            if (parts.size < 2) return null
            val lat = parts[0].toDoubleOrNull() ?: return null
            val lon = parts[1].toDoubleOrNull() ?: return null
            return LatLon(lat, lon).takeIf { it.isValid() }
        }
    }
}

/** Registro simples de cada voo em Android/data/com.mapeador.mini3/files/voos/. */
class FlightLog(ctx: Context) {
    private val dir = File(ctx.getExternalFilesDir(null), "voos").apply { mkdirs() }
    private var file: File? = null
    private val stamp = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US)
    private val time = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    fun newFlight() {
        file = File(dir, "voo_${stamp.format(Date())}.txt")
    }

    fun write(line: String) {
        val f = file ?: return
        runCatching { f.appendText("${time.format(Date())} $line\n") }
    }
}
