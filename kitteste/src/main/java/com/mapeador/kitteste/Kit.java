package com.mapeador.kitteste;

import android.app.Application;
import android.content.Context;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;

/** Os jeitos de destravar o kit da DJI, e as etapas que cada um alcança. */
final class Kit {
    static final String[] NOMES = {
        "",
        "Como a DJI manda (install no início)",
        "Install depois que o app abriu",
        "Carrega libc++ antes do install",
        "Carrega a trava pelo caminho completo",
        "Copia a trava para outra pasta e carrega de lá",
        "Install com o contexto do app inteiro",
    };
    static final StringBuilder log = new StringBuilder();
    static Class<?> helper;
    static String libTrava;

    private Kit() {}

    static void nota(String s) { log.append(s).append('\n'); }

    static Class<?> helper() {
        if (helper != null) return helper;
        try { helper = Class.forName("com.cySdkyc.clx.Helper"); libTrava = "Sdkyclx_clx"; }
        catch (Throwable e) {
            try { helper = Class.forName("com.secneo.sdk.Helper"); libTrava = "SdkHelper_sdk"; }
            catch (Throwable e2) { nota("Helper não encontrado"); }
        }
        return helper;
    }

    /** Parte que roda no attachBaseContext de cada processo. */
    static void cedo(Application app, int v) {
        if (v == 0 || helper() == null) return;
        long t = System.currentTimeMillis();
        try {
            switch (v) {
                case 1: install(app); break;
                case 3:
                    System.loadLibrary("c++_shared");
                    nota("libc++_shared carregada");
                    install(app);
                    break;
                case 4: manual(app, new File(app.getApplicationInfo().nativeLibraryDir, "lib" + libTrava + ".so"), false); break;
                case 5: {
                    File dir = new File(app.getFilesDir(), "trava");
                    dir.mkdirs();
                    File dst = new File(dir, "lib" + libTrava + ".so");
                    copiar(new File(app.getApplicationInfo().nativeLibraryDir, "lib" + libTrava + ".so"), dst);
                    manual(app, dst, false);
                    break;
                }
                case 6: manual(app, null, true); break;
                default: break; // a 2 age depois
            }
        } catch (Throwable e) {
            nota("erro no início: " + causa(e));
        }
        nota("início levou " + (System.currentTimeMillis() - t) + " ms");
    }

    static void install(Application app) throws Exception {
        helper().getMethod("install", Application.class).invoke(null, app);
        nota("Helper.install terminou");
    }

    /** Faz o que o Helper.install faz, mas mostra o erro de cada passo em vez de engolir. */
    static void manual(Application app, File lib, boolean ctxApp) throws Exception {
        Class<?> h = helper();
        Context ctx = ctxApp ? app : app.getBaseContext();
        try { h.getField("sdkname").set(null, libTrava.endsWith("clx") ? "clx" : "sdk"); } catch (Throwable ignore) {}
        try { h.getField("CTX").set(null, ctx); } catch (Throwable ignore) {}
        try {
            Method m = h.getDeclaredMethod("initArtSdk", Context.class);
            m.setAccessible(true);
            m.invoke(null, ctx);
            nota("initArtSdk ok");
        } catch (NoSuchMethodException ignore) {
        } catch (Throwable e) { nota("initArtSdk: " + causa(e)); }
        if (lib == null) System.loadLibrary(libTrava);
        else System.load(lib.getAbsolutePath());
        nota("trava carregada" + (lib == null ? "" : " de " + lib.getParent()));
        try {
            h.getMethod("i").invoke(null);
            nota("Helper.i ok");
        } catch (Throwable e) { nota("Helper.i: " + causa(e)); }
    }

    static boolean travaNaMemoria() {
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/self/maps"))) {
            String l;
            while ((l = r.readLine()) != null) if (l.contains("libSdky") || l.contains("libSdkHelper")) return true;
        } catch (Throwable ignore) {}
        return false;
    }

    static void copiar(File src, File dst) throws Exception {
        try (InputStream in = new FileInputStream(src); OutputStream out = new FileOutputStream(dst)) {
            byte[] b = new byte[65536];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
        }
        dst.setReadable(true, false);
        dst.setWritable(false, false);
    }

    static String causa(Throwable e) {
        while (e.getCause() != null && e.getCause() != e) e = e.getCause();
        String s = e.toString();
        return s.length() > 300 ? s.substring(0, 300) : s;
    }
}
