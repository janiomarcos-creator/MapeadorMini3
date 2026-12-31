package com.mapeador.kitteste;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;

public class TesteActivity extends Activity {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        String r = relatorio();
        boolean ok = r.contains("RESULTADO: LIBERADO");
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(32, 48, 32, 32);
        TextView titulo = new TextView(this);
        titulo.setTextSize(24);
        titulo.setTextColor(ok ? Color.rgb(0, 130, 0) : Color.rgb(190, 0, 0));
        titulo.setText((ok ? "LIBERADO" : "NÃO liberado") + "\nkit " + BuildConfig.KIT);
        Button copiar = new Button(this);
        copiar.setText("Copiar resultado");
        copiar.setOnClickListener(v -> {
            ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("teste kit", r));
            copiar.setText("Copiado");
        });
        TextView corpo = new TextView(this);
        corpo.setTextIsSelectable(true);
        corpo.setTextSize(12);
        corpo.setText(r);
        box.addView(titulo);
        box.addView(copiar);
        box.addView(corpo);
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        setContentView(sv);
    }

    private String relatorio() {
        StringBuilder s = new StringBuilder();
        s.append("Teste do kit DJI ").append(BuildConfig.KIT).append(BuildConfig.DEBUG ? " (debug)" : " (release)").append('\n');
        s.append("Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(") ")
            .append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n');
        s.append("Build: ").append(Build.DISPLAY).append('\n');
        s.append("Patch: ").append(Build.VERSION.SECURITY_PATCH).append('\n');
        s.append("ART: ").append(apex("com.google.android.art")).append(" / ").append(apex("com.android.art")).append('\n');
        s.append("Install: ").append(TesteApp.install).append(" em ").append(TesteApp.installMs).append(" ms\n");
        String res;
        try {
            Class<?> m = Class.forName("dji.v5.manager.SDKManager", true, getClassLoader());
            Object inst = m.getMethod("getInstance").invoke(null);
            res = "RESULTADO: LIBERADO (SDKManager " + (inst != null ? "criado" : "nulo") + ", "
                + m.getDeclaredMethods().length + " métodos)";
        } catch (Throwable e) {
            Throwable c = e.getCause() != null ? e.getCause() : e;
            res = "RESULTADO: NÃO liberado: " + c;
        }
        s.append(res).append('\n');
        File d = new File(getApplicationInfo().nativeLibraryDir);
        String[] libs = d.list();
        s.append("Libs: ").append(libs == null ? 0 : libs.length).append(" em ").append(d).append('\n');
        s.append("\nLog do app:\n").append(log());
        return s.toString();
    }

    private String apex(String pkg) {
        try {
            PackageInfo p = getPackageManager().getPackageInfo(pkg, PackageManager.MATCH_APEX);
            return pkg + " " + p.getLongVersionCode();
        } catch (Throwable e) {
            return pkg + " ?";
        }
    }

    private String log() {
        StringBuilder s = new StringBuilder();
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"logcat", "-d", "-v", "brief", "--pid=" + android.os.Process.myPid()});
            BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String l;
            java.util.ArrayDeque<String> fim = new java.util.ArrayDeque<>();
            while ((l = br.readLine()) != null) {
                String low = l.toLowerCase();
                if (low.contains("sdky") || low.contains("secsdk") || low.contains("secneo") || low.contains("helper")
                    || low.contains("linker") || low.contains("dlopen") || low.contains("jni") || low.contains("dji")
                    || l.startsWith("E/") || l.startsWith("F/") || l.startsWith("W/")) {
                    fim.add(l);
                    if (fim.size() > 80) fim.removeFirst();
                }
            }
            for (String x : fim) s.append(x).append('\n');
        } catch (Throwable e) {
            s.append("sem log: ").append(e);
        }
        return s.toString();
    }
}
