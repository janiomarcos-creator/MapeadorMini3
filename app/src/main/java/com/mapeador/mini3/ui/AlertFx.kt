package com.mapeador.mini3.ui

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/** Som e vibração dos avisos, para chamar a atenção no campo sem precisar olhar a tela. */
class AlertFx(ctx: Context) {
    // Canal de alarme: toca mesmo com o volume de mídia baixo.
    private val tone: ToneGenerator? = runCatching { ToneGenerator(AudioManager.STREAM_ALARM, 100) }.getOrNull()
    private val vibrator: Vibrator? = runCatching {
        if (Build.VERSION.SDK_INT >= 31) {
            (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            ctx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
    }.getOrNull()

    /** Problema: três toques fortes e vibração longa. */
    fun alarm() {
        runCatching { tone?.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 1500) }
        vibrate(longArrayOf(0, 450, 200, 450, 200, 450))
    }

    /** Aviso comum ou tarefa concluída: um toque curto. */
    fun ok() {
        runCatching { tone?.startTone(ToneGenerator.TONE_PROP_ACK, 400) }
        vibrate(longArrayOf(0, 150))
    }

    private fun vibrate(pattern: LongArray) {
        runCatching {
            val v = vibrator ?: return
            if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createWaveform(pattern, -1))
            else {
                @Suppress("DEPRECATION")
                v.vibrate(pattern, -1)
            }
        }
    }

    fun release() {
        runCatching { tone?.release() }
    }
}
