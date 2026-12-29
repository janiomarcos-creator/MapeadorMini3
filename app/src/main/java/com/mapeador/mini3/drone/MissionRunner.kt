package com.mapeador.mini3.drone

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.mapeador.mini3.core.DroneCmd
import com.mapeador.mini3.core.DroneState
import com.mapeador.mini3.core.MissionCore
import com.mapeador.mini3.core.MissionPlan
import com.mapeador.mini3.core.MissionSink

/**
 * Liga a lógica da missão ([MissionCore], testada sem drone) ao drone de verdade ([DroneLink]).
 *
 * Um laço roda 10 vezes por segundo. Se o app travar ou o celular desconectar, os comandos
 * param de chegar e o drone fica pairando; se o sinal do controle cair, vale a configuração
 * de perda de sinal do próprio drone.
 */
class MissionRunner(
    private val link: DroneLink,
    private val listener: Listener,
    private val log: (String) -> Unit = {},
) {

    interface Listener {
        fun onAlert(message: String)
        fun onResumeIndexChanged(index: Int)
        /** Relatório do ajuste automático da câmera feito no começo da missão. */
        fun onCameraSetup(report: List<String>) {}
        /** Uma foto foi tirada; [at] é o estado do drone no momento (posição, altura, rumo). */
        fun onPhotoTaken(at: DroneState) {}
    }

    private val handler = Handler(Looper.getMainLooper())
    private var running = false

    private val sink = object : MissionSink {
        override fun send(cmd: DroneCmd) = execute(cmd)
        override fun alert(message: String) = listener.onAlert(message)
        override fun resumeIndex(index: Int) = listener.onResumeIndexChanged(index)
        override fun log(line: String) = log.invoke(line)
    }

    val core = MissionCore(sink)

    val phase get() = core.phase
    val isActive get() = core.isActive

    private fun now() = SystemClock.elapsedRealtime()

    fun state(): DroneState = link.snapshot()

    fun preflight(p: MissionPlan, startIndex: Int) = core.preflight(p, startIndex, state())

    fun start(p: MissionPlan, startIndex: Int) {
        ensureLoop()
        core.start(p, startIndex, state(), now())
    }

    fun pause() = core.pause(state(), now())
    fun resume() = core.resume(state(), now())
    fun takeManual() = core.takeManual(null, now())
    fun goHome() = core.goHome(null, now())

    fun release() {
        running = false
        handler.removeCallbacksAndMessages(null)
        if (core.isActive) link.disableVirtualStick()
    }

    private fun ensureLoop() {
        if (running) return
        running = true
        handler.post(loop)
    }

    private val loop = object : Runnable {
        override fun run() {
            if (!running) return
            runCatching { core.tick(state(), now()) }.onFailure {
                log("ERRO no laço: ${it.message}")
                if (core.isActive) core.takeManual("Erro interno no app (${it.message}). O controle voltou para você.", now())
            }
            handler.postDelayed(this, TICK_MS)
        }
    }

    private fun execute(cmd: DroneCmd) {
        when (cmd) {
            is DroneCmd.Fly -> link.sendFlight(cmd.forwardMps, cmd.yawDeg, cmd.altitudeM)
            is DroneCmd.Hover -> link.sendHover(cmd.yawDeg, cmd.altitudeM)
            DroneCmd.TakeOff -> link.takeOff { err -> core.onTakeOffResult(err, now()) }
            DroneCmd.EnableStick -> link.enableVirtualStick { err ->
                if (err == null) link.setAdvancedMode(true)
                core.onEnableResult(err, state(), now())
            }
            DroneCmd.ReleaseStick -> link.disableVirtualStick()
            DroneCmd.ReturnHome -> link.disableVirtualStick {
                link.startGoHome { err -> core.onReturnHomeResult(err, now()) }
            }
            DroneCmd.ShootPhoto -> {
                val at = state()
                link.shootPhoto { err ->
                    if (err == null) listener.onPhotoTaken(at)
                    core.onPhotoResult(err, state(), now())
                }
            }
            is DroneCmd.Gimbal -> link.setGimbalPitch(cmd.pitchDeg) { err -> if (err != null) log("GIMBAL erro: $err") }
            DroneCmd.PrepareCamera -> {
                val highRes = core.plan?.params?.camera?.highRes == true
                link.setupCameraForMapping(highRes) { report ->
                    report.forEach { log("CAMERA $it") }
                    listener.onCameraSetup(report)
                    core.onCameraReady(now())
                }
            }
        }
    }

    companion object {
        const val TICK_MS = 100L
    }
}
