package com.mapeador.kitteste;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONObject;

/** Procura a próxima rodada de testes nas versões publicadas do projeto e instala por cima. */
final class Atualizador {
    static final String REPO = "janiomarcos-creator/MapeadorMini3";

    private Atualizador() {}

    /** Nome do arquivo desta versão do kit na rodada publicada. */
    static String nomeArquivo() { return "teste-kit-" + BuildConfig.KIT + ".apk"; }

    /** Devolve {geração, url} da rodada mais nova, ou null. Roda fora da tela. */
    static String[] procurar() throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("https://api.github.com/repos/" + REPO + "/releases?per_page=10").openConnection();
        c.setRequestProperty("Accept", "application/vnd.github+json");
        c.setConnectTimeout(15000);
        c.setReadTimeout(15000);
        String txt;
        try (InputStream in = c.getInputStream()) { txt = new String(in.readAllBytes(), "UTF-8"); }
        JSONArray rels = new JSONArray(txt);
        int melhor = 0;
        String url = null;
        for (int i = 0; i < rels.length(); i++) {
            JSONObject r = rels.getJSONObject(i);
            String tag = r.optString("tag_name");
            if (!tag.startsWith("kit-g")) continue;
            int g;
            try { g = Integer.parseInt(tag.substring(5)); } catch (Throwable e) { continue; }
            if (g <= melhor) continue;
            JSONArray as = r.getJSONArray("assets");
            for (int j = 0; j < as.length(); j++) {
                JSONObject a = as.getJSONObject(j);
                if (nomeArquivo().equals(a.optString("name"))) { melhor = g; url = a.optString("browser_download_url"); }
            }
        }
        return url == null ? null : new String[]{String.valueOf(melhor), url};
    }

    /** Baixa e entrega ao instalador do Android, que pede a confirmação da pessoa. */
    static void instalar(Activity a, String url, Consumer<String> progresso) throws Exception {
        PackageInstaller pi = a.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams sp = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        sp.setAppPackageName(a.getPackageName());
        int id = pi.createSession(sp);
        try (PackageInstaller.Session s = pi.openSession(id)) {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setInstanceFollowRedirects(true);
            c.setConnectTimeout(20000);
            c.setReadTimeout(60000);
            long total = c.getContentLengthLong();
            try (InputStream in = c.getInputStream(); OutputStream out = s.openWrite("teste.apk", 0, total)) {
                byte[] b = new byte[1 << 16];
                long feito = 0, ultimo = 0;
                int n;
                while ((n = in.read(b)) > 0) {
                    out.write(b, 0, n);
                    feito += n;
                    if (feito - ultimo > 2_000_000) {
                        ultimo = feito;
                        progresso.accept("Baixando " + (feito / 1_000_000) + " de " + (total / 1_000_000) + " MB...");
                    }
                }
                s.fsync(out);
            }
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            PendingIntent pin = PendingIntent.getBroadcast(a, id, new Intent(a, Retorno.class), flags);
            progresso.accept("Download pronto. Confirme a instalação na janela do Android.");
            s.commit(pin.getIntentSender());
        }
    }

    public static class Retorno extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent i) {
            int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999);
            if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirmar = i.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirmar != null) {
                    confirmar.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    c.startActivity(confirmar);
                }
            }
        }
    }
}
