package com.mapeador.mini3.drone

import android.os.Handler
import android.os.Looper
import android.util.Log
import com.mapeador.mini3.SdkState
import com.mapeador.mini3.core.DroneState
import com.mapeador.mini3.core.LatLon
import dji.sdk.keyvalue.key.BatteryKey
import dji.sdk.keyvalue.key.CameraKey
import dji.sdk.keyvalue.key.DJIKey
import dji.sdk.keyvalue.key.DJIKeyInfo
import dji.sdk.keyvalue.key.FlightControllerKey
import dji.sdk.keyvalue.key.GimbalKey
import dji.sdk.keyvalue.key.KeyTools
import dji.sdk.keyvalue.value.camera.CameraExposureCompensation
import dji.sdk.keyvalue.value.camera.CameraExposureMode
import dji.sdk.keyvalue.value.camera.CameraFocusMode
import dji.sdk.keyvalue.value.camera.CameraMode
import dji.sdk.keyvalue.value.camera.CameraSDCardState
import dji.sdk.keyvalue.value.camera.CameraWhiteBalanceInfo
import dji.sdk.keyvalue.value.camera.CameraWhiteBalanceMode
import dji.sdk.keyvalue.value.camera.PhotoFileFormat
import dji.sdk.keyvalue.value.camera.PhotoRatio
import dji.sdk.keyvalue.value.common.ComponentIndexType
import dji.sdk.keyvalue.value.common.EmptyMsg
import dji.sdk.keyvalue.value.common.LocationCoordinate2D
import dji.sdk.keyvalue.value.flightcontroller.FlightControlAuthority
import dji.sdk.keyvalue.value.flightcontroller.FlightControlAuthorityChangeReason
import dji.sdk.keyvalue.value.flightcontroller.FlightCoordinateSystem
import dji.sdk.keyvalue.value.flightcontroller.GPSSignalLevel
import dji.sdk.keyvalue.value.flightcontroller.RollPitchControlMode
import dji.sdk.keyvalue.value.flightcontroller.VerticalControlMode
import dji.sdk.keyvalue.value.flightcontroller.VirtualStickFlightControlParam
import dji.sdk.keyvalue.value.flightcontroller.YawControlMode
import dji.sdk.keyvalue.value.gimbal.GimbalAngleRotation
import dji.sdk.keyvalue.value.gimbal.GimbalAngleRotationMode
import dji.v5.common.callback.CommonCallbacks
import dji.v5.common.error.IDJIError
import dji.v5.manager.KeyManager
import dji.v5.manager.aircraft.virtualstick.VirtualStickManager
import dji.v5.manager.aircraft.virtualstick.VirtualStickState
import dji.v5.manager.aircraft.virtualstick.VirtualStickStateListener
import dji.v5.manager.aircraft.simulator.InitializationSettings
import dji.v5.manager.aircraft.simulator.SimulatorManager

/** Últimos valores lidos do drone. Atualizado pelos "listeners" da DJI. */
class Telemetry {
    @Volatile var connected = false
    @Volatile var location: LatLon? = null
    /** Altura acima do ponto de decolagem (m). */
    @Volatile var altitudeM: Double? = null
    /** Rumo do nariz (graus, -180..180, 0 = norte). */
    @Volatile var headingDeg: Double? = null
    @Volatile var gpsSatellites: Int = 0
    @Volatile var gpsLevel: GPSSignalLevel? = null
    @Volatile var batteryPercent: Int? = null
    @Volatile var batteryNeededToGoHome: Int? = null
    @Volatile var lowBatteryWarning = false
    @Volatile var isFlying = false
    @Volatile var motorsOn = false
    @Volatile var home: LatLon? = null
    @Volatile var goHomeHeightM: Int? = null
    /** Limite de altura configurado no drone (m). */
    @Volatile var heightLimitM: Int? = null
    @Volatile var virtualStickEnabled = false
    @Volatile var virtualStickAdvanced = false
    @Volatile var authority: FlightControlAuthority? = null
    @Volatile var lastAuthorityChange: FlightControlAuthorityChangeReason? = null
    /** Cartão de memória do drone. */
    @Volatile var sdCardState: CameraSDCardState? = null
    @Volatile var sdAvailablePhotos: Int? = null
    @Volatile var isShootingPhoto = false

    /** Nível do GPS em número (0 a 5). */
    fun gpsLevelNumber(): Int = when (gpsLevel) {
        GPSSignalLevel.LEVEL_1 -> 1
        GPSSignalLevel.LEVEL_2 -> 2
        GPSSignalLevel.LEVEL_3 -> 3
        GPSSignalLevel.LEVEL_4 -> 4
        GPSSignalLevel.LEVEL_5, GPSSignalLevel.LEVEL_10 -> 5
        else -> 0
    }
}

/**
 * Toda a conversa com o SDK da DJI fica aqui: leitura de telemetria, decolagem, retorno,
 * câmera, gimbal e "virtual stick". O resto do app não chama o SDK diretamente.
 */
class DroneLink {

    val telemetry = Telemetry()
    private val keyManager: KeyManager get() = KeyManager.getInstance()
    private val vs get() = VirtualStickManager.getInstance()
    private val holder = Any()
    private val main = Handler(Looper.getMainLooper())
    private var started = false

    private val vsListener = object : VirtualStickStateListener {
        override fun onVirtualStickStateUpdate(stickState: VirtualStickState) {
            telemetry.virtualStickEnabled = stickState.isVirtualStickEnable
            telemetry.virtualStickAdvanced = stickState.isVirtualStickAdvancedModeEnabled
            telemetry.authority = stickState.currentFlightControlAuthorityOwner
        }

        override fun onChangeReasonUpdate(reason: FlightControlAuthorityChangeReason) {
            telemetry.lastAuthorityChange = reason
            Log.i(TAG, "authority change reason=$reason")
        }
    }

    fun start() {
        if (started) return
        started = true
        listen(FlightControllerKey.KeyConnection) { telemetry.connected = it == true }
        listen(FlightControllerKey.KeyAircraftLocation3D) { loc ->
            val lat = loc?.latitude
            val lon = loc?.longitude
            telemetry.location = if (lat != null && lon != null) LatLon(lat, lon).takeIf { it.isValid() } else null
        }
        listen(FlightControllerKey.KeyAltitude) { telemetry.altitudeM = it }
        listen(FlightControllerKey.KeyCompassHeading) { telemetry.headingDeg = it }
        listen(FlightControllerKey.KeyGPSSatelliteCount) { telemetry.gpsSatellites = it ?: 0 }
        listen(FlightControllerKey.KeyGPSSignalLevel) { telemetry.gpsLevel = it }
        listen(FlightControllerKey.KeyIsFlying) { telemetry.isFlying = it == true }
        listen(FlightControllerKey.KeyAreMotorsOn) { telemetry.motorsOn = it == true }
        listen(FlightControllerKey.KeyIsLowBatteryWarning) { telemetry.lowBatteryWarning = it == true }
        listen(FlightControllerKey.KeyBatteryPercentNeededToGoHome) { telemetry.batteryNeededToGoHome = it }
        listen(FlightControllerKey.KeyGoHomeHeight) { telemetry.goHomeHeightM = it }
        listen(FlightControllerKey.KeyHeightLimit) { telemetry.heightLimitM = it }
        listen(FlightControllerKey.KeyHomeLocation) { h ->
            val lat = h?.latitude
            val lon = h?.longitude
            telemetry.home = if (lat != null && lon != null) LatLon(lat, lon).takeIf { it.isValid() } else null
        }
        listen(BatteryKey.KeyChargeRemainingInPercent) { telemetry.batteryPercent = it }
        listenCam(CameraKey.KeyCameraSDCardState) { telemetry.sdCardState = it }
        listenCam(CameraKey.KeySDCardAvailablePhotoCount) { telemetry.sdAvailablePhotos = it }
        listenCam(CameraKey.KeyIsShootingPhoto) { telemetry.isShootingPhoto = it == true }
        runCatching { vs.setVirtualStickStateListener(vsListener) }
            .onFailure { Log.e(TAG, "virtual stick listener: ${it.message}") }
    }

    fun stop() {
        if (!started) return
        started = false
        runCatching { keyManager.cancelListen(holder) }
        runCatching { vs.removeVirtualStickStateListener(vsListener) }
    }

    private fun <T> listen(info: DJIKeyInfo<T>, onValue: (T?) -> Unit) {
        runCatching {
            val key: DJIKey<T> = KeyTools.createKey(info)
            // true = entrega o valor atual logo ao registrar
            keyManager.listen(key, holder, true) { _, newValue -> onValue(newValue) }
        }.onFailure { Log.e(TAG, "listen ${info}: ${it.message}") }
    }

    private fun <T> listenCam(info: DJIKeyInfo<T>, onValue: (T?) -> Unit) {
        runCatching {
            val key: DJIKey<T> = KeyTools.createKey(info, ComponentIndexType.LEFT_OR_MAIN)
            keyManager.listen(key, holder, true) { _, newValue -> onValue(newValue) }
        }.onFailure { Log.e(TAG, "listen ${info}: ${it.message}") }
    }

    /** Retrato do estado atual para a lógica da missão. */
    fun snapshot(): DroneState = DroneState(
        connected = telemetry.connected,
        location = telemetry.location,
        altitudeM = telemetry.altitudeM,
        headingDeg = telemetry.headingDeg,
        gpsSatellites = telemetry.gpsSatellites,
        gpsLevel = telemetry.gpsLevelNumber(),
        batteryPercent = telemetry.batteryPercent,
        batteryNeededToGoHome = telemetry.batteryNeededToGoHome,
        lowBatteryWarning = telemetry.lowBatteryWarning,
        isFlying = telemetry.isFlying,
        home = telemetry.home,
        heightLimitM = telemetry.heightLimitM,
        goHomeHeightM = telemetry.goHomeHeightM,
        virtualStickEnabled = telemetry.virtualStickEnabled,
        sdkRegistered = SdkState.registered,
        simulator = isSimulatorOn(),
        djiAccountLoggedIn = runCatching {
            dji.v5.manager.account.UserAccountManager.getInstance().loginInfo.loginState ==
                dji.v5.manager.account.LoginState.LOGGED_IN
        }.getOrDefault(false),
    )

    // ---------- Simulador da DJI (drone parado, sem hélices) ----------

    fun isSimulatorOn(): Boolean = runCatching { SimulatorManager.getInstance().isSimulatorEnabled }.getOrDefault(false)

    /** Liga o simulador da DJI no ponto indicado, com 15 satélites de GPS simulados. */
    fun startSimulator(at: LatLon, done: (String?) -> Unit) {
        runCatching {
            val settings = InitializationSettings.createInstance(LocationCoordinate2D(at.lat, at.lon), 15)
            SimulatorManager.getInstance().enableSimulator(settings, cb(done))
        }.onFailure { post { done(it.message ?: "o simulador não ligou") } }
    }

    fun stopSimulator(done: (String?) -> Unit) {
        runCatching { SimulatorManager.getInstance().disableSimulator(cb(done)) }
            .onFailure { post { done(it.message ?: "o simulador não desligou") } }
    }

    // ---------- Ações ----------

    fun takeOff(done: (String?) -> Unit) = action(FlightControllerKey.KeyStartTakeoff, done)

    fun startGoHome(done: (String?) -> Unit) = action(FlightControllerKey.KeyStartGoHome, done)

    fun stopGoHome(done: (String?) -> Unit) = action(FlightControllerKey.KeyStopGoHome, done)

    fun startLanding(done: (String?) -> Unit) = action(FlightControllerKey.KeyStartAutoLanding, done)

    fun shootPhoto(done: (String?) -> Unit) {
        runCatching {
            val key = KeyTools.createKey(CameraKey.KeyStartShootPhoto, ComponentIndexType.LEFT_OR_MAIN)
            keyManager.performAction(key, cbParam(done))
        }.onFailure { post { done(it.message ?: "erro ao fotografar") } }
    }

    /** Modo foto: 12 MP (normal) ou 48 MP (alta resolução). */
    fun setPhotoMode(highRes: Boolean, done: (String?) -> Unit) {
        setCam(CameraKey.KeyCameraMode, if (highRes) CameraMode.PHOTO_HIGH_RESOLUTION else CameraMode.PHOTO_NORMAL, done)
    }

    private fun <T> setCam(info: DJIKeyInfo<T>, value: T, done: (String?) -> Unit) {
        runCatching {
            val key: DJIKey<T> = KeyTools.createKey(info, ComponentIndexType.LEFT_OR_MAIN)
            keyManager.setValue(key, value, cb(done))
        }.onFailure { post { done(it.message ?: "não aceito") } }
    }

    /**
     * Ajuste automático da câmera para mapeamento, item por item. Cada item que a câmera do
     * Mini 3 não aceitar é anotado e o resto continua. No fim chama [done] com o relatório
     * (linhas que começam com "OK" ou "Não").
     *
     * - modo foto 12 ou 48 MP, proporção 4:3 e arquivo JPEG (o que a fotogrametria usa);
     * - exposição automática com -0,3 EV, para não "estourar" telhados claros e de metal;
     * - balanço de branco fixo em "sol", para as fotos terem a mesma cor entre si;
     * - foco automático (no alto ele fica no infinito);
     * - câmera apontada reto para baixo (-90°).
     */
    fun setupCameraForMapping(highRes: Boolean, done: (List<String>) -> Unit) {
        val report = ArrayList<String>()
        fun step(label: String, f: ((String?) -> Unit) -> Unit) = label to f
        val steps = listOf(
            step((if (highRes) "Modo foto 48 MP" else "Modo foto 12 MP")) { cb -> setPhotoMode(highRes, cb) },
            step("Proporção 4:3") { cb -> setCam(CameraKey.KeyPhotoRatio, PhotoRatio.RATIO_4COLON3, cb) },
            step("Arquivo JPEG") { cb -> setCam(CameraKey.KeyPhotoFileFormat, PhotoFileFormat.JPEG, cb) },
            step("Exposição automática") { cb -> setCam(CameraKey.KeyExposureMode, CameraExposureMode.PROGRAM, cb) },
            step("Compensação -0,3 EV") { cb -> setCam(CameraKey.KeyExposureCompensation, CameraExposureCompensation.NEG_0P3EV, cb) },
            step("Balanço de branco fixo (sol)") { cb ->
                setCam(CameraKey.KeyWhiteBalance, CameraWhiteBalanceInfo(CameraWhiteBalanceMode.SUNNY, 0), cb)
            },
            step("Foco automático") { cb -> setCam(CameraKey.KeyCameraFocusMode, CameraFocusMode.AF, cb) },
            step("Câmera para baixo (-90°)") { cb -> setGimbalPitch(-90.0, cb) },
        )
        fun run(i: Int) {
            if (i >= steps.size) {
                done(report)
                return
            }
            val (label, step) = steps[i]
            step { err ->
                report += if (err == null) "OK  $label" else "Não  $label: $err"
                run(i + 1)
            }
        }
        post { run(0) }
    }

    /** Aponta a câmera: -90 = reto para baixo. */
    fun setGimbalPitch(pitchDeg: Double, done: (String?) -> Unit) {
        runCatching {
            val rot = GimbalAngleRotation().apply {
                mode = GimbalAngleRotationMode.ABSOLUTE_ANGLE
                pitch = pitchDeg
                roll = 0.0
                yaw = 0.0
                pitchIgnored = false
                rollIgnored = true
                yawIgnored = true
                duration = 1.0
            }
            val key = KeyTools.createKey(GimbalKey.KeyRotateByAngle, ComponentIndexType.LEFT_OR_MAIN)
            keyManager.performAction(key, rot, cbParam(done))
        }.onFailure { post { done(it.message ?: "erro no gimbal") } }
    }

    // ---------- Virtual stick ----------

    fun enableVirtualStick(done: (String?) -> Unit) {
        runCatching { vs.enableVirtualStick(cb(done)) }
            .onFailure { post { done(it.message ?: "erro ao assumir o voo") } }
    }

    fun disableVirtualStick(done: (String?) -> Unit = {}) {
        runCatching {
            sendHover(null, null)
            vs.setVirtualStickAdvancedModeEnabled(false)
            vs.disableVirtualStick(cb(done))
        }.onFailure { post { done(it.message ?: "erro ao devolver o controle") } }
    }

    fun setAdvancedMode(enabled: Boolean) {
        runCatching { vs.setVirtualStickAdvancedModeEnabled(enabled) }
            .onFailure { Log.e(TAG, "advanced mode: ${it.message}") }
    }

    /**
     * Um comando de voo. Precisa ser repetido de 5 a 25 vezes por segundo; se parar de chegar,
     * o drone para e fica pairando.
     *
     * - forwardMps: velocidade para a frente, no eixo do próprio drone (pitch em BODY);
     * - yawDeg: rumo absoluto do nariz (0 = norte);
     * - altitudeM: altura alvo acima do ponto de decolagem (modo POSITION).
     */
    fun sendFlight(forwardMps: Double, yawDeg: Double, altitudeM: Double) {
        val param = VirtualStickFlightControlParam().apply {
            rollPitchControlMode = RollPitchControlMode.VELOCITY
            rollPitchCoordinateSystem = FlightCoordinateSystem.BODY
            yawControlMode = YawControlMode.ANGLE
            verticalControlMode = VerticalControlMode.POSITION
            pitch = forwardMps
            roll = 0.0
            yaw = yawDeg
            verticalThrottle = altitudeM
        }
        vs.sendVirtualStickAdvancedParam(param)
    }

    /** Fica parado no lugar. Se souber a altura e o rumo, mantém os dois. */
    fun sendHover(yawDeg: Double?, altitudeM: Double?) {
        val param = VirtualStickFlightControlParam().apply {
            rollPitchControlMode = RollPitchControlMode.VELOCITY
            rollPitchCoordinateSystem = FlightCoordinateSystem.BODY
            pitch = 0.0
            roll = 0.0
            if (yawDeg != null) {
                yawControlMode = YawControlMode.ANGLE
                yaw = yawDeg
            } else {
                yawControlMode = YawControlMode.ANGULAR_VELOCITY
                yaw = 0.0
            }
            if (altitudeM != null) {
                verticalControlMode = VerticalControlMode.POSITION
                verticalThrottle = altitudeM
            } else {
                verticalControlMode = VerticalControlMode.VELOCITY
                verticalThrottle = 0.0
            }
        }
        runCatching { vs.sendVirtualStickAdvancedParam(param) }
    }

    // ---------- utilidades ----------

    private fun action(info: dji.sdk.keyvalue.key.DJIActionKeyInfo<EmptyMsg, EmptyMsg>, done: (String?) -> Unit) {
        runCatching {
            keyManager.performAction(KeyTools.createKey(info), cbParam(done))
        }.onFailure { post { done(it.message ?: "erro") } }
    }

    private fun cb(done: (String?) -> Unit) = object : CommonCallbacks.CompletionCallback {
        override fun onSuccess() = post { done(null) }
        override fun onFailure(error: IDJIError) = post { done(describe(error)) }
    }

    private fun cbParam(done: (String?) -> Unit) = object : CommonCallbacks.CompletionCallbackWithParam<EmptyMsg> {
        override fun onSuccess(t: EmptyMsg?) = post { done(null) }
        override fun onFailure(error: IDJIError) = post { done(describe(error)) }
    }

    private fun post(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    companion object {
        const val TAG = "DroneLink"
        fun describe(e: IDJIError): String {
            val d = e.description()
            val h = e.hint()
            return listOfNotNull(d?.takeIf { it.isNotBlank() }, h?.takeIf { it.isNotBlank() }, e.errorCode())
                .joinToString(" · ")
        }
    }
}
