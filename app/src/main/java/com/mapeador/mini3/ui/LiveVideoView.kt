package com.mapeador.mini3.ui

import android.content.Context
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.util.Log
import android.view.Gravity
import android.view.Surface
import android.view.TextureView
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import dji.sdk.keyvalue.value.common.ComponentIndexType
import dji.v5.manager.datacenter.MediaDataCenter
import dji.v5.manager.interfaces.ICameraStreamManager

/**
 * Janela com a imagem ao vivo da câmera do drone, pelo kit gratuito da DJI.
 * Só mostra o vídeo: não manda nenhum comando ao drone e não interfere na missão.
 * Usa TextureView para que os avisos e botões do app continuem por cima do vídeo.
 */
class LiveVideoView(ctx: Context) : FrameLayout(ctx), TextureView.SurfaceTextureListener {

    private val texture = TextureView(ctx)
    private val label = TextView(ctx).apply {
        text = "Sem imagem da câmera"
        setTextColor(Color.WHITE)
        textSize = 12f
        gravity = Gravity.CENTER
    }
    private var surface: Surface? = null
    private val csm: ICameraStreamManager?
        get() = runCatching { MediaDataCenter.getInstance().cameraStreamManager }.getOrNull()

    private val frameListener = object : ICameraStreamManager.ReceiveStreamListener {
        override fun onReceiveStream(data: ByteArray, offset: Int, length: Int, info: dji.v5.manager.datacenter.camera.StreamInfo) {
            if (label.visibility != GONE) post { label.visibility = GONE }
        }
    }

    init {
        setBackgroundColor(Color.BLACK)
        addView(texture, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        addView(label, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        texture.surfaceTextureListener = this
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        attach(st, width, height)
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
        detach()
        attach(st, width, height)
    }

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        detach()
        return true
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit

    private fun attach(st: SurfaceTexture, width: Int, height: Int) {
        val m = csm ?: return
        val s = Surface(st)
        surface = s
        runCatching {
            m.putCameraStreamSurface(ComponentIndexType.LEFT_OR_MAIN, s, width, height, ICameraStreamManager.ScaleType.CENTER_INSIDE)
            m.addReceiveStreamListener(ComponentIndexType.LEFT_OR_MAIN, frameListener)
        }.onFailure { Log.e(TAG, "vídeo: ${it.message}") }
    }

    private fun detach() {
        val s = surface ?: return
        surface = null
        runCatching {
            csm?.removeReceiveStreamListener(frameListener)
            csm?.removeCameraStreamSurface(s)
        }
        runCatching { s.release() }
        label.visibility = VISIBLE
    }

    companion object {
        const val TAG = "LiveVideoView"
    }
}
