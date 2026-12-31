package com.mapeador.mini3

import android.app.Application
import android.content.Context
import android.util.Log
import dji.open.pilot.client.manager.ServerState
import dji.v5.common.error.IDJIError
import dji.v5.common.register.DJISDKInitEvent
import dji.v5.common.register.InitSettings
import dji.v5.common.register.SDKLinKMode
import dji.v5.manager.SDKManager
import dji.v5.manager.interfaces.SDKManagerCallback

/** Estado do SDK da DJI, lido pela tela. */
object SdkState {
    @Volatile var initialized = false
    @Volatile var registered = false
    @Volatile var registerError: String? = null
    @Volatile var productConnected = false
    @Volatile var productId: Int = -1
}

class MapeadorApp : Application() {

    override fun attachBaseContext(base: Context?) {
        super.attachBaseContext(base)
        CrashCatcher.install(this)
        if (isCrashProcess()) return
        CrashCatcher.beginStart(this)
        if (CrashCatcher.safeMode) return
        // Exigido pelo MSDK v5: "destrava" o kit da DJI. Faz o mesmo que Helper.install(this),
        // mas guarda o motivo se falhar, para aparecer no diagnóstico.
        DjiDiag.installHelper(this)
    }

    /** O processo ":crash" só mostra o erro; não liga o kit da DJI. */
    private fun isCrashProcess(): Boolean = CrashCatcher.processName().endsWith(":crash")

    override fun onCreate() {
        super.onCreate()
        if (isCrashProcess() || CrashCatcher.safeMode) return
        if (!DjiDiag.classesOk) {
            SdkState.registerError = if (DjiDiag.unsupportedAndroid) {
                "o kit da DJI (versão 5.21, a mais nova) não funciona no Android ${android.os.Build.VERSION.RELEASE} deste celular. " +
                    "Para voar com o app, use um celular com Android 14 ou 15. O planejamento, o voo simulado e o Guia para voar pelo DJI Fly funcionam aqui."
            } else {
                "o kit da DJI não destravou (${DjiDiag.helperResult}; ${DjiDiag.classCheck}). " +
                    "Toque em Copiar diagnóstico e mande para o Claude."
            }
            return
        }
        runCatching { initSdk() }.onFailure {
            Log.e(TAG, "init do SDK falhou", it)
            SdkState.registerError = "o kit da DJI não iniciou: ${it.javaClass.simpleName} ${it.message ?: ""}".trim()
        }
    }

    private fun initSdk() {
        SDKManager.getInstance().init(this, InitSettings(SDKLinKMode.LOCAL), object : SDKManagerCallback {
            override fun onRegisterSuccess() {
                Log.i(TAG, "registro OK")
                SdkState.registered = true
                SdkState.registerError = null
            }

            override fun onRegisterFailure(error: IDJIError) {
                Log.e(TAG, "registro falhou: $error")
                SdkState.registered = false
                SdkState.registerError = "${error.errorCode()} ${error.description() ?: ""}".trim()
            }

            override fun onProductDisconnect(productId: Int) {
                SdkState.productConnected = false
            }

            override fun onProductConnect(productId: Int) {
                SdkState.productConnected = true
                SdkState.productId = productId
            }

            override fun onProductChanged(productId: Int) {
                SdkState.productId = productId
            }

            override fun onInitProcess(event: DJISDKInitEvent, totalProcess: Int) {
                if (event == DJISDKInitEvent.INITIALIZE_COMPLETE) {
                    SdkState.initialized = true
                    SDKManager.getInstance().registerApp()
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onDatabaseDownloadProgress(current: Long, total: Long) = Unit

            override fun onRemoteServerStateUpdated(serverState: ServerState) = Unit

            override fun onRemoteServerCompatibleError(error: IDJIError) = Unit
        })
    }

    /** Tenta registrar de novo (por exemplo, depois de ligar a internet). */
    fun retryRegister() {
        if (SdkState.initialized && !SdkState.registered) {
            runCatching { SDKManager.getInstance().registerApp() }
        }
    }

    companion object {
        const val TAG = "MapeadorApp"
    }
}
