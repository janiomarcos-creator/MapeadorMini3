package com.mapeador.kitteste;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.net.Uri;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.File;
import java.nio.file.Files;

/** Roda os 6 jeitos, um de cada vez, e mostra até que etapa cada um chegou. */
public class TesteActivity extends Activity {
    static final String[] ETAPAS = {"nada", "trava carregada", "classes do kit abertas", "kit iniciado",
        "servidor da DJI respondeu", "REGISTRADO"};
    private final Handler h = new Handler(Looper.getMainLooper());
    private TextView titulo, corpo, aviso;
    private Button proximaRodada;
    private int atual = 0;
    private long inicio;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(32, 48, 32, 32);
        titulo = new TextView(this);
        titulo.setTextSize(22);
        Button copiar = new Button(this);
        copiar.setText("Copiar resultado");
        copiar.setOnClickListener(x -> {
            ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("teste kit", relatorio(true)));
            copiar.setText("Copiado");
        });
        Button enviar = new Button(this);
        enviar.setText("Enviar resultado para o Claude");
        enviar.setOnClickListener(x -> enviarResultado());
        aviso = new TextView(this);
        aviso.setTextSize(15);
        proximaRodada = new Button(this);
        proximaRodada.setVisibility(android.view.View.GONE);
        corpo = new TextView(this);
        corpo.setTextIsSelectable(true);
        corpo.setTextSize(13);
        box.addView(titulo);
        box.addView(enviar);
        box.addView(copiar);
        box.addView(aviso);
        box.addView(proximaRodada);
        box.addView(corpo);
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        setContentView(sv);
        for (int v = 1; v <= 6; v++) Variante.arquivo(this, v).delete();
        proxima();
        procurarRodada();
    }

    private void proxima() {
        atual++;
        if (atual > 6) { mostrar(); return; }
        inicio = System.currentTimeMillis();
        Class<?>[] vs = {null, Variante.V1.class, Variante.V2.class, Variante.V3.class, Variante.V4.class, Variante.V5.class, Variante.V6.class};
        try { startService(new Intent(this, vs[atual])); }
        catch (Throwable e) { titulo.setText("não consegui abrir o teste " + atual + ": " + e); }
        vigiar();
    }

    private void vigiar() {
        mostrar();
        String r = ler(atual);
        if (r.contains(" FIM") || System.currentTimeMillis() - inicio > 45000) { h.postDelayed(this::proxima, 500); return; }
        h.postDelayed(this::vigiar, 700);
    }

    private String ler(int v) {
        try { return new String(Files.readAllBytes(Variante.arquivo(this, v).toPath()), "UTF-8"); }
        catch (Throwable e) { return ""; }
    }

    private int etapa(String r) {
        try { return Integer.parseInt(r.substring(6, 7)); } catch (Throwable e) { return 0; }
    }

    private void mostrar() {
        int melhor = 0;
        for (int v = 1; v <= 6; v++) melhor = Math.max(melhor, etapa(ler(v)));
        titulo.setTextColor(melhor >= 3 ? Color.rgb(0, 130, 0) : melhor >= 2 ? Color.rgb(200, 120, 0) : Color.rgb(190, 0, 0));
        titulo.setText((atual <= 6 ? "Testando " + atual + " de 6...\n" : "Pronto\n")
            + "Melhor: etapa " + melhor + " de 5 (" + ETAPAS[melhor] + ")\nkit " + BuildConfig.KIT);
        corpo.setText(relatorio(false));
    }

    private String relatorio(boolean completo) {
        StringBuilder s = new StringBuilder();
        s.append("Teste do kit DJI ").append(BuildConfig.KIT).append(" geração ").append(BuildConfig.VERSION_CODE).append('\n');
        s.append("Android ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(") ")
            .append(Build.MODEL).append(" ").append(Build.DISPLAY).append('\n');
        s.append("ART: ").append(apex("com.google.android.art")).append('\n');
        for (int v = 1; v <= 6; v++) {
            String r = ler(v);
            int e = etapa(r);
            s.append("\n").append(v).append(". ").append(Kit.NOMES[v]).append(": etapa ").append(e)
                .append(" (").append(ETAPAS[e]).append(")").append(r.isEmpty() ? " ainda não rodou" : "").append('\n');
            if (completo || e >= 2) {
                String[] linhas = r.split("\n");
                for (int i = 1; i < linhas.length && i < 25; i++) s.append("   ").append(linhas[i]).append('\n');
            } else if (!r.isEmpty()) {
                String[] linhas = r.split("\n");
                for (int i = 1; i < linhas.length && i < 4; i++) s.append("   ").append(linhas[i]).append('\n');
            }
        }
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

    /** Abre o formulário do GitHub já preenchido; a pessoa só toca em "Create". */
    private void enviarResultado() {
        String corpoTxt = relatorio(true);
        if (corpoTxt.length() > 6000) corpoTxt = corpoTxt.substring(0, 6000);
        String tituloTxt = "Resultado do teste do kit " + BuildConfig.KIT + " geração " + BuildConfig.VERSION_CODE;
        String url = "https://github.com/" + Atualizador.REPO + "/issues/new?labels=&title=" + Uri.encode(tituloTxt)
            + "&body=" + Uri.encode("```\n" + corpoTxt + "\n```");
        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
    }

    private void procurarRodada() {
        new Thread(() -> {
            try {
                String[] r = Atualizador.procurar();
                if (r != null && Integer.parseInt(r[0]) > BuildConfig.VERSION_CODE) {
                    h.post(() -> {
                        aviso.setText("Há uma rodada nova de testes (geração " + r[0] + ").");
                        proximaRodada.setText("Baixar e instalar a geração " + r[0]);
                        proximaRodada.setVisibility(android.view.View.VISIBLE);
                        proximaRodada.setOnClickListener(x -> {
                            proximaRodada.setEnabled(false);
                            new Thread(() -> {
                                try { Atualizador.instalar(this, r[1], m -> h.post(() -> aviso.setText(m))); }
                                catch (Throwable e) { h.post(() -> { aviso.setText("Não consegui baixar: " + e); proximaRodada.setEnabled(true); }); }
                            }).start();
                        });
                    });
                } else {
                    h.post(() -> aviso.setText("Esta é a rodada mais nova (geração " + BuildConfig.VERSION_CODE + ")."));
                }
            } catch (Throwable e) {
                h.post(() -> aviso.setText("Não consegui procurar rodada nova: " + e.getMessage()));
            }
        }).start();
    }
}
