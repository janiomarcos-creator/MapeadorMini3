package com.mapeador.kitteste;

import android.app.Application;
import android.content.Context;
import java.io.FileInputStream;

/**
 * O processo principal só mostra a tela. Cada processo ":vN" é uma variante que carrega o kit
 * da DJI de um jeito; as que precisam agir cedo agem aqui, no attachBaseContext.
 */
public class TesteApp extends Application {
    static String proc = "";

    @Override protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        proc = processo();
        int v = proc.contains(":v") ? Integer.parseInt(proc.substring(proc.indexOf(":v") + 2)) : 0;
        Kit.cedo(this, v);
    }

    static String processo() {
        try (FileInputStream in = new FileInputStream("/proc/self/cmdline")) {
            byte[] b = new byte[256];
            int n = in.read(b);
            int end = 0;
            while (end < n && b[end] != 0) end++;
            return new String(b, 0, end);
        } catch (Throwable e) {
            return "";
        }
    }
}
