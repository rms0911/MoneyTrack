package io.github.rms0911.moneytrack;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Bundle;
import android.webkit.WebSettings;
import android.webkit.WebView;
import androidx.activity.EdgeToEdge;
import com.getcapacitor.BridgeActivity;

/**
 * Moldura Android do MoneyTrack (RECEITA_APPS_MONEYTRACK §2.1; copiada do InvestTrack §91–§94).
 * O app CARREGA O ENDEREÇO PUBLICADO (capacitor.config.json → server.url): publicar a página
 * atualiza o app; APK novo só quando muda esta moldura.
 * Nesta versão: o plugin das pastas (backup automático ao sair, exportar). Digital e avisos
 * entram em versões próprias.
 */
public class MainActivity extends BridgeActivity {

    private ConnectivityManager.NetworkCallback redeCallback;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // 🔴 O plugin é registrado ANTES de a ponte subir (antes do super.onCreate).
        registerPlugin(PastaPlugin.class);
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        // O MoneyTrack tem largura de projeto de 980px (<meta viewport width=980>, REGRAS §9).
        // O Chrome respeita essa meta; o WebView só respeita com a "wide viewport" ligada. Sem
        // isto o app abriria espremido em ~400px.
        WebSettings ws = getBridge().getWebView().getSettings();
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
        acompanhaRede();
    }

    // O navigator.onLine do WebView só muda quando o app chama setNetworkAvailable. A moldura
    // ouve o Android e repassa: com rede → true, sem → false.
    private void acompanhaRede() {
        final ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return;
        avisaWebView(temRede(cm));
        redeCallback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(Network network) {
                avisaWebView(true);
            }

            @Override
            public void onLost(Network network) {
                // Perder UMA rede não é ficar sem rede (o Wi-Fi cai e o 4G assume): confere.
                avisaWebView(temRede(cm));
            }
        };
        try {
            cm.registerDefaultNetworkCallback(redeCallback);
        } catch (RuntimeException e) {
            redeCallback = null;
        }
    }

    private static boolean temRede(ConnectivityManager cm) {
        try {
            Network n = cm.getActiveNetwork();
            if (n == null) return false;
            NetworkCapabilities c = cm.getNetworkCapabilities(n);
            return c != null && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (RuntimeException e) {
            return true; // na dúvida, "tem rede": falta de conexão exige prova
        }
    }

    private void avisaWebView(final boolean online) {
        runOnUiThread(() -> {
            try {
                WebView wv = getBridge() == null ? null : getBridge().getWebView();
                if (wv != null) wv.setNetworkAvailable(online);
            } catch (RuntimeException e) {
                // a ponte pode já ter sido desmontada (app fechando)
            }
        });
    }

    @Override
    public void onDestroy() {
        if (redeCallback != null) {
            try {
                ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
                if (cm != null) cm.unregisterNetworkCallback(redeCallback);
            } catch (RuntimeException e) {
                // já desregistrado
            }
            redeCallback = null;
        }
        super.onDestroy();
    }
}
