package io.github.rms0911.moneytrack;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import androidx.biometric.BiometricManager;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

/**
 * Bloqueio por digital do MoneyTrack (RECEITA_APPS_MONEYTRACK §2.5; copiado do InvestTrack §96).
 *
 * Quem tranca é a MainActivity (ao abrir o app e ao voltar depois de TRAVA_MS fora). Este plugin
 * só deixa a página ver o estado e ligar/desligar. A escolha mora nas preferências DO APP — não no
 * estado da página e não no backup —, então o principal e o TESTE têm cada um a sua.
 *
 * "Digital" aqui é a digital OU o bloqueio de tela do próprio Android (PIN, senha, desenho):
 * BIOMETRIC_WEAK | DEVICE_CREDENTIAL. Sem nenhum dos dois cadastrado não há com o que travar, e a
 * trava fica inativa (nunca prende o usuário fora do app).
 */
@CapacitorPlugin(name = "Trava")
public class TravaPlugin extends Plugin {

    static final String PREFS = "moneytrack_trava";
    static final int AUTENTICADORES =
        BiometricManager.Authenticators.BIOMETRIC_WEAK | BiometricManager.Authenticators.DEVICE_CREDENTIAL;
    static final String SEM_BLOQUEIO =
        "O Android não tem digital nem bloqueio de tela (PIN, senha ou desenho) cadastrado. "
            + "Cadastre em Configurações do Android › Segurança e volte aqui.";

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Ligada por padrão: o Rodrigo pediu o bloqueio (REGRAS §10). Desliga-se no card de Configurações. */
    static boolean ligada(Context c) {
        return prefs(c).getBoolean("ligada", true);
    }

    static void setLigada(Context c, boolean v) {
        prefs(c).edit().putBoolean("ligada", v).apply();
    }

    static boolean podeAutenticar(Context c) {
        try {
            return BiometricManager.from(c).canAuthenticate(AUTENTICADORES) == BiometricManager.BIOMETRIC_SUCCESS;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Trava de verdade só com as duas coisas: a vontade (ligada) e o meio (algo cadastrado). */
    static boolean ativa(Context c) {
        return ligada(c) && podeAutenticar(c);
    }

    private JSObject estado() {
        Context c = getContext();
        boolean pode = podeAutenticar(c);
        JSObject o = new JSObject();
        o.put("disponivel", pode);
        o.put("ligada", ligada(c));
        o.put("minutos", MainActivity.TRAVA_MS / 60000L);
        o.put("motivo", pode ? "" : SEM_BLOQUEIO);
        return o;
    }

    @PluginMethod
    public void status(PluginCall call) {
        call.resolve(estado());
    }

    @PluginMethod
    public void ligar(PluginCall call) {
        Boolean v = call.getBoolean("ligada", null);
        if (v == null) {
            call.reject("Informe ligada (true ou false).", "ARG");
            return;
        }
        if (v && !podeAutenticar(getContext())) {
            call.reject(SEM_BLOQUEIO, "SEM_BLOQUEIO");
            return;
        }
        setLigada(getContext(), v);
        call.resolve(estado());
    }

    /** Tranca na hora — é o botão "Bloquear agora (para testar)" do card. */
    @PluginMethod
    public void bloquear(PluginCall call) {
        final Activity a = getActivity();
        if (!(a instanceof MainActivity)) {
            call.reject("A tela do app não está disponível.", "SEM_TELA");
            return;
        }
        if (!ativa(getContext())) {
            call.reject("O bloqueio está desligado ou o Android não tem digital nem PIN cadastrado.", "DESLIGADA");
            return;
        }
        a.runOnUiThread(() -> ((MainActivity) a).travaAgora());
        call.resolve();
    }
}
