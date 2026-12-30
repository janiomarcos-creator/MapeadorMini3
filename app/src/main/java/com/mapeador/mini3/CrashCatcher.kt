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
    private const val STARTING = "iniciando.flag"

    /** true quando a última abertura morreu antes de a tela principal aparecer. */
    @Volatile var safeMode = false
        private set

    /**
     * Marca o começo da abertura. Se a marca da abertura anterior ainda estiver lá, o app morreu
     * no meio (por exemplo, erro no código nativo da DJI, que o Java não consegue pegar).
     * Nesse caso entra em modo seguro: não liga o kit da DJI e mostra o motivo.
     */
    fun beginStart(ctx: Context) {
        val f = File(ctx.filesDir, STARTING)
        safeMode = f.exists()
        if (!safeMode) runCatching { f.writeText(System.currentTimeMillis().toString()) }
    }

    /** A tela principal abriu e ficou de pé: a abertura deu certo. */
    fun startOk(ctx: Context) {
        File(ctx.filesDir, STARTING).delete()
    }

    fun clearStartFlag(ctx: Context) = startOk(ctx)

    /** Motivo das últimas vezes que o Android fechou o app (Android 11 ou mais novo). */
    fun exitReasons(ctx: Context): String {
        if (Build.VERSION.SDK_INT < 30) return ""
        return runCatching {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
            val list = am.getHistoricalProcessExitReasons(ctx.packageName, 0, 3)
            val fmt = java.text.SimpleDateFormat("dd/MM HH:mm:ss", java.util.Locale("pt", "BR"))
            list.joinToString("\n\n") { e ->
                val why = when (e.reason) {
                    android.app.ApplicationExitInfo.REASON_CRASH -> "erro no Java"
                    android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "erro no código nativo"
                    android.app.ApplicationExitInfo.REASON_ANR -> "app travou"
                    android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "falta de memória"
                    android.app.ApplicationExitInfo.REASON_EXIT_SELF -> "fechou sozinho"
                    android.app.ApplicationExitInfo.REASON_SIGNALED -> "sinal ${e.status}"
                    android.app.ApplicationExitInfo.REASON_USER_REQUESTED -> "fechado pelo usuário"
                    else -> "motivo ${e.reason}"
                }
                "${fmt.format(java.util.Date(e.timestamp))} · ${e.processName} · $why · ${e.description ?: ""}"
            }
        }.getOrDefault("")
    }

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
        val javaErr = CrashCatcher.read(this)
        val exits = CrashCatcher.exitReasons(this)
        val text = buildString {
            append(javaErr ?: "Nenhum erro do Java guardado.")
            if (exits.isNotBlank()) append("\n\nÚltimos fechamentos (Android):\n").append(exits)
            append("\n\nAndroid ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}")
        }
        val pad = (16 * resources.displayMetrics.density).toInt()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        box.addView(TextView(this).apply {
            textSize = 18f
            this.text = "O app fechou na última vez que abriu"
        })
        box.addView(TextView(this).apply {
            textSize = 14f
            this.text = "Para não fechar de novo, o app abriu em modo seguro, sem ligar o kit da DJI. Toque em Copiar erro e cole na conversa com o Claude. Abrir de novo tenta iniciar normalmente."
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
                CrashCatcher.clearStartFlag(this@CrashActivity)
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
