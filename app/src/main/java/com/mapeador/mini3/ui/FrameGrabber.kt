package com.mapeador.mini3.ui

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Log
import dji.sdk.keyvalue.value.common.ComponentIndexType
import dji.v5.manager.datacenter.MediaDataCenter
import dji.v5.manager.interfaces.ICameraStreamManager
import java.nio.ByteBuffer

/**
 * Pega um quadro do vídeo ao vivo da câmera do drone, em tamanho pequeno, para a prévia do
 * terreno no mapa. Não mexe nas fotos do cartão: é só uma miniatura aproximada da imagem.
 */
class FrameGrabber {
    private val main = Handler(Looper.getMainLooper())
    private val csm: ICameraStreamManager? get() = runCatching { MediaDataCenter.getInstance().cameraStreamManager }.getOrNull()

    /** Mantém o vídeo sendo decodificado mesmo sem tela de vídeo no app. */
    fun setActive(on: Boolean) {
        runCatching { csm?.setKeepAliveDecoding(on) }.onFailure { Log.e(TAG, "keepAlive: ${it.message}") }
    }

    /** Entrega uma miniatura de [maxWidth] pixels de largura, ou null se não vier quadro em 2 s. */
    fun grab(maxWidth: Int = 128, done: (Bitmap?) -> Unit) {
        val manager = csm ?: run { done(null); return }
        var fired = false
        lateinit var listener: ICameraStreamManager.CameraFrameListener
        fun finish(bmp: Bitmap?) {
            main.post {
                runCatching { manager.removeFrameListener(listener) }
                done(bmp)
            }
        }
        listener = object : ICameraStreamManager.CameraFrameListener {
            override fun onFrame(
                frameData: ByteArray,
                offset: Int,
                length: Int,
                width: Int,
                height: Int,
                format: ICameraStreamManager.FrameFormat,
            ) {
                synchronized(this) {
                    if (fired) return
                    fired = true
                }
                val bmp = runCatching {
                    val full = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    full.copyPixelsFromBuffer(ByteBuffer.wrap(frameData, offset, width * height * 4))
                    val w = minOf(maxWidth, width)
                    val small = Bitmap.createScaledBitmap(full, w, (w.toLong() * height / width).toInt().coerceAtLeast(1), true)
                    if (small !== full) full.recycle()
                    small
                }.getOrNull()
                finish(bmp)
            }
        }
        runCatching {
            manager.addFrameListener(ComponentIndexType.LEFT_OR_MAIN, ICameraStreamManager.FrameFormat.RGBA_8888, listener)
        }.onFailure {
            Log.e(TAG, "addFrameListener: ${it.message}")
            done(null)
            return
        }
        main.postDelayed({
            val timedOut = synchronized(listener) { if (fired) false else { fired = true; true } }
            if (timedOut) finish(null)
        }, 2000)
    }

    companion object {
        const val TAG = "FrameGrabber"
    }
}
