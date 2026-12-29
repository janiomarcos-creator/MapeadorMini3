package com.mapeador.mini3.ui

import android.Manifest
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.mapeador.mini3.MapeadorApp
import com.mapeador.mini3.SdkState
import com.mapeador.mini3.core.GridPlanner
import com.mapeador.mini3.core.LatLon
import com.mapeador.mini3.core.MissionCore
import com.mapeador.mini3.core.MissionPlan
import com.mapeador.mini3.core.PlanException
import com.mapeador.mini3.core.PlanParams
import com.mapeador.mini3.drone.DroneLink
import com.mapeador.mini3.drone.MissionRunner
import androidx.fragment.app.FragmentActivity
import dji.v5.manager.account.LoginState
import dji.v5.manager.account.UserAccountManager
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapEventsReceiver
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.MapEventsOverlay
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.Polyline
import java.util.Locale

/**
 * Tela única do app: mapa à esquerda, painel à direita.
 * A interface é montada em código para o projeto ficar pequeno e fácil de conferir.
 */
class MainActivity : FragmentActivity(), MissionRunner.Listener {

    private lateinit var storage: Storage
    private lateinit var flightLog: FlightLog
    private val link = DroneLink()
    private lateinit var runner: MissionRunner
    private val ui = Handler(Looper.getMainLooper())

    private val polygon = ArrayList<LatLon>()
    private var plan: MissionPlan? = null
    private var tapToAdd = false

    // mapa
    private lateinit var map: MapView
    private lateinit var areaOverlay: Polygon
    private lateinit var pathOverlay: Polyline
    private lateinit var droneMarker: Marker
    private lateinit var homeMarker: Marker
    private var centeredOnce = false

    // painel
    private lateinit var statusText: TextView
    private lateinit var planText: TextView
    private lateinit var missionText: TextView
    private lateinit var tapButton: Button
    private lateinit var altEdit: EditText
    private lateinit var frontEdit: EditText
    private lateinit var sideEdit: EditText
    private lateinit var speedEdit: EditText
    private lateinit var angleEdit: EditText
    private lateinit var stopCheck: CheckBox
    private lateinit var crossCheck: CheckBox
    private lateinit var startButton: Button
    private lateinit var resumeButton: Button
    private lateinit var pauseButton: Button
    private lateinit var continueButton: Button
    private lateinit var manualButton: Button
    private lateinit var homeButton: Button
    private lateinit var simButton: Button
    private lateinit var loginButton: Button
    private lateinit var layerButton: Button
    private lateinit var testButton: Button


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Configuration.getInstance().load(this, getSharedPreferences("osmdroid", MODE_PRIVATE))
        Configuration.getInstance().userAgentValue = packageName

        storage = Storage(this)
        flightLog = FlightLog(this)
        runner = MissionRunner(link, this) { flightLog.write(it) }

        setContentView(buildLayout())
        polygon.addAll(storage.loadPolygon())
        loadParamsIntoFields(storage.loadParams())
        refreshMapShapes()
        polygon.firstOrNull()?.let { map.controller.setCenter(GeoPoint(it.lat, it.lon)); centeredOnce = true }

        link.start()
        askPermissions()
        ui.post(refresher)
    }

    override fun onResume() {
        super.onResume()
        map.onResume()
    }

    override fun onPause() {
        super.onPause()
        map.onPause()
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        runner.release()
        link.stop()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (runner.isActive) {
            toast("A missão está em andamento. Use os botões do painel.")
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

    private fun buildLayout(): View {
        val root = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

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
        droneMarker = Marker(map).apply {
            title = "Drone"
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
        }
        homeMarker = Marker(map).apply {
            title = "Decolagem (home)"
            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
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
        map.overlays.add(areaOverlay)
        map.overlays.add(pathOverlay)
        root.addView(map, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.5f))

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

        panel.addView(title("1. Área a mapear"))
        tapButton = button("Tocar no mapa: desligado") { toggleTap() }
        panel.addView(row(tapButton, button("Marcar posição do drone") { markDrone() }))
        panel.addView(row(button("Colar coordenadas") { pasteDialog() }, button("Desfazer ponto") { undoVertex() }))
        panel.addView(row(button("Limpar área") { confirmClear() }, button("Centralizar no drone") { centerOnDrone() }))
        layerButton = button(layerLabel()) { toggleLayer() }
        panel.addView(layerButton)

        panel.addView(title("2. Ajustes do voo"))
        altEdit = number(decimal = true)
        frontEdit = number(decimal = false)
        sideEdit = number(decimal = false)
        speedEdit = number(decimal = true)
        angleEdit = number(decimal = true, signed = true)
        panel.addView(field("Altura (m, 10 a 120)", altEdit))
        panel.addView(field("Sobreposição frontal (%)", frontEdit))
        panel.addView(field("Sobreposição lateral (%)", sideEdit))
        panel.addView(field("Velocidade (m/s, 1 a 10)", speedEdit))
        panel.addView(field("Direção das linhas (°, vazio = automática)", angleEdit))
        stopCheck = CheckBox(this).apply { text = "Parar em cada foto (mais nítido, mais lento)" }
        crossCheck = CheckBox(this).apply { text = "Grade cruzada (melhor para 3D de prédios)" }
        panel.addView(stopCheck)
        panel.addView(crossCheck)
        panel.addView(button("Calcular plano") { computePlan(showErrors = true) })
        planText = text("Marque a área e toque em Calcular plano.", 13f)
        panel.addView(planText)

        panel.addView(title("3. Voo"))
        startButton = button("INICIAR MISSÃO") { startMission(fromResume = false) }.apply {
            setBackgroundColor(Color.rgb(46, 125, 50)); setTextColor(Color.WHITE)
        }
        resumeButton = button("Retomar missão") { startMission(fromResume = true) }
        panel.addView(row(startButton, resumeButton))
        simButton = button("Simulador (sem hélices)") { toggleSimulator() }
        testButton = button("Teste de direção (15 m)") { startDirectionTest() }
        panel.addView(row(simButton, testButton))
        pauseButton = button("PAUSAR") { runner.pause() }
        continueButton = button("CONTINUAR") { runner.resume() }
        panel.addView(row(pauseButton, continueButton))
        manualButton = button("ASSUMIR CONTROLE") { runner.takeManual() }.apply {
            setBackgroundColor(Color.rgb(239, 108, 0)); setTextColor(Color.WHITE)
        }
        homeButton = button("VOLTAR PARA CASA") { confirmGoHome() }.apply {
            setBackgroundColor(Color.rgb(198, 40, 40)); setTextColor(Color.WHITE)
        }
        panel.addView(row(manualButton, homeButton))
        missionText = text("", 14f).apply { setTypeface(typeface, Typeface.BOLD) }
        panel.addView(missionText)

        val scroll = ScrollView(this).apply { addView(panel) }
        root.addView(scroll, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        return root
    }

    private fun title(s: String) = TextView(this).apply {
        text = s
        textSize = 15f
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(10), 0, dp(4))
        setTextColor(Color.BLACK)
    }

    private fun text(s: String, size: Float) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(Color.DKGRAY)
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        setAllCaps(false)
        setOnClickListener { onClick() }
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

    // ------------------------------------------------------------------ área

    private fun toggleTap() {
        tapToAdd = !tapToAdd
        tapButton.text = if (tapToAdd) "Tocar no mapa: LIGADO" else "Tocar no mapa: desligado"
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
                polygon.clear()
                polygon.addAll(pts)
                areaChanged()
                polygon.firstOrNull()?.let { map.controller.animateTo(GeoPoint(it.lat, it.lon)) }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun layerLabel() = if (storage.useSatellite()) "Mapa: satélite (tocar para ruas)" else "Mapa: ruas (tocar para satélite)"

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

    private fun describe(p: MissionPlan) = buildString {
        append(String.format(Locale.US, "Área: %.0f m²\n", p.areaM2))
        append("Linhas: ${p.lineCount}  ·  Fotos: ${p.photoCount}\n")
        append(String.format(Locale.US, "Distância entre linhas: %.1f m · entre fotos: %.1f m\n", p.lineSpacingM, p.photoSpacingM))
        append(String.format(Locale.US, "Cada foto cobre %.0f × %.0f m no chão\n", p.footprintWidthM, p.footprintHeightM))
        append(String.format(Locale.US, "Detalhe (GSD): %.2f cm por pixel\n", p.gsdCmPerPx))
        append(String.format(Locale.US, "Percurso: %.0f m a %.1f m/s\n", p.pathLengthM, p.effectiveSpeedMps))
        append("Tempo estimado: ${GridPlanner.formatDuration(p.estimatedFlightTimeS)}")
    }

    /** Uma "assinatura" do plano: se a área ou os ajustes mudarem, a retomada volta ao início. */
    private fun planKey(p: MissionPlan): String {
        val a = p.points.first().pos
        val b = p.points.last().pos
        return "${p.points.size}|${a.lat}|${a.lon}|${b.lat}|${b.lon}|${p.params.altitudeM}"
    }

    // ------------------------------------------------------------------ voo

    private fun startMission(fromResume: Boolean) {
        if (runner.isActive) {
            toast("Já existe uma missão em andamento.")
            return
        }
        val p = computePlan(showErrors = true) ?: run {
            toast("Corrija o plano primeiro.")
            return
        }
        val startIndex = if (fromResume) storage.loadResume(planKey(p)) else 0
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
        val msg = buildString {
            if (fromResume) append("Retomando da foto ${startIndex + 1} de ${p.points.size}.\n\n")
            append(describe(p))
            append("\n\nAntes de começar:\n")
            check.warnings.forEach { append("\n• ").append(it) }
            append("\n\n• Fique longe de pessoas, animais e veículos, e mantenha o drone sempre à vista.")
            append("\n• Ao terminar, o drone volta para casa e pousa sozinho.")
        }
        val confirm = CheckBox(this).apply { text = "Conferi a área e os itens acima" }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(TextView(this@MainActivity).apply { text = msg; textSize = 13f })
            addView(confirm)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (link.telemetry.isFlying) "Começar a missão?" else "Decolar e começar a missão?")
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
                storage.saveResume(startIndex, planKey(p))
                runner.start(p, startIndex)
            }
        }
        dialog.show()
    }

    private fun loggedInDji(): Boolean = runCatching {
        UserAccountManager.getInstance().loginInfo.loginState == LoginState.LOGGED_IN
    }.getOrDefault(false)

    /** Abre a tela de login da própria DJI. O app não vê a senha. */
    private fun loginDji() {
        runCatching {
            UserAccountManager.getInstance().logInDJIUserAccount(this, false, object : dji.v5.common.callback.CommonCallbacks.CompletionCallback {
                override fun onSuccess() = toast("Conta DJI conectada.")
                override fun onFailure(error: dji.v5.common.error.IDJIError) = toast("Login na DJI não concluído: ${DroneLink.describe(error)}")
            })
        }.onFailure { toast("Não foi possível abrir o login da DJI: ${it.message}") }
    }

    /** Liga ou desliga o simulador da DJI (o drone fica no chão, motores podem girar: sem hélices!). */
    private fun toggleSimulator() {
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
            .setMessage("No simulador o drone não sai do chão, mas os motores podem girar.\n\nTIRE AS HÉLICES antes de continuar.\n\nO drone simulado começa no primeiro canto da área.")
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

    private fun confirmGoHome() {
        AlertDialog.Builder(this)
            .setMessage("Voltar para o ponto de decolagem e pousar? O app guarda onde a missão parou.")
            .setPositiveButton("Voltar para casa") { _, _ -> runner.goHome() }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // ------------------------------------------------------------------ callbacks da missão

    override fun onAlert(message: String) {
        ui.post {
            AlertDialog.Builder(this).setMessage(message).setPositiveButton("OK", null).show()
        }
    }

    override fun onResumeIndexChanged(index: Int) {
        // Só a missão de mapeamento guarda ponto de retomada (o teste de direção não).
        val p = runner.core.plan ?: return
        if (p.endWithReturnHome) storage.saveResume(index, planKey(p))
    }

    // ------------------------------------------------------------------ atualização da tela

    private val refresher = object : Runnable {
        override fun run() {
            runCatching { refreshStatus() }
            ui.postDelayed(this, 500)
        }
    }

    private fun refreshStatus() {
        val t = link.telemetry
        val sdk = when {
            SdkState.registered -> "app liberado pela DJI"
            SdkState.registerError != null -> "app NÃO liberado: ${SdkState.registerError}"
            else -> "liberando o app na DJI..."
        }
        if (!SdkState.registered && SdkState.registerError != null) (application as? MapeadorApp)?.retryRegister()
        val sim = link.isSimulatorOn()
        simButton.text = if (sim) "Desligar simulador" else "Simulador (sem hélices)"
        statusText.text = buildString {
            if (sim) append("*** SIMULADOR LIGADO: o drone não voa ***\n")
            append("SDK: $sdk\n")
            append(if (loggedInDji()) "Conta DJI: conectada\n" else "Conta DJI: NÃO conectada (o drone pode ficar limitado a 30 m)\n")
            append(if (t.connected) "Drone conectado" else "Drone desconectado")
            append(" · GPS: ${t.gpsSatellites} sat., nível ${t.gpsLevelNumber()}\n")
            append("Bateria: ${t.batteryPercent?.let { "$it%" } ?: "-"}")
            append(" · Altura: ${t.altitudeM?.let { String.format(Locale.US, "%.1f m", it) } ?: "-"}")
            append(" · ${if (t.isFlying) "voando" else "no chão"}")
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

        val s = runner.core.status()
        val active = runner.isActive
        missionText.text = if (s.phase == MissionCore.Phase.IDLE) "" else buildString {
            append("${s.planName}: ${s.phase.label}")
            if (s.total > 0) {
                append("\nPonto ${s.index + 1} de ${s.total} · linha ${s.line} de ${s.lineCount}")
                append("\nFotos: ${s.photosOk} feitas")
                if (s.photosFailed > 0) append(", ${s.photosFailed} falharam")
                s.distToTargetM?.let { append(String.format(Locale.US, "\nFaltam %.0f m até o ponto", it)) }
            }
        }
        startButton.isEnabled = !active
        resumeButton.isEnabled = !active
        testButton.isEnabled = !active
        simButton.isEnabled = !active && !t.isFlying
        pauseButton.isEnabled = active && runner.phase != MissionCore.Phase.PAUSED && runner.phase != MissionCore.Phase.MANUAL
        continueButton.isEnabled = runner.phase == MissionCore.Phase.PAUSED || runner.phase == MissionCore.Phase.MANUAL
        manualButton.isEnabled = active
        homeButton.isEnabled = t.isFlying
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
