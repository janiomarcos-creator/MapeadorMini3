package com.mapeador.mini3

import android.content.Context
import android.os.Build
import android.os.Process
import android.system.Os
import android.system.OsConstants
import java.io.File

/**
 * Diagnóstico do kit da DJI: o que aconteceu ao "destravar" o kit (Helper.install), se as
 * classes da DJI apareceram, as bibliotecas nativas instaladas e o registro (logcat) do app.
 * Serve para o usuário copiar e mandar quando o kit não inicia.
 */
object DjiDiag {
    @Volatile var helperResult: String = "não rodou"
    @Volatile var classCheck: String = "não conferido"

    /** Faz o mesmo que com.cySdkyc.clx.Helper.install, mas guarda o erro em vez de escondê-lo. */
    fun installHelper(app: android.app.Application) {
        try {
            com.cySdkyc.clx.Helper.sdkname = "clx"
            com.cySdkyc.clx.Helper.CTX = app.baseContext
            System.loadLibrary("Sdkyclx_clx")
            com.cySdkyc.clx.Helper.i()
            helperResult = "ok"
        } catch (t: Throwable) {
            helperResult = "${t.javaClass.name}: ${t.message}"
        }
        classCheck = try {
            Class.forName("dji.v5.manager.interfaces.SDKManagerCallback", false, app.classLoader)
            Class.forName("dji.v5.manager.SDKManager", false, app.classLoader)
            "classes da DJI carregadas"
        } catch (t: Throwable) {
            "faltam classes da DJI: ${t.javaClass.simpleName} ${t.message}"
        }
    }

    /** As classes de verdade só existem se o destravamento terminou sem erro. */
    val classesOk: Boolean get() = helperResult == "ok" && classCheck.startsWith("classes da DJI carregadas")

    /**
     * O destravamento da DJI confere a versão do Android e do ART. Quando ele não reconhece o
     * sistema, não registra a função nativa e o Java acusa "No implementation found".
     */
    val unsupportedAndroid: Boolean get() = helperResult.contains("No implementation found") && helperResult.contains("Helper.i")

    /** Texto para copiar. Roda leitura de arquivos e do logcat: chamar fora da linha da tela. */
    fun report(ctx: Context): String = buildString {
        val pi = runCatching {
            @Suppress("DEPRECATION")
            ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        }.getOrNull()
        append("Mapeador Mini 3 ${pi?.versionName ?: ""} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}\n")
        append("ABIs: ${Build.SUPPORTED_ABIS.joinToString()}\n")
        append("Página de memória: ${runCatching { Os.sysconf(OsConstants._SC_PAGESIZE) }.getOrDefault(-1)} bytes\n")
        append("targetSdk: ${ctx.applicationInfo.targetSdkVersion}\n")
        append("Helper.install: $helperResult\n")
        append("Classes: $classCheck\n")
        append("SDK: registrado=${SdkState.registered} erro=${SdkState.registerError}\n")
        val libDir = File(ctx.applicationInfo.nativeLibraryDir)
        val libs = libDir.listFiles()?.sortedBy { it.name }.orEmpty()
        append("Bibliotecas em ${libDir.path}: ${libs.size}\n")
        libs.filter { it.name.contains("clx") || it.name.contains("corpsdk") || it.name.contains("corpbase") }
            .forEach { append("  ${it.name} ${it.length()} bytes\n") }
        append("APK dividido: ${!ctx.applicationInfo.splitSourceDirs.isNullOrEmpty()}\n")
        append("\n--- registro do app (últimas linhas) ---\n")
        append(logcatTail())
    }

    private fun logcatTail(): String = runCatching {
        val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "600", "--pid", Process.myPid().toString()))
        val lines = p.inputStream.bufferedReader().readLines()
        p.waitFor()
        val interesting = lines.filter { l ->
            val s = l.lowercase()
            "dji" in s || "clx" in s || "secneo" in s || "helper" in s || "exception" in s || "error" in s ||
                "linker" in s || "dlopen" in s || "hidden" in s || "denied" in s || "mapeador" in s || " e " in s
        }
        (if (interesting.size > 20) interesting else lines).takeLast(150).joinToString("\n")
    }.getOrElse { "não consegui ler o registro: ${it.message}" }
}
