package com.mapeador.mini3

import android.app.Activity
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Se o app fechar sozinho por um erro, guarda o erro e abre uma tela que mostra o texto,
 * para você copiar e mandar. Assim dá para saber o motivo sem cabo nem computador.
 */
object CrashCatcher {
    private const val FILE = "ultimo-erro.txt"

    fun install(app: Application) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val sw = StringWriter()
                error.printStackTrace(PrintWriter(sw))
                val text = "Mapeador Mini 3 ${appVersion(app)} · Android ${Build.VERSION.RELEASE} · ${Build.MODEL}\n\n$sw"
                File(app.filesDir, FILE).writeText(text)
                val i = Intent(app, CrashActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                app.startActivity(i)
            }
            if (processName().endsWith(":crash")) previous?.uncaughtException(thread, error)
            else {
                android.os.Process.killProcess(android.os.Process.myPid())
                System.exit(10)
            }
        }
    }

    fun read(ctx: Context): String? = File(ctx.filesDir, FILE).takeIf { it.exists() }?.readText()

    fun clear(ctx: Context) {
        File(ctx.filesDir, FILE).delete()
    }

    fun processName(): String =
        if (Build.VERSION.SDK_INT >= 28) Application.getProcessName()
        else runCatching { File("/proc/self/cmdline").readText().trim { it <= ' ' || it == '\u0000' } }.getOrDefault("")

    private fun appVersion(ctx: Context): String = runCatching {
        @Suppress("DEPRECATION")
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: ""
    }.getOrDefault("")
}

/** Tela que mostra o último erro. Roda num processo separado, sem o kit da DJI. */
class CrashActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val text = CrashCatcher.read(this) ?: "Nenhum erro guardado."
        val pad = (16 * resources.displayMetrics.density).toInt()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        box.addView(TextView(this).apply {
            textSize = 18f
            this.text = "O app fechou por um erro"
        })
        box.addView(TextView(this).apply {
            textSize = 14f
            this.text = "Toque em Copiar erro e cole na conversa com o Claude. Depois toque em Abrir de novo."
            setPadding(0, pad / 2, 0, pad / 2)
        })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(Button(this).apply {
            this.text = "Copiar erro"
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("erro", text))
                this.text = "Copiado"
            }
        })
        row.addView(Button(this).apply {
            this.text = "Abrir de novo"
            setOnClickListener {
                CrashCatcher.clear(this@CrashActivity)
                startActivity(packageManager.getLaunchIntentForPackage(packageName))
                finish()
                android.os.Process.killProcess(android.os.Process.myPid())
            }
        })
        box.addView(row)
        box.addView(TextView(this).apply {
            textSize = 11f
            setTextIsSelectable(true)
            this.text = text
        })
        setContentView(ScrollView(this).apply { addView(box) })
    }
}
