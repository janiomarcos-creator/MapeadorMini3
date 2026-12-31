package com.mapeador.mini3.ui

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.BatteryManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.FragmentActivity
import com.mapeador.mini3.MapeadorApp
import com.mapeador.mini3.SdkState
import com.mapeador.mini3.core.CameraModel
import com.mapeador.mini3.core.DroneState
import com.mapeador.mini3.core.Footprint
import com.mapeador.mini3.core.Geo
import com.mapeador.mini3.core.GridPlanner
import com.mapeador.mini3.core.Kml
import com.mapeador.mini3.core.LatLon
import com.mapeador.mini3.core.LocalFrame
import com.mapeador.mini3.core.MissionCore
import com.mapeador.mini3.core.MissionPlan
import com.mapeador.mini3.core.PlanException
import com.mapeador.mini3.core.PlanParams
import com.mapeador.mini3.core.SafeHeight
import com.mapeador.mini3.core.VirtualFlight
import com.mapeador.mini3.drone.DroneLink
import com.mapeador.mini3.drone.MissionRunner
import dji.sdk.keyvalue.value.camera.CameraSDCardState
import dji.v5.manager.account.LoginState
import dji.v5.manager.account.UserAccountManager
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.GroundOverlay
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Overlay
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.Polyline
import java.util.Locale
import java.util.zip.ZipInputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Tela única do app: mapa à esquerda (com a faixa de status e os avisos por cima), painel à
 * direita e, embaixo, a barra fixa de emergência.
 * A interface é montada em código para o projeto ficar pequeno e fácil de conferir.
 */
class MainActivity : FragmentActivity(), MissionRunner.Listener {

    private lateinit var storage: Storage
    private lateinit var flightLog: FlightLog
    private lateinit var fx: AlertFx
    private val link = DroneLink()
    private lateinit var runner: MissionRunner
    private val grabber = FrameGrabber()
    private val ui = Handler(Looper.getMainLooper())

    private val polygon = ArrayList<LatLon>()
    private var plan: MissionPlan? = null
    private var tapToAdd = false
    private var lastSafe: SafeHeight.Result? = null

    // voo simulado (sem drone)
    private var vflight: VirtualFlight? = null
    private var simSpeed = 20
    private val simTrailPts = ArrayList<GeoPoint>()
    private var simTrailAtS = -10.0
    private var simPhotosSeen = 0

    // prévia do terreno (miniaturas das fotos no mapa)
    private val previews = ArrayList<Overlay>()
    private var grabberOn = false

    // mapa
    private lateinit var map: MapView
    private lateinit var areaOverlay: Polygon
    private lateinit var pathOverlay: Polyline
    private lateinit var simTrail: Polyline
    private lateinit var droneMarker: Marker
    private lateinit var homeMarker: Marker
    private lateinit var simMarker: Marker
    private var centeredOnce = false

    // faixa de status e avisos (por cima do mapa)
    private lateinit var chipBattery: TextView
    private lateinit var chipGps: TextView
    private lateinit var chipLink: TextView
    private lateinit var chipAlt: TextView
    private lateinit var chipPhone: TextView
    private lateinit var banner: TextView
    private var phoneBattery: Int? = null
    private var refreshCount = 0

    // painel
    private lateinit var statusText: TextView
    private lateinit var planText: TextView
    private lateinit var missionText: TextView
    private lateinit var gsdText: TextView
    private lateinit var resNote: TextView
    private lateinit var tapButton: Button
    private lateinit var altEdit: EditText
    private lateinit var frontEdit: EditText
    private lateinit var sideEdit: EditText
    private lateinit var speedEdit: EditText
    private lateinit var angleEdit: EditText
    private lateinit var stopCheck: CheckBox
    private lateinit var crossCheck: CheckBox
    private lateinit var resButton: Button
    private lateinit var startButton: Button
    private lateinit var resumeButton: Button
    private lateinit var simFlightButton: Button
    private lateinit var simSpeedButton: Button
    private lateinit var djiSimButton: Button
    private lateinit var testButton: Button
    private lateinit var loginButton: Button
    private lateinit var diagButton: Button
    private lateinit var layerButton: Button
    private var highRes = false

    // barra de emergência
    private lateinit var pauseButton: Button
    private lateinit var manualButton: Button
    private lateinit var homeButton: Button

    private val pickKml = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importArea(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (com.mapeador.mini3.CrashCatcher.safeMode) {
            // A última abertura morreu: mostra o motivo em vez de tentar de novo.
            startActivity(android.content.Intent(this, com.mapeador.mini3.CrashActivity::class.java))
            finish()
            return
        }
        // Se a tela ficar de pé por 8 s, a abertura deu certo.
        ui.postDelayed({ com.mapeador.mini3.CrashCatcher.startOk(this) }, 8_000)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Configuration.getInstance().load(this, getSharedPreferences("osmdroid", MODE_PRIVATE))
        Configuration.getInstance().userAgentValue = packageName

        storage = Storage(this)
        flightLog = FlightLog(this)
        fx = AlertFx(this)
        runner = MissionRunner(link, this) { flightLog.write(it) }

        setContentView(buildLayout())
        polygon.addAll(storage.loadPolygon())
        loadParamsIntoFields(storage.loadParams())
        refreshMapShapes()
        polygon.firstOrNull()?.let { map.controller.setCenter(GeoPoint(it.lat, it.lon)); centeredOnce = true }

        link.start()
        askPermissions()
        ui.post(refresher)
        handleViewIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleViewIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        if (::map.isInitialized) map.onResume()
    }

    override fun onPause() {
        super.onPause()
        if (::map.isInitialized) map.onPause()
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        if (!::runner.isInitialized) {
            super.onDestroy()
            return
        }
        runner.release()
        grabber.setActive(false)
        link.stop()
        fx.release()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (runner.isActive) {
            toast("A missão está em andamento. Use a barra de baixo.")
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    private fun askPermissions() {
        val perms = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (perms.any { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) {
            requestPermissions(perms, 1)
        }
    }

    // ------------------------------------------------------------------ layout

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private lateinit var video: LiveVideoView
    private lateinit var videoButton: Button
    private var videoLarge = false

    private fun smallVideoParams() = FrameLayout.LayoutParams(dp(224), dp(126), Gravity.BOTTOM or Gravity.START).apply {
        setMargins(dp(8), 0, 0, dp(8))
    }

    /** Vídeo grande ocupa a área do mapa; os avisos e a barra de emergência continuam por cima. */
    private fun setVideoLarge(large: Boolean) {
        videoLarge = large
        video.layoutParams = if (large) {
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        } else smallVideoParams()
        videoButton.bringToFront()
    }

    private fun toggleVideo() {
        val show = video.visibility != View.VISIBLE
        storage.setShowVideo(show)
        video.visibility = if (show) View.VISIBLE else View.GONE
        if (!show) setVideoLarge(false)
        videoButton.text = if (show) "Ocultar vídeo" else "Mostrar vídeo"
    }

    private fun buildLayout(): View {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val body = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        root.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // ---------- mapa ----------
        map = MapView(this).apply {
            setTileSource(if (storage.useSatellite()) SatelliteTiles else TileSourceFactory.MAPNIK)
            maxZoomLevel = 19.0
            setMultiTouchControls(true)
            controller.setZoom(18.0)
            controller.setCenter(GeoPoint(-9.6498, -35.7089)) // Maceió, até achar o drone
        }
        areaOverlay = Polygon(map).apply {
            fillPaint.color = Color.argb(50, 30, 120, 255)
            outlinePaint.color = Color.rgb(30, 120, 255)
            outlinePaint.strokeWidth = 4f
        }
        pathOverlay = Polyline(map).apply {
            outlinePaint.color = Color.rgb(255, 140, 0)
            outlinePaint.strokeWidth = 3f
        }
        simTrail = Polyline(map).apply {
            outlinePaint.color = Color.rgb(0, 230, 118)
            outlinePaint.strokeWidth = 5f
        }
        droneMarker = Marker(map).apply {
            title = "Drone"
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
        }
        homeMarker = Marker(map).apply {
            title = "Decolagem (home)"
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
        }
        simMarker = Marker(map).apply {
            title = "Drone virtual"
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
        }
        val events = MapEventsOverlay(object : MapEventsReceiver {
            override fun singleTapConfirmedHelper(p: GeoPoint): Boolean {
                if (!tapToAdd || runner.isActive) return false
                addVertex(LatLon(p.latitude, p.longitude))
                return true
            }

            override fun longPressHelper(p: GeoPoint): Boolean = false
        })
        map.overlays.add(events)
        map.overlays.add(CopyrightOverlay(this).apply { setTextSize(10); setTextColor(Color.WHITE) })
        // As miniaturas da prévia entram aqui (posição 2), por baixo da área e do caminho.
        map.overlays.add(areaOverlay)
        map.overlays.add(pathOverlay)
        map.overlays.add(simTrail)

        val mapFrame = FrameLayout(this)
        mapFrame.addView(map, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val overlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(6), dp(6), 0)
        }
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        chipBattery = chip()
        chipGps = chip()
        chipLink = chip()
        chipAlt = chip()
        chipPhone = chip()
        listOf(chipLink, chipBattery, chipGps, chipAlt, chipPhone).forEach {
            chips.addView(it, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4) })
        }
        overlay.addView(chips)
        banner = TextView(this).apply {
            visibility = View.GONE
            textSize = 16f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setOnClickListener { visibility = View.GONE }
        }
        overlay.addView(banner, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6)
            marginEnd = dp(4)
        })
        // Vídeo ao vivo no canto de baixo do mapa. Toque nele para aumentar ou diminuir.
        video = LiveVideoView(this).apply {
            setOnClickListener { setVideoLarge(!videoLarge) }
            visibility = if (storage.showVideo()) View.VISIBLE else View.GONE
        }
        mapFrame.addView(video, smallVideoParams())
        videoButton = Button(this).apply {
            text = if (storage.showVideo()) "Ocultar vídeo" else "Mostrar vídeo"
            setAllCaps(false)
            textSize = 12f
            setOnClickListener { toggleVideo() }
        }
        mapFrame.addView(videoButton, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, dp(8), dp(8))
        })
        mapFrame.addView(overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
        body.addView(mapFrame, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.5f))

        // ---------- painel ----------
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setBackgroundColor(Color.rgb(245, 245, 245))
        }

        statusText = text("", 13f)
        panel.addView(title("Drone"))
        panel.addView(statusText)
        loginButton = button("Entrar na conta DJI") { loginDji() }
        panel.addView(loginButton)
        diagButton = button("Copiar diagnóstico da DJI") { copyDjiDiag() }.apply { visibility = View.GONE }
        panel.addView(diagButton)

        panel.addView(title("1. Área a mapear"))
        tapButton = button("Tocar no mapa: desligado") { toggleTap() }
        panel.addView(row(tapButton, button("Marcar posição do drone") { markDrone() }))
        panel.addView(row(button("Importar área (KML)") { pickKml.launch(arrayOf("*/*")) }, button("Colar coordenadas") { pasteDialog() }))
        panel.addView(row(button("Desfazer ponto") { undoVertex() }, button("Limpar área") { confirmClear() }))
        layerButton = button(layerLabel()) { toggleLayer() }
        panel.addView(row(button("Centralizar no drone") { centerOnDrone() }, layerButton))

        panel.addView(title("2. Reconhecimento e altura"))
        panel.addView(text("Antes do levantamento: veja a altura segura sugerida pelo mapa e, se quiser, faça um voo alto de reconhecimento para olhar o local.", 13f))
        panel.addView(row(button("Sugerir altura segura") { suggestHeight() }, button("Voo de reconhecimento") { reconDialog() }))

        panel.addView(title("3. Ajustes do levantamento"))
        altEdit = number(decimal = true)
        frontEdit = number(decimal = false)
        sideEdit = number(decimal = false)
        speedEdit = number(decimal = true)
        angleEdit = number(decimal = true, signed = true)
        panel.addView(field("Altura (m, 10 a 120)", altEdit))
        gsdText = text("", 13f).apply { setTypeface(typeface, Typeface.BOLD) }
        panel.addView(gsdText)
        resButton = button("") { toggleResolution() }
        panel.addView(resButton)
        resNote = text("", 12f)
        panel.addView(resNote)
        panel.addView(field("Sobreposição frontal (%)", frontEdit))
        panel.addView(field("Sobreposição lateral (%)", sideEdit))
        panel.addView(field("Velocidade (m/s, 1 a 10)", speedEdit))
        panel.addView(field("Direção das linhas (°, vazio = automática)", angleEdit))
        stopCheck = CheckBox(this).apply { text = "Parar em cada foto (mais nítido, mais lento)" }
        crossCheck = CheckBox(this).apply { text = "Grade cruzada (melhor para 3D de prédios)" }
        panel.addView(stopCheck)
        panel.addView(crossCheck)
        simFlightButton = button("Simular voo (sem drone)") { toggleSimulation() }
        panel.addView(row(button("Calcular plano") { computePlan(showErrors = true) }, simFlightButton))
        panel.addView(button("Guia para voar pelo DJI Fly") { manualGuide() })
        simSpeedButton = button("Velocidade da simulação: 20×") { cycleSimSpeed() }.apply { visibility = View.GONE }
        panel.addView(simSpeedButton)
        planText = text("Marque a área e toque em Calcular plano.", 13f)
        panel.addView(planText)

        panel.addView(title("4. Voo"))
        panel.addView(row(button("Testar câmera") { testCamera() }, button("Limpar prévia do terreno") { clearPreviews() }))
        startButton = colorButton("INICIAR MISSÃO", Color.rgb(46, 125, 50)) { startMission(fromResume = false) }
        resumeButton = button("Retomar missão") { startMission(fromResume = true) }
        panel.addView(row(startButton, resumeButton))
        missionText = text("", 14f).apply { setTypeface(typeface, Typeface.BOLD) }
        panel.addView(missionText)

        panel.addView(title("Testes com o drone"))
        djiSimButton = button("Simulador DJI (sem hélices)") { toggleDjiSimulator() }
        testButton = button("Teste de direção (15 m)") { startDirectionTest() }
        panel.addView(row(djiSimButton, testButton))

        val scroll = ScrollView(this).apply { addView(panel) }
        body.addView(scroll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))

        // ---------- barra fixa de emergência ----------
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.rgb(33, 33, 33))
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        pauseButton = colorButton("PAUSAR", Color.rgb(25, 118, 210)) { pauseOrContinue() }
        manualButton = colorButton("ASSUMIR CONTROLE", Color.rgb(239, 108, 0)) { takeManual() }
        homeButton = colorButton("VOLTAR PARA CASA (segure)", Color.rgb(198, 40, 40)) { confirmGoHome() }
        homeButton.setOnLongClickListener {
            goHomeNow()
            true
        }
        listOf(pauseButton, manualButton, homeButton).forEach {
            it.textSize = 16f
            bar.addView(it, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = dp(4) })
        }
        root.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(64)))
        return root
    }

    private fun title(s: String) = TextView(this).apply {
        text = s
        textSize = 16f
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(12), 0, dp(4))
        setTextColor(Color.BLACK)
    }

    private fun text(s: String, size: Float) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(Color.rgb(33, 33, 33))
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        setAllCaps(false)
        setOnClickListener { onClick() }
    }

    /** Botão colorido que fica cinza quando desligado (para não parecer pronto sem estar). */
    private fun colorButton(label: String, color: Int, onClick: () -> Unit) = Button(this).apply {
        text = label
        setAllCaps(false)
        setTypeface(typeface, Typeface.BOLD)
        val states = arrayOf(intArrayOf(android.R.attr.state_enabled), intArrayOf())
        background = GradientDrawable().apply {
            cornerRadius = dp(6).toFloat()
            setColor(ColorStateList(states, intArrayOf(color, Color.rgb(97, 97, 97))))
        }
        setTextColor(ColorStateList(states, intArrayOf(Color.WHITE, Color.rgb(170, 170, 170))))
        setOnClickListener { onClick() }
    }

    private fun chip() = TextView(this).apply {
        textSize = 14f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        maxLines = 2
        setPadding(dp(4), dp(5), dp(4), dp(5))
        background = GradientDrawable().apply { cornerRadius = dp(6).toFloat(); setColor(GREY) }
    }

    private fun setChip(v: TextView, label: String, color: Int) {
        v.text = label
        (v.background as? GradientDrawable)?.setColor(color)
    }

    private fun row(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        views.forEach { addView(it, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)) }
    }

    private fun number(decimal: Boolean, signed: Boolean = false) = EditText(this).apply {
        var type = InputType.TYPE_CLASS_NUMBER
        if (decimal) type = type or InputType.TYPE_NUMBER_FLAG_DECIMAL
        if (signed) type = type or InputType.TYPE_NUMBER_FLAG_SIGNED
        inputType = type
        setSingleLine()
        gravity = Gravity.END
    }

    private fun field(label: String, edit: EditText) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setGravity(Gravity.CENTER_VERTICAL)
        addView(text(label, 13f), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f))
        addView(edit, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }

    // ------------------------------------------------------------------ avisos

    private enum class BannerKind(val color: Int) {
        ALARM(Color.rgb(198, 40, 40)),
        INFO(Color.rgb(21, 101, 192)),
        OK(Color.rgb(46, 125, 50)),
    }

    /** Faixa colorida sobre o mapa. Fica até ser tocada, para não sumir sem ser lida. */
    private fun showBanner(message: String, kind: BannerKind) {
        banner.text = "$message\n(toque para fechar)"
        banner.background = GradientDrawable().apply { cornerRadius = dp(6).toFloat(); setColor(kind.color) }
        banner.visibility = View.VISIBLE
    }

    // ------------------------------------------------------------------ área

    private fun toggleTap() {
        tapToAdd = !tapToAdd
        tapButton.text = if (tapToAdd) "Tocar no mapa: LIGADO" else "Tocar no mapa: desligado"
        if (tapToAdd) showBanner("Toque no mapa para marcar os cantos da área, em sequência.", BannerKind.INFO)
        else banner.visibility = View.GONE
    }

    private fun addVertex(p: LatLon) {
        polygon.add(p)
        areaChanged()
    }

    private fun markDrone() {
        val loc = link.telemetry.location
        if (loc == null) {
            toast("O app ainda não tem a posição do drone.")
            return
        }
        addVertex(loc)
        toast("Ponto ${polygon.size} marcado na posição do drone.")
    }

    private fun undoVertex() {
        if (runner.isActive || polygon.isEmpty()) return
        polygon.removeAt(polygon.size - 1)
        areaChanged()
    }

    private fun confirmClear() {
        if (runner.isActive) return
        AlertDialog.Builder(this)
            .setMessage("Apagar todos os pontos da área?")
            .setPositiveButton("Apagar") { _, _ -> polygon.clear(); areaChanged() }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun pasteDialog() {
        if (runner.isActive) return
        val edit = EditText(this).apply {
            hint = "Um ponto por linha, por exemplo:\n-9.64980, -35.70890\n-9.64995, -35.70850"
            minLines = 5
            setText(polygon.joinToString("\n") { String.format(Locale.US, "%.7f, %.7f", it.lat, it.lon) })
        }
        AlertDialog.Builder(this)
            .setTitle("Cantos da área (latitude, longitude)")
            .setView(edit)
            .setPositiveButton("Usar") { _, _ ->
                val lines = edit.text.toString().lines().filter { it.isNotBlank() }
                val pts = lines.mapNotNull { Storage.parseLatLon(it) }
                if (pts.size != lines.size) toast("${lines.size - pts.size} linha(s) não foram entendidas e ficaram de fora.")
                setArea(pts)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun setArea(pts: List<LatLon>) {
        polygon.clear()
        polygon.addAll(pts)
        areaChanged()
        zoomToArea()
    }

    private fun zoomToArea() {
        if (polygon.isEmpty()) return
        map.post {
            runCatching {
                if (polygon.size >= 2) {
                    val box = BoundingBox.fromGeoPoints(polygon.map { GeoPoint(it.lat, it.lon) }).increaseByScale(1.4f)
                    map.zoomToBoundingBox(box, true)
                } else {
                    map.controller.animateTo(GeoPoint(polygon[0].lat, polygon[0].lon))
                }
            }
        }
    }

    /** Arquivo aberto a partir de outro app (WhatsApp, Drive, Arquivos) com "Abrir com". */
    private fun handleViewIntent(i: Intent?) {
        if (i?.action == Intent.ACTION_VIEW) i.data?.let { importArea(it) }
    }

    /** Lê um .kml (ou .kmz) e propõe usar o contorno como área. */
    private fun importArea(uri: Uri) {
        if (runner.isActive) {
            toast("Termine a missão antes de trocar a área.")
            return
        }
        val result = runCatching {
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw PlanException("Não consegui abrir o arquivo.")
            val isZip = bytes.size > 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()
            Kml.parse(if (isZip) kmzText(bytes) else String(bytes, Charsets.UTF_8))
        }
        result.onFailure {
            AlertDialog.Builder(this).setTitle("Não deu para importar")
                .setMessage(it.message ?: "Arquivo não reconhecido.").setPositiveButton("Entendi", null).show()
        }
        result.onSuccess { r ->
            val frame = LocalFrame(r.points[0])
            val area = Geo.areaM2(r.points.map { frame.toXy(it) })
            val msg = buildString {
                if (r.name != null) append("\"${r.name}\"\n")
                append("${r.points.size} cantos, lidos de um ${r.source}.\n")
                append(String.format(Locale.US, "Área: cerca de %.0f m².", area))
                if (polygon.isNotEmpty()) append("\n\nA área marcada agora será substituída.")
            }
            AlertDialog.Builder(this).setTitle("Usar esta área?")
                .setMessage(msg)
                .setPositiveButton("Usar") { _, _ -> setArea(r.points) }
                .setNegativeButton("Cancelar", null)
                .show()
        }
    }

    private fun kmzText(bytes: ByteArray): String {
        ZipInputStream(bytes.inputStream()).use { zip ->
            var e = zip.nextEntry
            while (e != null) {
                if (!e.isDirectory && e.name.lowercase(Locale.US).endsWith(".kml")) return String(zip.readBytes(), Charsets.UTF_8)
                e = zip.nextEntry
            }
        }
        throw PlanException("O arquivo KMZ não tem um .kml dentro.")
    }

    private fun layerLabel() = if (storage.useSatellite()) "Mapa: satélite" else "Mapa: ruas"

    /** Alterna entre imagem de satélite e mapa de ruas. */
    private fun toggleLayer() {
        val sat = !storage.useSatellite()
        storage.setSatellite(sat)
        map.setTileSource(if (sat) SatelliteTiles else TileSourceFactory.MAPNIK)
        layerButton.text = layerLabel()
        map.invalidate()
    }

    private fun centerOnDrone() {
        val loc = link.telemetry.location ?: run { toast("Sem posição do drone."); return }
        map.controller.animateTo(GeoPoint(loc.lat, loc.lon))
    }

    private fun areaChanged() {
        storage.savePolygon(polygon)
        plan = null
        lastSafe = null
        planText.text = if (polygon.size < 3) "Área com ${polygon.size} ponto(s). Marque pelo menos 3." else "Área com ${polygon.size} pontos. Toque em Calcular plano."
        refreshMapShapes()
    }

    private fun refreshMapShapes() {
        areaOverlay.setPoints(polygon.map { GeoPoint(it.lat, it.lon) })
        pathOverlay.setPoints(plan?.points?.map { GeoPoint(it.pos.lat, it.pos.lon) } ?: emptyList())
        map.invalidate()
    }

    // ------------------------------------------------------------------ plano

    private fun loadParamsIntoFields(p: PlanParams) {
        altEdit.setText(fmt(p.altitudeM))
        frontEdit.setText((p.frontOverlap * 100).toInt().toString())
        sideEdit.setText((p.sideOverlap * 100).toInt().toString())
        speedEdit.setText(fmt(p.speedMps))
        angleEdit.setText(p.lineAngleDeg?.let { fmt(it) } ?: "")
        stopCheck.isChecked = p.stopForPhoto
        crossCheck.isChecked = p.crossGrid
        highRes = p.camera.highRes
        altEdit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = updateCameraTexts()
        })
        updateCameraTexts()
    }

    private fun camera() = CameraModel.of(highRes)

    private fun toggleResolution() {
        highRes = !highRes
        updateCameraTexts()
        if (plan != null) computePlan(showErrors = false)
    }

    /** Resolução escolhida e detalhe no chão (GSD) para a altura digitada. */
    private fun updateCameraTexts() {
        val cam = camera()
        resButton.text = "Resolução da foto: ${cam.label}"
        resNote.text = if (cam.highRes) {
            "48 MP: mais detalhe, mas cada foto leva uns 5 s para gravar. O voo fica mais lento e gasta mais bateria. " +
                "Para a grade, 12 MP costuma bastar; o reconhecimento já usa 48 MP."
        } else {
            "12 MP: grava rápido e serve para fotografar andando. O reconhecimento usa 48 MP."
        }
        val alt = altEdit.text.toString().replace(',', '.').trim().toDoubleOrNull()
        gsdText.text = if (alt == null || alt <= 0) {
            "Detalhe da foto: digite a altura"
        } else {
            String.format(Locale.US, "Detalhe a %.0f m: %.2f cm por pixel (%s)", alt, cam.gsdCmPerPx(alt), if (cam.highRes) "48 MP" else "12 MP")
        }
    }

    private fun fmt(d: Double) = if (d == d.toLong().toDouble()) d.toLong().toString() else String.format(Locale.US, "%.1f", d)

    private fun readParams(): PlanParams? {
        fun num(e: EditText) = e.text.toString().replace(',', '.').trim().toDoubleOrNull()
        val alt = num(altEdit) ?: return null.also { toast("Altura inválida.") }
        val front = num(frontEdit) ?: return null.also { toast("Sobreposição frontal inválida.") }
        val side = num(sideEdit) ?: return null.also { toast("Sobreposição lateral inválida.") }
        val speed = num(speedEdit) ?: return null.also { toast("Velocidade inválida.") }
        val angleTxt = angleEdit.text.toString().trim()
        val angle = if (angleTxt.isEmpty()) null else num(angleEdit) ?: return null.also { toast("Direção inválida.") }
        return PlanParams(
            altitudeM = alt,
            frontOverlap = front / 100.0,
            sideOverlap = side / 100.0,
            speedMps = speed,
            lineAngleDeg = angle,
            crossGrid = crossCheck.isChecked,
            stopForPhoto = stopCheck.isChecked,
            camera = camera(),
        )
    }

    private fun computePlan(showErrors: Boolean): MissionPlan? {
        val params = readParams() ?: return null
        return try {
            val p = GridPlanner.plan(polygon, params)
            storage.saveParams(params)
            plan = p
            planText.text = describe(p)
            refreshMapShapes()
            p
        } catch (e: PlanException) {
            plan = null
            refreshMapShapes()
            if (showErrors) planText.text = "Não deu para calcular: ${e.message}"
            null
        }
    }

    private fun batteriesLine(p: MissionPlan): String {
        val n = VirtualFlight.batteriesFor(p.estimatedFlightTimeS)
        val extra = if (n > OWNED_BATTERIES) ". Mais que as $OWNED_BATTERIES baterias: divida a área ou recarregue no local." else ""
        return "Baterias: cerca de $n (uns ${VirtualFlight.USABLE_MIN_PER_BATTERY.toInt()} min úteis cada)$extra"
    }

    private fun describe(p: MissionPlan) = buildString {
        append(String.format(Locale.US, "Área: %.0f m²\n", p.areaM2))
        append("Linhas: ${p.lineCount}  ·  Fotos: ${p.photoCount}\n")
        append("Resolução: ${p.params.camera.label}\n")
        append(String.format(Locale.US, "Detalhe (GSD): %.2f cm por pixel\n", p.gsdCmPerPx))
        append(String.format(Locale.US, "Distância entre linhas: %.1f m · entre fotos: %.1f m\n", p.lineSpacingM, p.photoSpacingM))
        append(String.format(Locale.US, "Cada foto cobre %.0f × %.0f m no chão\n", p.footprintWidthM, p.footprintHeightM))
        append(String.format(Locale.US, "Percurso: %.0f m a %.1f m/s\n", p.pathLengthM, p.effectiveSpeedMps))
        append("Tempo estimado: ${GridPlanner.formatDuration(p.estimatedFlightTimeS)}\n")
        append(batteriesLine(p))
    }

    /** Uma "assinatura" do plano: se a área ou os ajustes mudarem, a retomada volta ao início. */
    private fun planKey(p: MissionPlan): String {
        val a = p.points.first().pos
        val b = p.points.last().pos
        return "${p.points.size}|${a.lat}|${a.lon}|${b.lat}|${b.lon}|${p.params.altitudeM}"
    }

    // ------------------------------------------------------------------ altura segura

    /** Ponto de decolagem conhecido: o home gravado ou, no chão, a posição do drone. */
    private fun knownTakeoff(): LatLon? = link.telemetry.home ?: link.telemetry.location

    private fun suggestHeight() {
        if (polygon.size < 3) {
            toast("Marque a área primeiro (pelo menos 3 cantos).")
            return
        }
        val area = ArrayList(polygon)
        val takeoff = knownTakeoff()
        val wait = AlertDialog.Builder(this)
            .setTitle("Calculando a altura segura")
            .setMessage("Buscando prédios, torres, postes e árvores no OpenStreetMap e o relevo do terreno. Precisa de internet; pode levar até um minuto.")
            .setNegativeButton("Cancelar", null)
            .show()
        Thread {
            val r = runCatching { AreaInfoFetcher.fetch(area, takeoff) }
            ui.post {
                if (wait.isShowing) {
                    wait.dismiss()
                    r.onFailure { toast("Não consegui calcular: ${it.message}") }
                    r.onSuccess { showSafeHeight(it) }
                }
            }
        }.start()
    }

    private fun showSafeHeight(r: SafeHeight.Result) {
        lastSafe = r
        val msg = buildString {
            r.tallest?.let { t ->
                append("Objeto mais alto: ${t.kind.label}")
                t.name?.let { append(" \"$it\"") }
                append(String.format(Locale.US, " de cerca de %.0f m", t.heightM))
                append(if (t.known) " (altura do mapa)" else " (altura típica: o mapa não diz)")
                append(String.format(Locale.US, ". O topo fica a uns %.0f m acima da decolagem.\n", r.tallestTopM))
            }
            append("Objetos encontrados: ${r.obstacleCount} (${r.knownCount} com altura no mapa).\n")
            val rise = r.terrainRiseM
            if (rise != null) {
                append(String.format(Locale.US, "Relevo: a área sobe até %.0f m e desce até %.0f m em relação à decolagem.\n",
                    max(0.0, rise), max(0.0, r.terrainDropM ?: 0.0)))
            }
            val a = r.suggestedM.toDouble()
            append(String.format(Locale.US, "Detalhe a %d m: %.2f cm/pixel em 12 MP, %.2f em 48 MP.\n",
                r.suggestedM, CameraModel.MP12.gsdCmPerPx(a), CameraModel.MP48.gsdCmPerPx(a)))
            append("\n")
            r.notes.forEach { append("• ").append(it).append("\n") }
            append("\nFonte: OpenStreetMap e relevo SRTM (OpenTopoData), gratuitos. É uma sugestão: confira no local.")
        }
        AlertDialog.Builder(this)
            .setTitle("Altura sugerida: ${r.suggestedM} m")
            .setMessage(msg)
            .setPositiveButton("Usar ${r.suggestedM} m") { _, _ ->
                altEdit.setText(r.suggestedM.toString())
                computePlan(showErrors = true)
            }
            .setNeutralButton("Reconhecimento") { _, _ -> reconDialog() }
            .setNegativeButton("Fechar", null)
            .show()
    }

    // ------------------------------------------------------------------ reconhecimento

    /** Altura padrão do reconhecimento: bem acima do que o mapa mostrou, dentro dos 120 m. */
    private fun reconDefaultAlt(): Int {
        val s = lastSafe?.suggestedM ?: return 90
        return min(GridPlanner.MAX_ALTITUDE_M.toInt(), max(70, s + 30))
    }

    private fun reconDialog() {
        if (polygon.size < 3) {
            toast("Marque a área primeiro (pelo menos 3 cantos).")
            return
        }
        val altField = number(decimal = false).apply { setText(reconDefaultAlt().toString()) }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(TextView(this@MainActivity).apply {
                textSize = 14f
                text = "O drone sobe NA VERTICAL aqui, no ponto de decolagem, até a altura abaixo. Depois dá a volta na área " +
                    "tirando fotos em 48 MP a cada 30 m. Em cada canto, vira para o centro e tira uma foto inclinada (45°), que mostra a altura de torres, postes e árvores. Termina sobre o centro e volta para pousar.\n\n" +
                    "Depois do voo, veja as fotos (cartão do drone ou álbum do DJI Fly) e a prévia no mapa para conferir telhados, " +
                    "árvores, postes e antenas, e então escolha a altura do levantamento.\n\n" +
                    "O Mini 3 não desvia de obstáculos: o espaço acima da decolagem precisa estar livre. Máximo de 120 m."
            })
            addView(field("Altura do reconhecimento (m)", altField))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Voo de reconhecimento")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Voar", null)
            .setNeutralButton("Simular", null)
            .setNegativeButton("Cancelar", null)
            .create()
        fun reconPlan(): MissionPlan? {
            val alt = altField.text.toString().trim().toDoubleOrNull()
            return try {
                if (alt == null) throw PlanException("Digite a altura.")
                GridPlanner.recon(polygon, alt)
            } catch (e: PlanException) {
                toast(e.message ?: "Altura inválida.")
                null
            }
        }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val p = reconPlan()
                if (p != null) {
                    dialog.dismiss()
                    startPlan(p, 0, fromResume = false)
                }
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                val p = reconPlan()
                if (p != null) {
                    dialog.dismiss()
                    startSimulation(p)
                }
            }
        }
        dialog.show()
    }

    private fun reconFinished() {
        AlertDialog.Builder(this)
            .setTitle("Reconhecimento concluído")
            .setMessage("O drone está voltando para pousar.\n\nDepois do pouso, veja as fotos no álbum do DJI Fly ou no cartão, e a prévia no mapa. " +
                "Com o que viu, escolha a altura do levantamento na seção 3: ela precisa passar com folga sobre o ponto mais alto da área.")
            .setPositiveButton("Sugerir altura segura") { _, _ -> suggestHeight() }
            .setNegativeButton("OK", null)
            .show()
    }

    // ------------------------------------------------------------------ câmera

    /** Teste antes do voo: cartão, espaço, ajuste automático da câmera e uma foto de teste. */
    private fun testCamera() {
        val t = link.telemetry
        if (!t.connected) {
            toast("Ligue o drone e o controle primeiro.")
            return
        }
        if (runner.isActive) return
        val lines = ArrayList<String>()
        val need = (plan?.photoCount ?: 0) + 60
        val sd = t.sdCardState
        lines += when (sd) {
            null -> "Não  Cartão de memória: o drone não informou"
            CameraSDCardState.NORMAL -> "OK  Cartão de memória"
            else -> "Não  Cartão de memória: $sd"
        }
        t.sdAvailablePhotos?.let { n ->
            lines += if (n >= need) "OK  Espaço: cabem $n fotos" else "Não  Espaço: cabem só $n fotos (o plano pede umas $need)"
        }
        val wait = AlertDialog.Builder(this).setTitle("Testando a câmera")
            .setMessage("Ajustando a câmera para mapeamento e tirando 1 foto de teste...").setCancelable(false).show()
        link.setupCameraForMapping(highRes) { report ->
            lines += report
            val before = t.sdAvailablePhotos
            link.shootPhoto { err ->
                ui.postDelayed({
                    wait.dismiss()
                    lines += if (err == null) "OK  Foto de teste tirada" else "Não  Foto de teste: $err"
                    val after = t.sdAvailablePhotos
                    if (err == null && before != null && after != null && after < before) lines += "OK  Foto gravada no cartão"
                    showCameraReport(lines)
                }, 2500)
            }
        }
    }

    private fun showCameraReport(lines: List<String>) {
        val bad = lines.count { it.startsWith("Não") }
        val body = lines.joinToString("\n") { l ->
            if (l.startsWith("OK")) "✓ " + l.removePrefix("OK").trim() else "✗ " + l.removePrefix("Não").trim()
        }
        val end = if (bad == 0) "\n\nTudo certo para voar." else
            "\n\nOs itens com ✗ não foram aceitos pela câmera ou precisam de atenção. Os outros ajustes valem."
        AlertDialog.Builder(this).setTitle("Teste da câmera").setMessage(body + end).setPositiveButton("OK", null).show()
    }

    override fun onCameraSetup(report: List<String>) {
        val bad = report.filter { it.startsWith("Não") }
        if (bad.isNotEmpty()) {
            ui.post { showBanner("Câmera: ${bad.size} ajuste(s) não aceitos. A missão segue com o resto.", BannerKind.INFO) }
        }
    }

    // ------------------------------------------------------------------ prévia do terreno

    override fun onPhotoTaken(at: DroneState) {
        ui.post { addPreview(at) }
    }

    /** Coloca a miniatura da foto no mapa, no lugar e no tamanho que ela cobre no chão. */
    private fun addPreview(at: DroneState) {
        val loc = at.location ?: return
        val p = runner.core.plan ?: return
        val alt = at.altitudeM ?: p.params.altitudeM
        val heading = at.headingDeg ?: 0.0
        val cam = p.params.camera
        if (previews.size >= MAX_PREVIEW_IMAGES) {
            addOutline(loc, heading, alt, cam, Color.argb(60, 0, 230, 118))
            return
        }
        grabber.grab { bmp -> placePreview(bmp, loc, heading, alt, cam) }
    }

    private fun placePreview(bmp: Bitmap?, loc: LatLon, heading: Double, alt: Double, cam: CameraModel) {
        if (bmp == null) {
            addOutline(loc, heading, alt, cam, Color.argb(60, 0, 230, 118))
            return
        }
        // O vídeo é mais "achatado" que a foto: a altura da miniatura segue a proporção do quadro.
        val w = alt * cam.widthPerAltitude
        val h = w * bmp.height / bmp.width
        val c = Footprint.corners(loc, heading, w, h).map { GeoPoint(it.lat, it.lon) }
        val g = GroundOverlay().apply {
            setImage(bmp)
            setPosition(c[0], c[1], c[2], c[3])
            setTransparency(0.1f)
        }
        addPreviewOverlay(g)
    }

    private fun addOutline(loc: LatLon, heading: Double, alt: Double, cam: CameraModel, fill: Int) {
        val c = Footprint.ofPhoto(loc, heading, alt, cam).map { GeoPoint(it.lat, it.lon) }
        val poly = Polygon(map).apply {
            setPoints(c)
            fillPaint.color = fill
            outlinePaint.color = Color.argb(160, 0, 200, 100)
            outlinePaint.strokeWidth = 1.5f
        }
        addPreviewOverlay(poly)
    }

    private fun addPreviewOverlay(o: Overlay) {
        previews.add(o)
        map.overlays.add(min(2 + previews.size - 1, map.overlays.size), o)
        map.invalidate()
    }

    private fun clearPreviews() {
        previews.forEach { map.overlays.remove(it) }
        previews.clear()
        simTrailPts.clear()
        simTrail.setPoints(simTrailPts)
        map.invalidate()
    }

    // ------------------------------------------------------------------ voo

    private fun startMission(fromResume: Boolean) {
        val p = computePlan(showErrors = true) ?: run {
            toast("Corrija o plano primeiro.")
            return
        }
        startPlan(p, if (fromResume) storage.loadResume(planKey(p)) else 0, fromResume)
    }

    private fun startPlan(p: MissionPlan, startIndex: Int, fromResume: Boolean) {
        if (runner.isActive) {
            toast("Já existe uma missão em andamento.")
            return
        }
        if (vflight != null) {
            toast("Pare a simulação antes de voar de verdade.")
            return
        }
        if (fromResume && startIndex == 0) {
            toast("Não há missão para retomar neste plano. Use Iniciar missão.")
            return
        }
        val check = runner.preflight(p, startIndex)
        if (check.errors.isNotEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("Ainda não dá para voar")
                .setMessage(check.errors.joinToString("\n\n") { "• $it" })
                .setPositiveButton("Entendi", null)
                .show()
            return
        }
        val recon = p.name == GridPlanner.RECON_NAME
        val msg = buildString {
            if (fromResume) append("Retomando da foto ${startIndex + 1} de ${p.points.size}.\n\n")
            if (recon) {
                append(String.format(Locale.US, "Reconhecimento a %.0f m · %d fotos em 48 MP · cerca de %s\n",
                    p.params.altitudeM, p.photoCount, GridPlanner.formatDuration(p.estimatedFlightTimeS)))
                append("O drone sobe na vertical aqui antes de sair.\n")
            } else {
                append(describe(p))
                append("\n")
            }
            append("\nAntes de começar:")
            check.warnings.forEach { append("\n• ").append(it) }
            append("\n• Fique longe de pessoas, animais e veículos, e mantenha o drone sempre à vista.")
            append("\n• A barra de baixo tem PAUSAR, ASSUMIR CONTROLE e VOLTAR PARA CASA.")
            append("\n• Ao terminar, o drone volta para casa e pousa sozinho.")
        }
        val confirm = CheckBox(this).apply { text = "Conferi a área e os itens acima" }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(TextView(this@MainActivity).apply { text = msg; textSize = 13f })
            addView(confirm)
        }
        val what = if (recon) "o reconhecimento" else "a missão"
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (link.telemetry.isFlying) "Começar $what?" else "Decolar e começar $what?")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Começar", null)
            .setNegativeButton("Cancelar", null)
            .create()
        dialog.setOnShowListener {
            val ok = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            ok.isEnabled = false
            confirm.setOnCheckedChangeListener { _, c -> ok.isEnabled = c }
            ok.setOnClickListener {
                dialog.dismiss()
                tapToAdd = false
                tapButton.text = "Tocar no mapa: desligado"
                flightLog.newFlight()
                if (!recon) storage.saveResume(startIndex, planKey(p))
                grabber.setActive(true)
                grabberOn = true
                runner.start(p, startIndex)
            }
        }
        dialog.show()
    }

    /** Junta o diagnóstico do kit da DJI, copia e mostra, para o usuário mandar. */
    private fun copyDjiDiag() {
        diagButton.isEnabled = false
        Thread {
            val text = runCatching { com.mapeador.mini3.DjiDiag.report(applicationContext) }.getOrElse { "erro no diagnóstico: ${it.message}" }
            ui.post {
                diagButton.isEnabled = true
                val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("diagnóstico DJI", text))
                AlertDialog.Builder(this)
                    .setTitle("Diagnóstico copiado")
                    .setMessage("O texto abaixo já está copiado. Cole na conversa com o Claude.\n\n" + text.take(3000))
                    .setPositiveButton("OK", null)
                    .show()
            }
        }.start()
    }

    private fun loggedInDji(): Boolean = runCatching {
        UserAccountManager.getInstance().loginInfo.loginState == LoginState.LOGGED_IN
    }.getOrDefault(false)

    /** Abre a tela de login da própria DJI. O app não vê a senha. */
    private fun loginDji() {
        if (!com.mapeador.mini3.DjiDiag.classesOk || !SdkState.initialized) {
            AlertDialog.Builder(this)
                .setTitle("Login da DJI indisponível")
                .setMessage("O kit da DJI ainda não iniciou neste celular, então a tela de login da DJI não abre.\n\n${SdkState.registerError ?: "Espere o kit terminar de iniciar, com internet."}")
                .setPositiveButton("OK", null)
                .show()
            return
        }
        runCatching {
            UserAccountManager.getInstance().logInDJIUserAccount(this, false, object : dji.v5.common.callback.CommonCallbacks.CompletionCallback {
                override fun onSuccess() = toast("Conta DJI conectada.")
                override fun onFailure(error: dji.v5.common.error.IDJIError) = toast("Login na DJI não concluído: ${DroneLink.describe(error)}")
            })
        }.onFailure { toast("Não foi possível abrir o login da DJI: ${it.message}") }
    }

    /** Liga ou desliga o simulador da DJI (o drone fica no chão, motores podem girar: sem hélices!). */
    private fun toggleDjiSimulator() {
        if (link.isSimulatorOn()) {
            link.stopSimulator { err ->
                toast(if (err == null) "Simulador desligado. Desligue e ligue o drone antes de voar de verdade." else "Não desligou: $err")
            }
            return
        }
        val at = polygon.firstOrNull() ?: link.telemetry.location ?: run {
            toast("Marque a área primeiro: o simulador começa no primeiro canto.")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Ligar o simulador da DJI?")
            .setMessage("No simulador o drone não sai do chão, mas os motores podem girar.\n\nTIRE AS HÉLICES antes de continuar.\n\nO drone simulado começa no primeiro canto da área.\n\nPara só ver o voo no mapa, sem drone ligado, use \"Simular voo (sem drone)\".")
            .setPositiveButton("Tirei as hélices") { _, _ ->
                link.startSimulator(at) { err ->
                    if (err == null) toast("Simulador ligado. Agora use Iniciar missão para ver o voo no mapa.")
                    else AlertDialog.Builder(this).setMessage("O simulador não ligou: $err\n\nSe o Mini 3 não aceitar o simulador, pule para o Teste de direção, com o drone baixo e perto.").setPositiveButton("OK", null).show()
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Voo curto de 15 m para o norte e de volta, sem fotos, na altura em que o drone está. */
    private fun startDirectionTest() {
        if (runner.isActive) return
        val t = link.telemetry
        val loc = t.location
        val alt = t.altitudeM
        if (!t.isFlying || loc == null || alt == null) {
            toast("Decole pelo controle, suba até uns 10 m num lugar aberto e então toque em Teste de direção.")
            return
        }
        if (alt < 5.0 || alt > 30.0) {
            toast("Para o teste, deixe o drone entre 5 e 30 m de altura.")
            return
        }
        val p = GridPlanner.directionTest(loc, alt)
        val check = runner.preflight(p, 0)
        if (check.errors.isNotEmpty()) {
            AlertDialog.Builder(this).setTitle("Ainda não dá para testar")
                .setMessage(check.errors.joinToString("\n\n") { "• $it" }).setPositiveButton("Entendi", null).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Teste de direção")
            .setMessage("O drone vai andar 15 m para o NORTE a 2 m/s, voltar a este ponto e parar, sem fotos.\n\nSe ele for para outro lado, mude a chave do controle para C ou S (ou toque em ASSUMIR CONTROLE). O app também para sozinho se ele se afastar do ponto.\n\nConfira antes que o lado norte está livre.")
            .setPositiveButton("Começar teste") { _, _ ->
                flightLog.newFlight()
                runner.start(p, 0)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // ------------------------------------------------------------------ barra de emergência

    private fun runningSim(): VirtualFlight? = vflight?.takeIf { !it.finished }

    private fun pauseOrContinue() {
        val v = runningSim()
        if (v != null) {
            if (v.core.phase == MissionCore.Phase.PAUSED || v.core.phase == MissionCore.Phase.MANUAL) v.resume() else v.pause()
            return
        }
        if (runner.phase == MissionCore.Phase.PAUSED || runner.phase == MissionCore.Phase.MANUAL) runner.resume() else runner.pause()
    }

    private fun takeManual() {
        val v = runningSim()
        if (v != null) v.takeManual() else runner.takeManual()
    }

    private fun confirmGoHome() {
        AlertDialog.Builder(this)
            .setMessage("Voltar para o ponto de decolagem e pousar? O app guarda onde a missão parou.\n\nDica: segurar o botão vermelho volta na hora, sem esta pergunta.")
            .setPositiveButton("Voltar para casa") { _, _ -> goHomeNow() }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun goHomeNow() {
        val v = runningSim()
        if (v != null) {
            v.goHome()
            return
        }
        if (!link.telemetry.isFlying) return
        runner.goHome()
        toast("Voltando para casa.")
    }

    // ------------------------------------------------------------------ voo simulado (sem drone)

    private fun toggleSimulation() {
        if (vflight != null) {
            stopSimulation(showSummary = false)
            return
        }
        val p = computePlan(showErrors = true) ?: run {
            toast("Corrija o plano primeiro.")
            return
        }
        startSimulation(p)
    }

    private fun startSimulation(p: MissionPlan) {
        if (runner.isActive || link.telemetry.isFlying) {
            toast("O drone está voando: a simulação fica para depois.")
            return
        }
        if (vflight != null) stopSimulation(showSummary = false)
        clearPreviews()
        val known = knownTakeoff()
        val home = known ?: polygon.first()
        val v = VirtualFlight(p, home)
        vflight = v
        v.start()
        simPhotosSeen = 0
        simTrailAtS = -10.0
        if (!map.overlays.contains(simMarker)) map.overlays.add(simMarker)
        simFlightButton.text = "Parar simulação"
        simSpeedButton.visibility = View.VISIBLE
        simSpeedButton.text = "Velocidade da simulação: $simSpeed×"
        showBanner(
            "Simulação: nada vai para o drone. Decolagem virtual " +
                (if (known != null) "onde o drone está" else "no primeiro canto da área") +
                ", vento de 4 m/s de sudeste. Os quadros verdes mostram o que cada foto cobre. A barra de baixo funciona para treinar.",
            BannerKind.INFO,
        )
        ui.post(simLoop)
    }

    private fun cycleSimSpeed() {
        simSpeed = when (simSpeed) {
            5 -> 20
            20 -> 60
            else -> 5
        }
        simSpeedButton.text = "Velocidade da simulação: $simSpeed×"
    }

    private val simLoop = object : Runnable {
        override fun run() {
            val v = vflight ?: return
            runCatching { v.advance(simSpeed * SIM_FRAME_MS / 1000.0) }
            v.takeAlerts().forEach { m ->
                val done = m.startsWith("Missão concluída") || m.contains("concluído")
                showBanner("Simulação: $m", if (done) BannerKind.OK else BannerKind.INFO)
            }
            val st = v.state()
            st.location?.let { loc ->
                val gp = GeoPoint(loc.lat, loc.lon)
                simMarker.position = gp
                if (v.elapsedS - simTrailAtS >= 1.0) {
                    simTrailAtS = v.elapsedS
                    simTrailPts.add(gp)
                    simTrail.setPoints(simTrailPts)
                }
                // Cobertura: um quadro verde para cada foto nova.
                while (simPhotosSeen < v.totalPhotos) {
                    simPhotosSeen++
                    addOutline(loc, st.headingDeg ?: 0.0, st.altitudeM ?: v.plan.params.altitudeM, v.plan.params.camera, Color.argb(45, 0, 230, 118))
                }
            }
            map.invalidate()
            if (v.finished) {
                stopSimulation(showSummary = true)
                return
            }
            ui.postDelayed(this, SIM_FRAME_MS)
        }
    }

    private fun stopSimulation(showSummary: Boolean) {
        val v = vflight ?: return
        vflight = null
        ui.removeCallbacks(simLoop)
        map.overlays.remove(simMarker)
        simFlightButton.text = "Simular voo (sem drone)"
        simSpeedButton.visibility = View.GONE
        map.invalidate()
        if (!showSummary) {
            clearPreviews()
            return
        }
        fx.ok()
        val p = v.plan
        val msg = buildString {
            append(if (v.completed) "Missão completa no drone virtual.\n\n" else "A simulação parou antes do fim.\n\n")
            append("Plano: ${p.name} a ${p.params.altitudeM.roundToInt()} m, ${p.params.camera.label}\n")
            append("Fotos tiradas: ${v.totalPhotos}")
            if (v.totalFailed > 0) append(" (${v.totalFailed} falharam)")
            append("\nTempo de voo: ${GridPlanner.formatDuration(v.elapsedS)}, somando as baterias\n")
            append("Baterias: ${v.batteries}")
            if (v.batteries > OWNED_BATTERIES) append(". Mais que as $OWNED_BATTERIES baterias: divida a área ou recarregue no local")
            append("\n\nO caminho e os quadros verdes ficam no mapa até você tocar em Limpar prévia. Premissas: vento de 4 m/s de sudeste e ")
            append("cerca de 23 min por bateria até o retorno automático.")
        }
        AlertDialog.Builder(this).setTitle("Resultado da simulação").setMessage(msg).setPositiveButton("OK", null).show()
    }

    // ------------------------------------------------------------------ callbacks da missão

    override fun onAlert(message: String) {
        ui.post {
            val done = message.startsWith("Missão concluída") || message.contains("concluído")
            showBanner(message, if (done) BannerKind.OK else BannerKind.ALARM)
            if (done) fx.ok() else fx.alarm()
            if (done && runner.core.plan?.name == GridPlanner.RECON_NAME) reconFinished()
        }
    }

    override fun onResumeIndexChanged(index: Int) {
        // Só o levantamento guarda ponto de retomada (o teste e o reconhecimento não).
        val p = runner.core.plan ?: return
        if (p.endWithReturnHome && p.name != GridPlanner.RECON_NAME) storage.saveResume(index, planKey(p))
    }

    // ------------------------------------------------------------------ atualização da tela

    private val refresher = object : Runnable {
        override fun run() {
            runCatching { refreshStatus() }
            ui.postDelayed(this, 500)
        }
    }

    private fun readPhoneBattery() {
        runCatching {
            val i = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            if (i != null) {
                val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                if (level >= 0 && scale > 0) phoneBattery = level * 100 / scale
            }
        }
    }

    /** Faixa de status: blocos grandes, com cor, para ler de relance ao sol. */
    private fun refreshChips(s: DroneState, sim: Boolean) {
        if (sim) setChip(chipLink, "SIMULAÇÃO", BLUE)
        else setChip(chipLink, if (s.connected) "Drone\nligado" else "Drone\nsem sinal", if (s.connected) GREEN else RED)

        val b = s.batteryPercent
        setChip(chipBattery, "Bateria\n${b?.let { "$it%" } ?: "-"}", when {
            b == null -> GREY
            b >= 50 -> GREEN
            b >= 30 -> AMBER
            else -> RED
        })
        val gpsOk = s.gpsLevel >= MissionCore.MIN_GPS_LEVEL && s.gpsSatellites >= MissionCore.MIN_SATELLITES
        val gpsFair = s.gpsLevel >= MissionCore.MIN_GPS_LEVEL_IN_FLIGHT && s.gpsSatellites >= MissionCore.MIN_SATELLITES_IN_FLIGHT
        setChip(chipGps, "GPS\n${s.gpsSatellites} sat.", when {
            !s.connected && !sim -> GREY
            gpsOk -> GREEN
            gpsFair -> AMBER
            else -> RED
        })
        val alt = s.altitudeM
        setChip(chipAlt, "Altura\n${alt?.let { String.format(Locale.US, "%.0f m", it) } ?: "-"}",
            if (alt != null && alt > GridPlanner.MAX_ALTITUDE_M) RED else GREY)
        val ph = phoneBattery
        setChip(chipPhone, "Celular\n${ph?.let { "$it%" } ?: "-"}", when {
            ph == null -> GREY
            ph >= 40 -> GREEN
            ph >= 20 -> AMBER
            else -> RED
        })
    }

    private fun refreshStatus() {
        val t = link.telemetry
        if (refreshCount++ % 20 == 0) readPhoneBattery()
        val sdk = when {
            SdkState.registered -> "app liberado pela DJI"
            SdkState.registerError != null -> "app NÃO liberado: ${SdkState.registerError}"
            else -> "liberando o app na DJI..."
        }
        if (!SdkState.registered && SdkState.registerError != null) (application as? MapeadorApp)?.retryRegister()
        val djiSim = link.isSimulatorOn()
        val logged = loggedInDji()
        djiSimButton.text = if (djiSim) "Desligar simulador DJI" else "Simulador DJI (sem hélices)"
        loginButton.visibility = if (logged) View.GONE else View.VISIBLE
        diagButton.visibility = if (SdkState.registerError != null) View.VISIBLE else View.GONE
        statusText.text = buildString {
            if (djiSim) append("*** SIMULADOR DJI LIGADO: o drone não voa ***\n")
            append("SDK: $sdk\n")
            append(if (logged) "Conta DJI: conectada\n" else "Conta DJI: NÃO conectada (o drone pode ficar limitado a 30 m)\n")
            append(if (t.connected) "Drone conectado" else "Drone desconectado")
            append(" · GPS: ${t.gpsSatellites} sat., nível ${t.gpsLevelNumber()}\n")
            append("Bateria: ${t.batteryPercent?.let { "$it%" } ?: "-"}")
            append(" · Altura: ${t.altitudeM?.let { String.format(Locale.US, "%.1f m", it) } ?: "-"}")
            append(" · ${if (t.isFlying) "voando" else "no chão"}")
            t.sdAvailablePhotos?.let { append("\nCartão: cabem $it fotos") }
        }

        t.location?.let { loc ->
            droneMarker.position = GeoPoint(loc.lat, loc.lon)
            if (!map.overlays.contains(droneMarker)) map.overlays.add(droneMarker)
            if (!centeredOnce && polygon.isEmpty()) {
                map.controller.setCenter(GeoPoint(loc.lat, loc.lon))
                centeredOnce = true
            }
        }
        t.home?.let { h ->
            homeMarker.position = GeoPoint(h.lat, h.lon)
            if (!map.overlays.contains(homeMarker)) map.overlays.add(homeMarker)
        }
        map.invalidate()

        val v = runningSim()
        val core = v?.core ?: runner.core
        refreshChips(v?.state() ?: link.snapshot(), v != null)

        val s = core.status()
        val active = core.isActive
        missionText.text = if (s.phase == MissionCore.Phase.IDLE) "" else buildString {
            if (v != null) append("SIMULAÇÃO ${simSpeed}× · ")
            append("${s.planName}: ${s.phase.label}")
            if (s.total > 0) {
                append("\nPonto ${s.index + 1} de ${s.total} · linha ${s.line} de ${s.lineCount}")
                val photos = v?.totalPhotos ?: s.photosOk
                append("\nFotos: $photos feitas")
                if (s.photosFailed > 0) append(", ${s.photosFailed} falharam")
                s.distToTargetM?.let { append(String.format(Locale.US, "\nFaltam %.0f m até o ponto", it)) }
            }
            if (v != null) {
                append("\nBateria virtual: ${v.state().batteryPercent ?: 0}% (bateria ${v.batteries})")
                append(" · tempo ${GridPlanner.formatDuration(v.elapsedS)}")
            }
        }

        val realActive = runner.isActive
        if (grabberOn && !realActive && !t.isFlying) {
            grabber.setActive(false)
            grabberOn = false
        }
        startButton.isEnabled = !realActive && vflight == null
        resumeButton.isEnabled = !realActive && vflight == null
        testButton.isEnabled = !realActive && vflight == null
        djiSimButton.isEnabled = !realActive && !t.isFlying && vflight == null

        val held = core.phase == MissionCore.Phase.PAUSED || core.phase == MissionCore.Phase.MANUAL
        pauseButton.text = if (held) "CONTINUAR" else "PAUSAR"
        pauseButton.isEnabled = active || held
        manualButton.isEnabled = active && core.phase != MissionCore.Phase.MANUAL
        homeButton.isEnabled = if (v != null) v.drone.flying else t.isFlying
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    companion object {
        private val GREEN = Color.rgb(46, 125, 50)
        private val AMBER = Color.rgb(239, 140, 0)
        private val RED = Color.rgb(198, 40, 40)
        private val BLUE = Color.rgb(21, 101, 192)
        private val GREY = Color.argb(200, 66, 66, 66)
        private const val SIM_FRAME_MS = 50L
        /** Miniaturas com imagem no mapa; depois disso, só o contorno (para não pesar na memória). */
        private const val MAX_PREVIEW_IMAGES = 500
        /** Baterias que o usuário tem (3 no hub de carga). */
        private const val OWNED_BATTERIES = 3
    }

    /** Mostra o plano como roteiro para voar à mão pelo DJI Fly, com a foto por intervalo do drone. */
    private fun manualGuide() {
        if (plan == null) computePlan(showErrors = true)
        val p = plan ?: return
        if (p.name == com.mapeador.mini3.core.GridPlanner.RECON_NAME) {
            toast("Calcule o plano do levantamento primeiro.")
            return
        }
        val texto = runCatching {
            com.mapeador.mini3.core.ManualGuideBuilder.text(com.mapeador.mini3.core.ManualGuideBuilder.build(p))
        }.getOrElse { AlertDialog.Builder(this).setMessage(it.message ?: "Não consegui montar o guia.").setPositiveButton("OK", null).show(); return }
        val tv = TextView(this).apply {
            text = texto
            textSize = 14f
            setTextIsSelectable(true)
            setPadding(48, 24, 48, 24)
        }
        AlertDialog.Builder(this)
            .setTitle("Voar pelo DJI Fly")
            .setView(ScrollView(this).apply { addView(tv) })
            .setPositiveButton("Fechar", null)
            .setNeutralButton("Compartilhar") { _, _ ->
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "Guia de voo pelo DJI Fly")
                    putExtra(Intent.EXTRA_TEXT, texto)
                }, "Compartilhar o guia"))
            }
            .setNegativeButton("Copiar") { _, _ ->
                (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                    .setPrimaryClip(android.content.ClipData.newPlainText("guia DJI Fly", texto))
                toast("Guia copiado.")
            }
            .show()
    }

}
