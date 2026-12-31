package com.mapeador.kitteste;

import android.app.Application;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/**
 * Roda num processo próprio: termina de carregar o kit, sobe as etapas até onde der e grava o
 * resultado num arquivo que a tela principal lê.
 * Etapas: 1 trava carregada, 2 classes do kit abertas, 3 kit iniciado, 4 servidor da DJI respondeu, 5 registrado.
 */
public class Variante extends Service {
    public static class V1 extends Variante {}
    public static class V2 extends Variante {}
    public static class V3 extends Variante {}
    public static class V4 extends Variante {}
    public static class V5 extends Variante {}
    public static class V6 extends Variante {}

    private int v;
    private int etapa;
    private final Handler h = new Handler(Looper.getMainLooper());
    private boolean fim;

    static File arquivo(Context c, int v) { return new File(c.getFilesDir(), "v" + v + ".txt"); }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        v = Integer.parseInt(getClass().getSimpleName().substring(1));
        if (v == 2) {
            try { Kit.install((Application) getApplicationContext()); }
            catch (Throwable e) { Kit.nota("erro no install: " + Kit.causa(e)); }
        }
        if (Kit.travaNaMemoria()) etapa = 1; else Kit.nota("a trava não aparece na memória");
        Class<?> sdk = null;
        try {
            sdk = Class.forName("dji.v5.manager.SDKManager", true, getClassLoader());
            sdk.getMethod("getInstance").invoke(null);
            etapa = 2;
            Kit.nota("classes do kit abertas");
        } catch (Throwable e) {
            Kit.nota("classes do kit: " + Kit.causa(e));
        }
        if (sdk != null) iniciar(sdk); else terminar();
        h.postDelayed(() -> { Kit.nota("tempo esgotado"); terminar(); }, 40000);
        return START_NOT_STICKY;
    }

    private void iniciar(Class<?> sdk) {
        try {
            Object inst = sdk.getMethod("getInstance").invoke(null);
            Class<?> cb = Class.forName("dji.v5.manager.interfaces.SDKManagerCallback");
            Object proxy = Proxy.newProxyInstance(getClassLoader(), new Class<?>[]{cb}, (p, m, a) -> {
                String args = a == null ? "" : java.util.Arrays.toString(a);
                Kit.nota(m.getName() + " " + args);
                switch (m.getName()) {
                    case "onInitProcess":
                        if (a != null && String.valueOf(a[0]).contains("COMPLETE")) {
                            etapa = Math.max(etapa, 3);
                            gravar();
                            try { sdk.getMethod("registerApp").invoke(inst); Kit.nota("registerApp chamado"); }
                            catch (Throwable e) { Kit.nota("registerApp: " + Kit.causa(e)); terminar(); }
                        }
                        break;
                    case "onRegisterSuccess": etapa = 5; terminar(); break;
                    case "onRegisterFailure": etapa = Math.max(etapa, 4); terminar(); break;
                    case "hashCode": return 1;
                    case "equals": return false;
                    case "toString": return "cb";
                    default: break;
                }
                gravar();
                return null;
            });
            Method init = sdk.getMethod("init", Context.class, cb);
            init.invoke(inst, getApplicationContext(), proxy);
            Kit.nota("init chamado");
            gravar();
        } catch (Throwable e) {
            Kit.nota("init: " + Kit.causa(e));
            terminar();
        }
    }

    private synchronized void gravar() {
        try (FileOutputStream o = new FileOutputStream(arquivo(this, v))) {
            o.write(("ETAPA " + etapa + (fim ? " FIM" : "") + "\n" + Kit.log).getBytes("UTF-8"));
        } catch (Throwable ignore) {}
    }

    private void terminar() {
        if (fim) return;
        fim = true;
        gravar();
        h.postDelayed(() -> android.os.Process.killProcess(android.os.Process.myPid()), 300);
    }
}
