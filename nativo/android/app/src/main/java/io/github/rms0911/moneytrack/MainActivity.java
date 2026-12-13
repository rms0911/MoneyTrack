package io.github.rms0911.moneytrack;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.EdgeToEdge;
import androidx.biometric.BiometricPrompt;
import androidx.core.content.ContextCompat;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {

    private ConnectivityManager.NetworkCallback redeCallback;

    // ── RECEITA §2.5: bloqueio por digital ─────────────────────────────────────────────────────────
    /** Fora por ESTE tempo ou mais, a volta pede a digital de novo (decisão do Rodrigo, REGRAS §10 do MoneyTrack). */
    static final long TRAVA_MS = 5L * 60L * 1000L;
    private boolean travada = false;
    // Enquanto a digital ou o PIN estão na tela, a ida e a volta do app NÃO contam: o PIN do
    // Android abre uma tela própria, e o app passa por onStop/onStart só por causa dela.
    private boolean autenticando = false;
    // Pedir sozinho só quando a trava acabou de fechar. Se o usuário cancelar, o pedido não volta
    // sozinho a cada retorno (seria um laço): fica o botão "Desbloquear".
    private boolean pedirAoVoltar = false;
    private long saiuEm = 0L;
    private FrameLayout capa;
    private TextView capaMsg;
    private BiometricPrompt prompt;
    private OnBackPressedCallback voltaTravado;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // O plugin das pastas (backup automático, PDFs) — registrado antes de a ponte subir.
        // O das notificações (@capacitor/local-notifications, RECEITA §2.6) vem do npm e o Capacitor o
        // registra sozinho.
        registerPlugin(PastaPlugin.class);
        registerPlugin(TravaPlugin.class);
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        // O MoneyTrack tem largura de projeto de 980px (<meta viewport width=980>, REGRAS §9 —
        // §36.4f). O Chrome respeita essa meta; o WebView só respeita com a "wide viewport"
        // ligada. Sem isto o app abriria espremido em ~400px, como o Chrome sem o modo
        // "site para computador".
        WebSettings ws = getBridge().getWebView().getSettings();
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);
        acompanhaRede();
        preparaTrava();
        // Abrir o app (processo novo) é sempre "ao abrir": pede a digital se a trava estiver ativa.
        if (TravaPlugin.ativa(this)) trava();
    }

    // ── RECEITA §2.5: a trava ──────────────────────────────────────────────────────────────────────
    // Uma capa opaca por cima de tudo (a página carrega por baixo, normalmente) e o pedido do
    // próprio Android. Regras que valem mais que o resto:
    //  1. Nunca prende o usuário fora do app: erro do APARELHO (sem sensor, nada cadastrado, falha
    //     do fornecedor) destrava. Só o que depende do usuário (cancelar, errar demais, demorar)
    //     mantém a capa, com o botão "Desbloquear".
    //  2. A contagem dos 5 minutos começa no onStop (o app saiu da tela), não no onPause.
    private void preparaTrava() {
        voltaTravado = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                // Travado, "voltar" só manda o app para trás: não navega na página escondida.
                moveTaskToBack(true);
            }
        };
        getOnBackPressedDispatcher().addCallback(this, voltaTravado);
        // Criado UMA vez, no onCreate, como pede o androidx.biometric.
        prompt = new BiometricPrompt(this, ContextCompat.getMainExecutor(this), new BiometricPrompt.AuthenticationCallback() {
            @Override
            public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                autenticando = false;
                destrava();
            }

            @Override
            public void onAuthenticationError(int codigo, CharSequence texto) {
                autenticando = false;
                if (dependeDoUsuario(codigo)) {
                    if (capaMsg != null) capaMsg.setText("Toque em Desbloquear para usar a digital ou o PIN do celular.");
                } else {
                    destrava(); // regra 1: problema do aparelho nunca tranca o usuário fora
                }
            }

            @Override
            public void onAuthenticationFailed() {
                // digital não reconhecida: o próprio pedido do Android continua na tela
            }
        });
    }

    static boolean dependeDoUsuario(int codigo) {
        switch (codigo) {
            case BiometricPrompt.ERROR_USER_CANCELED:
            case BiometricPrompt.ERROR_CANCELED:
            case BiometricPrompt.ERROR_NEGATIVE_BUTTON:
            case BiometricPrompt.ERROR_TIMEOUT:
            case BiometricPrompt.ERROR_LOCKOUT:
            case BiometricPrompt.ERROR_LOCKOUT_PERMANENT:
                return true;
            default:
                return false;
        }
    }

    private void trava() {
        travada = true;
        pedirAoVoltar = true;
        mostraCapa();
        if (voltaTravado != null) voltaTravado.setEnabled(true);
    }

    /** O botão "Bloquear agora (para testar)" do card. */
    void travaAgora() {
        trava();
        pedirAoVoltar = false;
        capa.post(this::pede);
    }

    private void destrava() {
        travada = false;
        pedirAoVoltar = false;
        if (capa != null) capa.setVisibility(View.GONE);
        if (voltaTravado != null) voltaTravado.setEnabled(false);
    }

    private void pede() {
        if (autenticando || !travada) return;
        if (!TravaPlugin.podeAutenticar(this)) { // descadastraram a digital e o PIN: regra 1
            destrava();
            return;
        }
        CharSequence nome = getApplicationInfo().loadLabel(getPackageManager());
        BiometricPrompt.PromptInfo info = new BiometricPrompt.PromptInfo.Builder()
            .setTitle(nome)
            .setSubtitle("Desbloqueie para ver a carteira")
            .setAllowedAuthenticators(TravaPlugin.AUTENTICADORES)
            .build();
        autenticando = true;
        try {
            prompt.authenticate(info);
        } catch (RuntimeException e) {
            autenticando = false;
            destrava(); // regra 1
        }
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private void mostraCapa() {
        if (capa == null) {
            capa = new FrameLayout(this);
            capa.setBackgroundColor(Color.parseColor("#0f172a"));
            capa.setClickable(true); // engole os toques: nada passa para a página escondida
            capa.setFocusable(true);
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            col.setPadding(dp(32), 0, dp(32), 0);
            TextView ic = new TextView(this);
            ic.setText("\uD83D\uDD12");
            ic.setTextSize(TypedValue.COMPLEX_UNIT_SP, 48);
            ic.setGravity(Gravity.CENTER);
            TextView tit = new TextView(this);
            tit.setText(getApplicationInfo().loadLabel(getPackageManager()) + " bloqueado");
            tit.setTextColor(Color.WHITE);
            tit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
            tit.setTypeface(Typeface.DEFAULT_BOLD);
            tit.setGravity(Gravity.CENTER);
            tit.setPadding(0, dp(12), 0, dp(6));
            capaMsg = new TextView(this);
            capaMsg.setTextColor(Color.parseColor("#94a3b8"));
            capaMsg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            capaMsg.setGravity(Gravity.CENTER);
            capaMsg.setPadding(0, 0, 0, dp(20));
            Button b = new Button(this);
            b.setText("Desbloquear");
            b.setAllCaps(false);
            b.setOnClickListener(v -> pede());
            col.addView(ic);
            col.addView(tit);
            col.addView(capaMsg);
            col.addView(b, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            capa.addView(col, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
            addContentView(capa, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        capaMsg.setText("Desbloqueie com a digital ou com o PIN do celular.");
        capa.setVisibility(View.VISIBLE);
        capa.bringToFront();
    }

    @Override
    public void onStart() {
        super.onStart();
        if (!autenticando) {
            if (!travada && saiuEm > 0L && SystemClock.elapsedRealtime() - saiuEm >= TRAVA_MS && TravaPlugin.ativa(this)) trava();
            // Voltou ao app ainda travado (saiu no meio do pedido, ou cancelou e saiu): pede de novo.
            else if (travada) pedirAoVoltar = true;
            saiuEm = 0L;
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (travada && pedirAoVoltar && !autenticando) {
            pedirAoVoltar = false;
            capa.post(this::pede);
        }
    }

    @Override
    public void onStop() {
        // Regra 2: o relógio dos 5 minutos começa quando o app sai da tela — mas não por causa do
        // próprio PIN do Android, e não se ele já estiver travado.
        if (!autenticando && !travada) saiuEm = SystemClock.elapsedRealtime();
        super.onStop();
    }

    // ── RECEITA §2.1: o navigator.onLine do WebView só muda quando o app chama setNetworkAvailable.
    // Aqui a moldura ouve o Android e repassa: com rede → true, sem → false.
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
