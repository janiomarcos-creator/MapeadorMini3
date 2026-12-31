package com.mapeador.kitteste;

import android.app.Application;
import android.content.Context;

/** Destrava o kit da DJI exatamente como o app de exemplo da DJI e anota o que aconteceu. */
public class TesteApp extends Application {
    static String install = "não rodou";
    static long installMs;

    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        long t = System.currentTimeMillis();
        String[] nomes = {"com.cySdkyc.clx.Helper", "com.secneo.sdk.Helper"};
        for (String n : nomes) {
            try {
                Class<?> h = Class.forName(n);
                h.getMethod("install", Application.class).invoke(null, this);
                install = n + ".install terminou";
                break;
            } catch (ClassNotFoundException e) {
                install = "sem " + n;
            } catch (Throwable e) {
                Throwable c = e.getCause() != null ? e.getCause() : e;
                install = n + ".install: " + c;
                break;
            }
        }
        installMs = System.currentTimeMillis() - t;
    }
}
