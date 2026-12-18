package io.github.rms0911.moneytrack;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.Base64;
import androidx.activity.result.ActivityResult;
import androidx.documentfile.provider.DocumentFile;
import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Pastas do MoneyTrack no app Android (RECEITA_APPS_MONEYTRACK §2.2; copiado do InvestTrack §92).
 *
 * O WebView não tem o showDirectoryPicker do Chrome. Aqui a pasta é escolhida pelo seletor do
 * sistema (ACTION_OPEN_DOCUMENT_TREE) e a permissão é GUARDADA DE VEZ — é o que permite o backup
 * automático, que no navegador é impossível (a permissão volta a "prompt" a cada sessão).
 *
 * Cada pasta mora numa CHAVE ("pasta", "pastaLocal", "arquivos"): a mesma divisão que a página já
 * usa no IndexedDB. O app TESTE tem outro applicationId, então outras preferências: as pastas de
 * um nunca são vistas pelo outro.
 *
 * A ÚNICA coisa que este plugin apaga são os backups automáticos antigos, e a trava disso mora
 * AQUI, não na página (RECEITA §2.3; REGRAS §10 do MoneyTrack): só nome que case exatamente "<prefixo>_auto_AAAA-MM-DD.json",
 * só depois de o arquivo do dia ter sido gravado, e nunca o que acabou de ser gravado.
 */
@CapacitorPlugin(name = "Pasta")
public class PastaPlugin extends Plugin {

    private static final String PREFS = "moneytrack_pastas";
    private static final Pattern CHAVE_OK = Pattern.compile("^[A-Za-z]{1,20}$");
    // Nome de arquivo: sem barra, sem nada que vire caminho. É o que a página gera.
    private static final Pattern NOME_OK = Pattern.compile("^[A-Za-z0-9._ ()-]{1,120}$");
    private static final Pattern PREFIXO_OK = Pattern.compile("^[a-z0-9_]{1,40}$");
    private static final Pattern DATA_OK = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}$");

    private SharedPreferences prefs() {
        return getContext().getSharedPreferences(PREFS, Activity.MODE_PRIVATE);
    }

    private Uri uriDe(String chave) {
        String s = prefs().getString(chave, null);
        return s == null ? null : Uri.parse(s);
    }

    private boolean temPermissao(Uri uri) {
        for (UriPermission p : getContext().getContentResolver().getPersistedUriPermissions()) {
            if (p.getUri().equals(uri) && p.isWritePermission()) return true;
        }
        return false;
    }

    // ── a saída de que a página fica sabendo que o app foi para segundo plano ──────────────
    // O visibilitychange do WebView já avisa; este é o segundo sinal, independente dele. A página
    // ignora o repetido (só grava se o conteúdo mudou desde a última gravação).
    @Override
    protected void handleOnPause() {
        super.handleOnPause();
        notifyListeners("pausa", new JSObject());
    }

    // v2.23 — a versão desta moldura, para a página mostrar "App Android x.y.z" ao lado da
    // versão da página. O versionName do robô é "<VERSAO>.<execução>"; a página corta a execução.
    @PluginMethod
    public void versao(PluginCall call) {
        JSObject r = new JSObject();
        try {
            PackageInfo p = getContext().getPackageManager().getPackageInfo(getContext().getPackageName(), 0);
            r.put("versao", p.versionName == null ? "" : p.versionName);
        } catch (Exception e) {
            r.put("versao", "");
        }
        call.resolve(r);
    }

    @PluginMethod
    public void escolher(PluginCall call) {
        String chave = call.getString("chave", "");
        if (!CHAVE_OK.matcher(chave).matches()) {
            call.reject("Chave de pasta inválida.", "CHAVE");
            return;
        }
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION |
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION |
            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION |
            Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
        );
        Uri ant = uriDe(chave);
        if (ant != null) {
            try {
                Uri doc = DocumentsContract.buildDocumentUriUsingTree(ant, DocumentsContract.getTreeDocumentId(ant));
                i.putExtra(DocumentsContract.EXTRA_INITIAL_URI, doc);
            } catch (Exception ignorado) {
                // começar na pasta anterior é conforto; sem ele o seletor abre do jeito padrão
            }
        }
        startActivityForResult(call, i, "escolhido");
    }

    @ActivityCallback
    private void escolhido(PluginCall call, ActivityResult result) {
        if (call == null) return;
        Intent data = result.getData();
        if (result.getResultCode() != Activity.RESULT_OK || data == null || data.getData() == null) {
            call.reject("Cancelado.", "CANCELADO");
            return;
        }
        String chave = call.getString("chave", "");
        Uri uri = data.getData();
        ContentResolver cr = getContext().getContentResolver();
        try {
            cr.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (SecurityException e) {
            call.reject("O Android não deixou guardar a permissão desta pasta. Escolha outra.", "SEM_PERMISSAO");
            return;
        }
        DocumentFile dir = DocumentFile.fromTreeUri(getContext(), uri);
        String nome = (dir != null && dir.getName() != null) ? dir.getName() : "pasta";
        prefs().edit().putString(chave, uri.toString()).putString(chave + "_nome", nome).apply();
        JSObject r = new JSObject();
        r.put("ok", true);
        r.put("nome", nome);
        call.resolve(r);
    }

    @PluginMethod
    public void status(PluginCall call) {
        String chave = call.getString("chave", "");
        JSObject r = new JSObject();
        Uri uri = CHAVE_OK.matcher(chave).matches() ? uriDe(chave) : null;
        if (uri == null) {
            r.put("ok", false);
            call.resolve(r);
            return;
        }
        // O nome vem do que foi guardado na escolha: consultar o provedor aqui (Drive sem rede)
        // poderia demorar ou falhar, e a tela só precisa saber o nome e se ainda há permissão.
        r.put("nome", prefs().getString(chave + "_nome", "pasta"));
        r.put("ok", temPermissao(uri));
        call.resolve(r);
    }

    @PluginMethod
    public void esquecer(PluginCall call) {
        String chave = call.getString("chave", "");
        if (!CHAVE_OK.matcher(chave).matches()) {
            call.reject("Chave de pasta inválida.", "CHAVE");
            return;
        }
        Uri uri = uriDe(chave);
        prefs().edit().remove(chave).remove(chave + "_nome").apply();
        // Esquecer remove a REFERÊNCIA, não arquivos (BACKUP_NUVEM.md §4.6). A permissão só é
        // devolvida ao Android se nenhuma outra chave aponta para a mesma pasta.
        if (uri != null && !prefs().getAll().containsValue(uri.toString())) {
            try {
                getContext().getContentResolver().releasePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (Exception ignorado) {}
        }
        call.resolve(new JSObject());
    }

    private static String mimeDe(String nome) {
        String n = nome.toLowerCase();
        if (n.endsWith(".pdf")) return "application/pdf";
        if (n.endsWith(".json")) return "application/json";
        return "application/octet-stream";
    }

    /** Grava (cria ou substitui) um arquivo na pasta da chave. Devolve a data que o ARQUIVO registrou. */
    private JSObject grava(String chave, String nome, byte[] dados) throws Exception {
        if (!CHAVE_OK.matcher(chave).matches()) throw new ErroPasta("Chave de pasta inválida.", "CHAVE");
        if (!NOME_OK.matcher(nome).matches()) throw new ErroPasta("Nome de arquivo inválido: " + nome, "NOME");
        Uri uri = uriDe(chave);
        if (uri == null) throw new ErroPasta("Nenhuma pasta escolhida ainda.", "SEM_PASTA");
        if (!temPermissao(uri)) throw new ErroPasta("O Android não tem mais permissão para esta pasta. Escolha a pasta de novo.", "SEM_PERMISSAO");
        DocumentFile dir = DocumentFile.fromTreeUri(getContext(), uri);
        if (dir == null || !dir.exists()) throw new ErroPasta("A pasta não foi encontrada — pode ter sido renomeada ou removida. Escolha a pasta de novo.", "NAO_ACHOU");
        DocumentFile f = dir.findFile(nome);
        if (f == null) f = dir.createFile(mimeDe(nome), nome);
        if (f == null) throw new ErroPasta("Não foi possível criar o arquivo na pasta.", "CRIAR");
        ContentResolver cr = getContext().getContentResolver();
        OutputStream os;
        try {
            os = cr.openOutputStream(f.getUri(), "wt");      // trunca: substitui o conteúdo
        } catch (Exception e) {
            os = null;
        }
        if (os == null) os = cr.openOutputStream(f.getUri(), "w");
        if (os == null) throw new ErroPasta("O Android não abriu o arquivo para gravação.", "ABRIR");
        try {
            os.write(dados);
            os.flush();
        } finally {
            os.close();
        }
        JSObject r = new JSObject();
        r.put("nome", f.getName() != null ? f.getName() : nome);
        r.put("pasta", prefs().getString(chave + "_nome", "pasta"));
        long lm = 0;
        try { lm = f.lastModified(); } catch (Exception ignorado) {}
        if (lm > 0) r.put("lastModified", lm);
        return r;
    }

    private static class ErroPasta extends Exception {
        final String codigo;
        ErroPasta(String msg, String codigo) { super(msg); this.codigo = codigo; }
    }

    private void falha(PluginCall call, Exception e) {
        if (e instanceof ErroPasta) call.reject(e.getMessage(), ((ErroPasta) e).codigo);
        else call.reject("Falha ao gravar: " + e.getMessage(), "FALHA", e);
    }

    @PluginMethod
    public void gravar(PluginCall call) {
        String chave = call.getString("chave", "");
        String nome = call.getString("nome", "");
        String texto = call.getString("texto");
        String b64 = call.getString("base64");
        try {
            byte[] dados;
            if (b64 != null) dados = Base64.decode(b64, Base64.DEFAULT);
            else if (texto != null) dados = texto.getBytes(StandardCharsets.UTF_8);
            else throw new ErroPasta("Nada para gravar.", "VAZIO");
            call.resolve(grava(chave, nome, dados));
        } catch (Exception e) {
            falha(call, e);
        }
    }

    /**
     * Lê um arquivo da pasta da chave (o arquivo único que o celular e o PC dividem — RECEITA §2.4). Só
     * LÊ — nunca cria nem apaga. Arquivo ausente rejeita com NAO_ACHOU, que a página trata como
     * "ainda não existe". Teto de 50 MB: um backup do MoneyTrack tem menos de 1 MB.
     */
    @PluginMethod
    public void ler(PluginCall call) {
        String chave = call.getString("chave", "");
        String nome = call.getString("nome", "");
        try {
            if (!CHAVE_OK.matcher(chave).matches()) throw new ErroPasta("Chave de pasta inválida.", "CHAVE");
            if (!NOME_OK.matcher(nome).matches()) throw new ErroPasta("Nome de arquivo inválido: " + nome, "NOME");
            Uri uri = uriDe(chave);
            if (uri == null) throw new ErroPasta("Nenhuma pasta escolhida ainda.", "SEM_PASTA");
            if (!temPermissao(uri)) throw new ErroPasta("O Android não tem mais permissão para esta pasta. Escolha a pasta de novo.", "SEM_PERMISSAO");
            DocumentFile dir = DocumentFile.fromTreeUri(getContext(), uri);
            if (dir == null || !dir.exists()) throw new ErroPasta("A pasta não foi encontrada — pode ter sido renomeada ou removida. Escolha a pasta de novo.", "NAO_ACHOU_PASTA");
            DocumentFile f = dir.findFile(nome);
            if (f == null || !f.isFile()) throw new ErroPasta("Arquivo não encontrado.", "NAO_ACHOU");
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            try (InputStream in = getContext().getContentResolver().openInputStream(f.getUri())) {
                if (in == null) throw new ErroPasta("O Android não abriu o arquivo para leitura.", "ABRIR");
                byte[] b = new byte[65536];
                int n;
                while ((n = in.read(b)) > 0) {
                    buf.write(b, 0, n);
                    if (buf.size() > 50 * 1024 * 1024) throw new ErroPasta("Arquivo grande demais.", "GRANDE");
                }
            }
            JSObject r = new JSObject();
            r.put("nome", nome);
            r.put("texto", new String(buf.toByteArray(), StandardCharsets.UTF_8));
            long lm = 0;
            try { lm = f.lastModified(); } catch (Exception ignorado) {}
            if (lm > 0) r.put("lastModified", lm);
            call.resolve(r);
        } catch (Exception e) {
            if (e instanceof ErroPasta) call.reject(e.getMessage(), ((ErroPasta) e).codigo);
            else call.reject("Falha ao ler: " + e.getMessage(), "FALHA", e);
        }
    }

    /**
     * Backup automático (RECEITA §2.3): grava <prefixo>_auto_<data>.json e mantém só os N mais recentes.
     * Gravar e apagar numa chamada só: a página pode ser suspensa pelo Android logo depois de ir
     * para segundo plano, e uma retenção feita em duas idas e voltas poderia ficar pela metade.
     */
    @PluginMethod
    public void gravarAuto(PluginCall call) {
        String chave = call.getString("chave", "");
        String prefixo = call.getString("prefixo", "");
        String data = call.getString("data", "");
        String texto = call.getString("texto");
        int manter = call.getInt("manter", 3);
        try {
            if (!PREFIXO_OK.matcher(prefixo).matches()) throw new ErroPasta("Prefixo inválido.", "PREFIXO");
            if (!DATA_OK.matcher(data).matches()) throw new ErroPasta("Data inválida.", "DATA");
            if (texto == null || texto.isEmpty()) throw new ErroPasta("Nada para gravar.", "VAZIO");
            if (manter < 1) manter = 1;
            if (manter > 30) manter = 30;
            String nome = prefixo + "_auto_" + data + ".json";
            JSObject r = grava(chave, nome, texto.getBytes(StandardCharsets.UTF_8));

            // 🔴 A trava da exceção à regra "o app nunca apaga nada" (BACKUP_NUVEM.md §4.6; REGRAS §10).
            Pattern auto = Pattern.compile("^" + Pattern.quote(prefixo) + "_auto_\\d{4}-\\d{2}-\\d{2}\\.json$");
            JSArray apagados = new JSArray();
            List<String> erros = new ArrayList<>();
            DocumentFile dir = DocumentFile.fromTreeUri(getContext(), uriDe(chave));
            if (dir != null) {
                List<DocumentFile> autos = new ArrayList<>();
                for (DocumentFile f : dir.listFiles()) {
                    String n = f.getName();
                    if (n != null && f.isFile() && auto.matcher(n).matches()) autos.add(f);
                }
                // AAAA-MM-DD no nome: a ordem alfabética é a ordem das datas.
                Collections.sort(autos, (a, b) -> b.getName().compareTo(a.getName()));
                for (int k = manter; k < autos.size(); k++) {
                    DocumentFile f = autos.get(k);
                    if (nome.equals(f.getName())) continue;   // nunca o que acabou de ser gravado
                    try {
                        if (f.delete()) apagados.put(f.getName());
                        else erros.add(f.getName());
                    } catch (Exception e) {
                        erros.add(f.getName());
                    }
                }
            }
            r.put("apagados", apagados);
            if (!erros.isEmpty()) r.put("naoApagados", new JSArray(erros));
            call.resolve(r);
        } catch (Exception e) {
            falha(call, e);
        }
    }
}
