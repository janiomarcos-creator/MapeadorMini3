package com.mapeador.mini3.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * Quando o controle é ligado no celular, o Android abre esta tela, que só traz o app para a
 * frente. Não reinicia a tela principal, para não atrapalhar uma missão em andamento.
 */
class UsbAttachActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val i = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        startActivity(i)
        finish()
    }
}
