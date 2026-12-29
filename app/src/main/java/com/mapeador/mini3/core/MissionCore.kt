package com.mapeador.mini3.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** O que o app sabe do drone num instante. Montado a partir da telemetria da DJI. */
data class DroneState(
    val connected: Boolean = false,
    val location: LatLon? = null,
    /** Altura acima do ponto de decolagem (m). */
    val altitudeM: Double? = null,
    /** Rumo do nariz (graus, -180..180, 0 = norte). */
    val headingDeg: Double? = null,
    val gpsSatellites: Int = 0,
    /** Nível do sinal de GPS, de 0 a 5. */
    val gpsLevel: Int = 0,
    val batteryPercent: Int? = null,
    val batteryNeededToGoHome: Int? = null,
    val lowBatteryWarning: Boolean = false,
    val isFlying: Boolean = false,
    val home: LatLon? = null,
    val heightLimitM: Int? = null,
    val goHomeHeightM: Int? = null,
    val virtualStickEnabled: Boolean = false,
    val sdkRegistered: Boolean = true,
    val simulator: Boolean = false,
    /** Conectado à conta DJI (sem isso, o drone pode ficar limitado a 30 m de altura). */
    val djiAccountLoggedIn: Boolean = true,
)

/** Pedidos da missão para o drone. Quem executa é o MissionRunner (com o SDK da DJI). */
sealed class DroneCmd {
    /** Anda para a frente (m/s), com o nariz no rumo yawDeg e na altura altitudeM. */
    data class Fly(val forwardMps: Double, val yawDeg: Double, val altitudeM: Double) : DroneCmd()
    /** Fica parado no lugar. */
    data class Hover(val yawDeg: Double?, val altitudeM: Double?) : DroneCmd()
    object TakeOff : DroneCmd()
    object EnableStick : DroneCmd()
    /** Devolve o controle ao controle remoto (o drone fica pairando). */
    object ReleaseStick : DroneCmd()
    /** Devolve o controle e aciona o retorno para casa do próprio drone. */
    object ReturnHome : DroneCmd()
    object ShootPhoto : DroneCmd()
    /** Modo foto e câmera apontada para baixo. */
    object PrepareCamera : DroneCmd()
    /** Inclina a câmera (-90 = reto para baixo). */
    data class Gimbal(val pitchDeg: Double) : DroneCmd()
}

interface MissionSink {
    fun send(cmd: DroneCmd)
    fun alert(message: String)
    /** Próximo ponto da missão, para retomar depois. */
    fun resumeIndex(index: Int)
    fun log(line: String)
}

/**
 * Toda a lógica da missão, sem depender do Android nem da DJI, para poder ser testada com um
 * drone simulado. O laço do app chama [tick] 10 vezes por segundo.
 */
class MissionCore(private val sink: MissionSink) {

    enum class Phase(val label: String) {
        IDLE("Parado"),
        TAKING_OFF("Decolando"),
        ENABLING("Assumindo o voo"),
        CLIMBING("Indo para a altura da missão"),
        AIMING_CAMERA("Apontando a câmera para baixo"),
        NAVIGATING("Indo para o próximo ponto"),
        SETTLING("Estabilizando para a foto"),
        SHOOTING("Fotografando"),
        PAUSED("Pausado (pairando)"),
        MANUAL("Controle com você"),
        RETURNING("Voltando para casa"),
        FINISHED("Terminado"),
        ABORTED("Missão interrompida"),
    }

    data class Status(
        val phase: Phase,
        val index: Int,
        val total: Int,
        val line: Int,
        val lineCount: Int,
        val photosOk: Int,
        val photosFailed: Int,
        val distToTargetM: Double?,
        val planName: String,
    )

    data class Preflight(val errors: List<String>, val warnings: List<String>)

    var phase = Phase.IDLE
        private set
    var plan: MissionPlan? = null
        private set
    var index = 0
        private set
    var photosOk = 0
        private set
    var photosFailed = 0
        private set

    private var nowMs = 0L
    private var phaseStartMs = 0L
    private var holdYaw: Double? = null
    /** Inclinação atual da câmera, como o app pediu por último. */
    private var gimbalPitch = NADIR_DEG
    /** Espera a mais antes da foto quando a câmera precisou se mexer. */
    private var settleExtraMs = 0L
    private var segFrom: LatLon? = null
    private var segStartDist = 0.0
    private var segStartMs = 0L
    private var awaitingShot = false
    private var shotDoneMs = 0L
    private var shotRetries = 0
    private var retryShotAtMs = 0L
    private var cameraReady = false
    private var gpsBadSinceMs = 0L
    private var stickLostSinceMs = 0L
    private var altOffSinceMs = 0L
    private var lastDist: Double? = null

    val isActive: Boolean
        get() = phase !in setOf(Phase.IDLE, Phase.FINISHED, Phase.ABORTED, Phase.RETURNING)

    /** Fases em que o app está pilotando e precisa mandar comandos. */
    private val stickPhases = setOf(
        Phase.CLIMBING, Phase.AIMING_CAMERA, Phase.NAVIGATING, Phase.SETTLING, Phase.SHOOTING, Phase.PAUSED,
    )

    fun status(): Status {
        val p = plan
        return Status(
            phase = phase,
            index = index,
            total = p?.points?.size ?: 0,
            line = p?.points?.getOrNull(index)?.line ?: 0,
            lineCount = p?.lineCount ?: 0,
            photosOk = photosOk,
            photosFailed = photosFailed,
            distToTargetM = lastDist,
            planName = p?.name ?: "",
        )
    }

    // ================================================================== checagem antes do voo

    fun preflight(p: MissionPlan, startIndex: Int, s: DroneState): Preflight {
        val errors = ArrayList<String>()
        val warnings = ArrayList<String>()
        if (!s.sdkRegistered) errors += "O app ainda não foi liberado pela DJI. Confira a internet do celular e a chave do app."
        if (!s.connected) errors += "O drone não está conectado ao controle e ao celular."
        val loc = s.location
        if (loc == null) errors += "O app ainda não recebeu a posição do drone."
        if (s.headingDeg == null) errors += "O app ainda não recebeu a bússola do drone."
        if (s.gpsSatellites < MIN_SATELLITES || s.gpsLevel < MIN_GPS_LEVEL) {
            errors += "GPS fraco: ${s.gpsSatellites} satélites, nível ${s.gpsLevel}. Espere chegar a pelo menos $MIN_SATELLITES satélites e nível $MIN_GPS_LEVEL."
        }
        val bat = s.batteryPercent
        if (bat == null) errors += "O app ainda não recebeu a carga da bateria."
        else if (bat < MIN_BATTERY_TO_START) errors += "Bateria em $bat%. Para começar, ela precisa estar com pelo menos $MIN_BATTERY_TO_START%."
        val alt = p.params.altitudeM
        if (alt > GridPlanner.MAX_ALTITUDE_M) errors += "A altura passa de ${GridPlanner.MAX_ALTITUDE_M.toInt()} m."
        s.heightLimitM?.let { lim ->
            if (alt > lim) errors += "A altura da missão (${alt.toInt()} m) passa do limite de altura configurado no drone ($lim m)."
        }
        if (s.isFlying && s.home == null) errors += "O ponto de retorno (home) não foi gravado."
        if (startIndex !in p.points.indices) errors += "O ponto de retomada não existe neste plano."
        if (loc != null) {
            p.points.getOrNull(startIndex)?.pos?.let { first ->
                val d = Geo.distanceM(loc, first)
                if (d > MAX_DIST_TO_START_M) {
                    errors += "O primeiro ponto está a ${d.toInt()} m do drone. Leve o drone para perto da área (até ${MAX_DIST_TO_START_M.toInt()} m)."
                }
            }
            val ref = s.home ?: loc
            val far = p.points.maxOf { Geo.distanceM(ref, it.pos) }
            if (far > MAX_DIST_FROM_HOME_M) {
                errors += "Parte da área fica a ${far.toInt()} m do ponto de decolagem. O limite deste app é ${MAX_DIST_FROM_HOME_M.toInt()} m."
            }
        }

        if (!s.djiAccountLoggedIn && !s.simulator && alt > 30) {
            warnings += "Você não entrou na conta DJI. Sem ela, o drone pode ficar preso a 30 m de altura; se isso acontecer, o app pausa a missão na subida."
        }
        if (s.simulator) warnings += "SIMULADOR LIGADO: o drone não sai do chão. Confirme que as hélices estão FORA."
        val remaining = p.points.size - startIndex
        val estS = p.estimatedFlightTimeS * remaining / max(1, p.points.size)
        if (estS > 20 * 60) {
            warnings += "O voo leva cerca de ${GridPlanner.formatDuration(estS)}. Talvez precise trocar a bateria; o app guarda onde parou."
        }
        s.goHomeHeightM?.let { h ->
            warnings += "A altura de retorno (RTH) configurada no drone é $h m. Ela precisa ficar acima de prédios, árvores e postes da área."
        }
        warnings += "O Mini 3 não tem sensores de obstáculo para a frente ou para os lados. A altura de ${alt.toInt()} m precisa ficar acima de tudo na área."
        warnings += "Decole longe de telhas e estruturas de metal, que confundem a bússola."
        warnings += "Deixe a chave do controle em N. Para pegar o controle a qualquer momento: mude a chave para C ou S, ou toque em ASSUMIR CONTROLE. Mexer só nos sticks NÃO devolve o controle."
        return Preflight(errors, warnings)
    }

    // ================================================================== comandos do usuário

    fun start(p: MissionPlan, startIndex: Int, s: DroneState, now: Long) {
        if (isActive) return
        nowMs = now
        plan = p
        index = startIndex.coerceIn(0, p.points.size - 1)
        photosOk = 0
        photosFailed = 0
        cameraReady = !p.points.any { it.shoot }
        gimbalPitch = NADIR_DEG
        segFrom = null
        lastDist = null
        awaitingShot = false
        retryShotAtMs = 0L
        sink.log("INICIO plano='${p.name}' pontos=${p.points.size} inicio=$index altura=${p.params.altitudeM}")
        if (s.isFlying) {
            setPhase(Phase.ENABLING)
            sink.send(DroneCmd.EnableStick)
        } else {
            setPhase(Phase.TAKING_OFF)
            sink.send(DroneCmd.TakeOff)
        }
    }

    fun pause(s: DroneState, now: Long) {
        nowMs = now
        if (phase in setOf(Phase.CLIMBING, Phase.AIMING_CAMERA, Phase.NAVIGATING, Phase.SETTLING, Phase.SHOOTING)) {
            holdYaw = s.headingDeg ?: holdYaw
            awaitingShot = false
            retryShotAtMs = 0L
            setPhase(Phase.PAUSED)
            sink.log("PAUSA idx=$index")
        }
    }

    fun resume(s: DroneState, now: Long) {
        nowMs = now
        when (phase) {
            Phase.PAUSED -> {
                segFrom = null
                setPhase(Phase.CLIMBING)
            }
            Phase.MANUAL -> {
                if (!s.isFlying) {
                    sink.alert("O drone está no chão. Use Retomar missão para decolar e continuar.")
                    return
                }
                segFrom = null
                setPhase(Phase.ENABLING)
                sink.send(DroneCmd.EnableStick)
            }
            else -> return
        }
        sink.log("CONTINUA idx=$index")
    }

    fun takeManual(reason: String?, now: Long) {
        nowMs = now
        if (phase == Phase.IDLE || phase == Phase.FINISHED || phase == Phase.MANUAL) {
            if (phase == Phase.MANUAL && reason == null) sink.send(DroneCmd.ReleaseStick)
            return
        }
        sink.send(DroneCmd.ReleaseStick)
        awaitingShot = false
        retryShotAtMs = 0L
        setPhase(Phase.MANUAL)
        sink.resumeIndex(index)
        sink.log("MANUAL idx=$index ${reason ?: "pedido pelo usuário"}")
        sink.alert(reason ?: "O controle está com você. O drone fica pairando até você mexer nos comandos.")
    }

    fun goHome(reason: String?, now: Long) {
        nowMs = now
        sink.resumeIndex(index)
        awaitingShot = false
        retryShotAtMs = 0L
        setPhase(Phase.RETURNING) // antes de tudo, para o laço parar de mandar comandos
        sink.send(DroneCmd.ReturnHome)
        sink.log("RTH idx=$index ${reason ?: ""}")
        if (reason != null) sink.alert(reason)
    }

    // ================================================================== respostas do drone

    fun onTakeOffResult(error: String?, now: Long) {
        nowMs = now
        if (error != null && phase == Phase.TAKING_OFF) abort("A decolagem não começou: $error")
    }

    fun onEnableResult(error: String?, s: DroneState, now: Long) {
        nowMs = now
        if (phase != Phase.ENABLING) return
        if (error != null) {
            setPhase(Phase.MANUAL)
            sink.alert("Não foi possível assumir o voo: $error. Confira se a chave do controle está em N e se não há zona restrita por perto.")
            return
        }
        holdYaw = s.headingDeg
        stickLostSinceMs = 0L
        setPhase(Phase.CLIMBING)
    }

    fun onReturnHomeResult(error: String?, now: Long) {
        nowMs = now
        if (error != null && phase == Phase.RETURNING) {
            setPhase(Phase.MANUAL)
            sink.alert("O retorno automático não começou ($error). Traga o drone pelo controle.")
        }
    }

    fun onCameraReady(now: Long) {
        nowMs = now
        cameraReady = true
    }

    fun onPhotoResult(error: String?, s: DroneState, now: Long) {
        nowMs = now
        val loc = s.location
        if (phase == Phase.SHOOTING && awaitingShot) {
            awaitingShot = false
            if (error == null) {
                photosOk++
                shotDoneMs = now
                sink.log("FOTO idx=$index lat=${loc?.lat} lon=${loc?.lon} alt=${s.altitudeM}")
            } else if (shotRetries < 1) {
                shotRetries++
                retryShotAtMs = now + 800
                sink.log("FOTO_FALHOU idx=$index, tentando de novo: $error")
            } else {
                photosFailed++
                shotDoneMs = now
                sink.log("FOTO_FALHOU idx=$index: $error")
            }
        } else {
            // Foto tirada andando (ou resposta atrasada): só conta.
            if (error == null) photosOk++ else photosFailed++
        }
    }

    // ================================================================== laço (10 Hz)

    fun tick(s: DroneState, now: Long) {
        nowMs = now
        val p = plan ?: return
        val elapsed = now - phaseStartMs
        val alt = p.params.altitudeM

        if (phase == Phase.TAKING_OFF) {
            if (s.isFlying && (s.altitudeM ?: 0.0) >= 0.8) {
                setPhase(Phase.ENABLING)
                sink.send(DroneCmd.EnableStick)
            } else if (elapsed > TAKEOFF_TIMEOUT_MS) {
                abort("O drone não decolou em ${TAKEOFF_TIMEOUT_MS / 1000} s.")
            }
            return
        }
        if (phase == Phase.ENABLING && elapsed > ENABLE_TIMEOUT_MS) {
            takeManual("O drone não respondeu ao pedido de controle. O controle está com você.", now)
            return
        }
        if (phase !in stickPhases) return

        // ---------- travas de segurança ----------
        if (!s.connected) {
            takeManual("O sinal com o drone caiu. Vale a configuração de perda de sinal do drone (normalmente ele volta para casa).", now)
            return
        }
        if (!s.virtualStickEnabled) {
            if (stickLostSinceMs == 0L) stickLostSinceMs = now
            if (now - stickLostSinceMs > STICK_LOST_GRACE_MS) {
                takeManual("O controle remoto retomou o voo (chave de modo, zona restrita ou o próprio drone). A missão está parada; toque em Continuar para seguir.", now)
                return
            }
        } else {
            stickLostSinceMs = 0L
        }
        if (!s.isFlying && elapsed > 3000) {
            abort("O drone pousou ou desligou os motores.")
            return
        }
        val bat = s.batteryPercent
        val need = s.batteryNeededToGoHome ?: 0
        if (bat != null && (bat <= max(MIN_BATTERY_ABSOLUTE, need + BATTERY_MARGIN) || s.lowBatteryWarning)) {
            goHome("Bateria em $bat%. Voltando para casa. Depois de trocar a bateria, use Retomar missão.", now)
            return
        }
        val gpsOk = s.gpsLevel >= MIN_GPS_LEVEL_IN_FLIGHT && s.gpsSatellites >= MIN_SATELLITES_IN_FLIGHT
        if (!gpsOk) {
            if (gpsBadSinceMs == 0L) gpsBadSinceMs = now
            if (now - gpsBadSinceMs > GPS_BAD_GRACE_MS) {
                takeManual("O GPS enfraqueceu (nível ${s.gpsLevel}, ${s.gpsSatellites} satélites). O controle voltou para você; o drone pode derivar com o vento.", now)
                return
            }
        } else {
            gpsBadSinceMs = 0L
        }
        val curAlt = s.altitudeM
        val altLimit = min(GridPlanner.MAX_ALTITUDE_M, (s.heightLimitM ?: 120).toDouble())
        if (curAlt != null && curAlt > altLimit + 5) {
            takeManual("O drone passou de ${altLimit.toInt()} m de altura. O controle voltou para você.", now)
            return
        }
        val loc = s.location
        val home = s.home
        if (loc != null && home != null && Geo.distanceM(loc, home) > MAX_DIST_FROM_HOME_M + 50) {
            goHome("O drone se afastou mais de ${MAX_DIST_FROM_HOME_M.toInt()} m da decolagem. Voltando para casa.", now)
            return
        }
        val heading = s.headingDeg
        if (loc == null || heading == null) {
            sink.send(DroneCmd.Hover(holdYaw, alt))
            return
        }
        // Altura muito diferente do pedido por muito tempo (fora a subida inicial).
        if (curAlt != null && phase != Phase.CLIMBING && abs(curAlt - alt) > ALT_ERROR_MAX_M) {
            if (altOffSinceMs == 0L) altOffSinceMs = now
            if (now - altOffSinceMs > ALT_ERROR_GRACE_MS) {
                altOffSinceMs = 0L
                pauseWithAlert("A altura do drone (${curAlt.toInt()} m) está longe da altura da missão (${alt.toInt()} m). Missão pausada.", heading)
                return
            }
        } else {
            altOffSinceMs = 0L
        }

        // ---------- fases ----------
        when (phase) {
            Phase.PAUSED -> sink.send(DroneCmd.Hover(holdYaw ?: heading, alt))

            Phase.CLIMBING -> {
                sink.send(DroneCmd.Fly(0.0, holdYaw ?: heading, alt))
                if (curAlt != null && abs(curAlt - alt) < 1.5) {
                    if (cameraReady) {
                        beginSegment(loc)
                    } else {
                        setPhase(Phase.AIMING_CAMERA)
                        sink.send(DroneCmd.PrepareCamera)
                    }
                } else if (elapsed > CLIMB_TIMEOUT_MS) {
                    pauseWithAlert("O drone não chegou à altura de ${alt.toInt()} m. Missão pausada.", heading)
                }
            }

            Phase.AIMING_CAMERA -> {
                sink.send(DroneCmd.Hover(holdYaw ?: heading, alt))
                if (cameraReady || elapsed > CAMERA_TIMEOUT_MS) {
                    cameraReady = true
                    beginSegment(loc)
                }
            }

            Phase.NAVIGATING -> navigate(p, loc, heading, alt)

            Phase.SETTLING -> {
                sink.send(DroneCmd.Hover(holdYaw, alt))
                val want = p.points[index].faceYawDeg
                val yawOk = want == null || abs(Geo.angleDiffDeg(heading, want)) < YAW_TOLERANCE_DEG || elapsed > YAW_TIMEOUT_MS
                if (elapsed >= SETTLE_MS + settleExtraMs && yawOk) {
                    setPhase(Phase.SHOOTING)
                    shotRetries = 0
                    shotDoneMs = 0L
                    requestShot()
                }
            }

            Phase.SHOOTING -> {
                sink.send(DroneCmd.Hover(holdYaw, alt))
                if (retryShotAtMs in 1..now) {
                    retryShotAtMs = 0L
                    requestShot()
                }
                if (shotDoneMs > 0 && now - shotDoneMs >= afterShotMs(p)) {
                    advance(loc)
                } else if (elapsed > SHOT_TIMEOUT_MS) {
                    photosFailed++
                    awaitingShot = false
                    sink.log("FOTO_SEM_RESPOSTA idx=$index")
                    advance(loc)
                }
            }

            else -> Unit
        }
    }

    private fun navigate(p: MissionPlan, loc: LatLon, heading: Double, alt: Double) {
        val target = p.points[index]
        val cmd = Guidance.compute(
            cur = loc,
            headingDeg = heading,
            from = segFrom,
            to = target.pos,
            cruiseMps = min(p.effectiveSpeedMps, MAX_SPEED_MPS),
            stopAtTarget = p.params.stopForPhoto || !target.shoot,
            arriveTolM = if (p.params.stopForPhoto || !target.shoot) 1.0 else 2.0,
        )
        lastDist = cmd.distToTargetM
        holdYaw = cmd.yawDeg

        // Trava: o drone se afasta do ponto em vez de se aproximar.
        val segElapsed = nowMs - segStartMs
        if (segElapsed > WRONG_WAY_CHECK_AFTER_MS && cmd.distToTargetM > segStartDist + WRONG_WAY_TOLERANCE_M) {
            takeManual("O drone está se afastando do ponto em vez de ir até ele. Missão parada por segurança.", nowMs)
            return
        }
        // Trava: saiu muito da linha.
        if (segFrom != null && abs(cmd.crossTrackM) > MAX_CROSS_TRACK_M) {
            pauseWithAlert("O drone saiu ${abs(cmd.crossTrackM).toInt()} m da linha planejada. Missão pausada; confira o vento e a bússola.", heading)
            return
        }
        // Trava: demora demais.
        val maxTime = (segStartDist / max(0.5, p.effectiveSpeedMps)) * 3000 + 30_000
        if (segElapsed > maxTime) {
            pauseWithAlert("O drone demorou demais para chegar ao ponto ${index + 1}. Missão pausada; confira o vento e o caminho.", heading)
            return
        }

        sink.send(DroneCmd.Fly(cmd.forwardMps, cmd.yawDeg, alt))

        if (cmd.arrived) {
            when {
                !target.shoot -> advance(loc)
                p.params.stopForPhoto -> enterSettling(target)
                else -> {
                    sink.send(DroneCmd.ShootPhoto)
                    sink.log("FOTO_ANDANDO idx=$index lat=${loc.lat} lon=${loc.lon}")
                    advance(loc)
                }
            }
        }
    }

    /** Parou no ponto: vira o nariz e inclina a câmera se a foto pedir, e espera estabilizar. */
    private fun enterSettling(target: MissionPoint) {
        target.faceYawDeg?.let { holdYaw = it }
        val want = target.gimbalPitchDeg ?: NADIR_DEG
        settleExtraMs = 0L
        if (abs(want - gimbalPitch) > 0.5) {
            sink.send(DroneCmd.Gimbal(want))
            gimbalPitch = want
            settleExtraMs = GIMBAL_MOVE_MS
        }
        setPhase(Phase.SETTLING)
    }

    private fun beginSegment(loc: LatLon) {
        val p = plan ?: return
        segStartDist = Geo.distanceM(loc, p.points[index].pos)
        segStartMs = nowMs
        setPhase(Phase.NAVIGATING)
    }

    /** Espera depois da foto antes de seguir: no modo 48 MP a câmera leva mais tempo para gravar. */
    private fun afterShotMs(p: MissionPlan): Long = if (p.params.camera.highRes) AFTER_SHOT_HIGHRES_MS else AFTER_SHOT_MS

    private fun requestShot() {
        awaitingShot = true
        sink.send(DroneCmd.ShootPhoto)
    }

    private fun advance(loc: LatLon) {
        val p = plan ?: return
        shotRetries = 0
        shotDoneMs = 0L
        awaitingShot = false
        retryShotAtMs = 0L
        segFrom = p.points[index].pos
        if (index + 1 >= p.points.size) {
            sink.log("FIM fotos_ok=$photosOk falhas=$photosFailed")
            sink.resumeIndex(0)
            if (p.endWithReturnHome) {
                setPhase(Phase.RETURNING)
                sink.send(DroneCmd.ReturnHome)
                sink.alert("Missão concluída: $photosOk fotos (${photosFailed} falharam). O drone está voltando para casa.")
            } else {
                sink.send(DroneCmd.ReleaseStick)
                setPhase(Phase.FINISHED)
                sink.alert("${p.name} concluído. O drone está pairando e o controle está com você.")
            }
            return
        }
        index++
        sink.resumeIndex(index)
        beginSegment(loc)
    }

    private fun pauseWithAlert(msg: String, heading: Double?) {
        holdYaw = heading ?: holdYaw
        awaitingShot = false
        retryShotAtMs = 0L
        setPhase(Phase.PAUSED)
        sink.log("PAUSA_AUTO $msg")
        sink.alert(msg)
    }

    private fun abort(msg: String) {
        sink.send(DroneCmd.ReleaseStick)
        setPhase(Phase.ABORTED)
        sink.resumeIndex(index)
        sink.log("ABORTADO $msg")
        sink.alert(msg)
    }

    private fun setPhase(p: Phase) {
        if (phase != p) {
            phase = p
            phaseStartMs = nowMs
        }
    }

    companion object {
        const val TAKEOFF_TIMEOUT_MS = 25_000L
        const val ENABLE_TIMEOUT_MS = 10_000L
        const val CLIMB_TIMEOUT_MS = 90_000L
        const val CAMERA_TIMEOUT_MS = 15_000L
        const val SETTLE_MS = 1_200L
        const val AFTER_SHOT_MS = 900L
        const val AFTER_SHOT_HIGHRES_MS = 3_000L
        const val NADIR_DEG = -90.0
        const val GIMBAL_MOVE_MS = 2_000L
        const val YAW_TOLERANCE_DEG = 8.0
        const val YAW_TIMEOUT_MS = 10_000L
        const val SHOT_TIMEOUT_MS = 8_000L
        const val STICK_LOST_GRACE_MS = 1_500L
        const val GPS_BAD_GRACE_MS = 3_000L
        const val ALT_ERROR_MAX_M = 8.0
        const val ALT_ERROR_GRACE_MS = 10_000L
        const val MIN_SATELLITES = 10
        const val MIN_GPS_LEVEL = 4
        const val MIN_SATELLITES_IN_FLIGHT = 6
        const val MIN_GPS_LEVEL_IN_FLIGHT = 3
        const val MIN_BATTERY_TO_START = 35
        const val MIN_BATTERY_ABSOLUTE = 20
        const val BATTERY_MARGIN = 8
        const val MAX_DIST_TO_START_M = 500.0
        const val MAX_DIST_FROM_HOME_M = 800.0
        const val WRONG_WAY_CHECK_AFTER_MS = 4_000L
        const val WRONG_WAY_TOLERANCE_M = 10.0
        const val MAX_CROSS_TRACK_M = 25.0
        const val MAX_SPEED_MPS = 10.0
    }
}
