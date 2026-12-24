// MoneyTrack — moldura do Windows (Tauri 2). RECEITA_APPS_MONEYTRACK §3; copiada do InvestTrack
// (CLAUDE.md §97/§98 de lá) e trocados endereço, identificador, nomes e textos.
//
// A janela abre o ENDEREÇO PUBLICADO: uma publicação só atualiza Android, Windows e
// PWA; instalador novo só quando muda esta moldura. A ponte (ponte.js) apresenta à página o
// mesmo plugin "Pasta" do app Android, implementado aqui pelos comandos abaixo.
//
// A pasta escolhida é guardada DE VEZ (caminho num arquivo de configuração do app), o que torna
// possível o backup automático ao fechar. A ÚNICA coisa que esta moldura apaga são os backups
// automáticos antigos, e a trava mora AQUI (como no Java do Android, InvestTrack §92.3): só nome que case
// exatamente "<prefixo>_auto_AAAA-MM-DD.json", só depois de gravar o do dia, nunca o recém-gravado.
//
// Já na 1.0.0: Windows Hello (plugin "Trava", a mesma conversa do Android) e avisos com o app
// aberto (plugin "LocalNotifications" de faz de conta, por cima dos avisos do Windows).
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

use base64::Engine;
use regex::Regex;
use serde::Serialize;
use serde_json::{json, Map, Value};
use std::fs;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::time::{Duration, SystemTime, UNIX_EPOCH};
use tauri::{AppHandle, Manager, WebviewUrl, WebviewWindowBuilder, WindowEvent};
use tauri_plugin_dialog::DialogExt;

mod sistema;

const URL_APP: &str = "https://rms0911.github.io/MoneyTrack/";
const PRAZO_FECHAR_MS: u64 = 20_000;
static FECHANDO: AtomicBool = AtomicBool::new(false);
// O "AppUserModelID" dos avisos: o MESMO identificador que o instalador grava no atalho do
// menu Iniciar. É por ele que o Windows sabe de quem é o aviso.
const AUMID: &str = "io.github.rms0911.moneytrack";
// Windows Hello: ao abrir e ao voltar depois de TRAVA_MIN minutos fora — o mesmo número
// da página (TRAVA_MIN) e do Android (TRAVA_MS). "Fora" = janela minimizada ou atrás de outra.
const TRAVA_MIN: u64 = 5;
const TRAVA_MS: u64 = TRAVA_MIN * 60_000;
static TRAVADO: AtomicBool = AtomicBool::new(false);
static AUTENTICANDO: AtomicBool = AtomicBool::new(false);
static SAIU_MS: AtomicU64 = AtomicU64::new(0);
// Avisos que caíram com o app fechado aparecem ao abrir, se forem destes últimos dias.
const ATRASO_MAX_DIAS: u64 = 7;

#[derive(Serialize, Debug)]
struct Erro {
    code: String,
    message: String,
}
fn erro(code: &str, message: &str) -> Erro {
    Erro { code: code.into(), message: message.into() }
}
type R = Result<Value, Erro>;

fn chave_ok(c: &str) -> bool {
    Regex::new(r"^[A-Za-z]{1,20}$").unwrap().is_match(c)
}
fn nome_ok(nome: &str) -> bool {
    if nome == "." || nome == ".." {
        return false;
    }
    Regex::new(r"^[A-Za-z0-9._ ()-]{1,120}$").unwrap().is_match(nome)
}

// ── onde as pastas escolhidas ficam guardadas ────────────────────────────────
fn arq_cfg(app: &AppHandle) -> Option<PathBuf> {
    app.path().app_config_dir().ok().map(|d| d.join("pastas.json"))
}
fn le_cfg(app: &AppHandle) -> Map<String, Value> {
    arq_cfg(app)
        .and_then(|p| fs::read_to_string(p).ok())
        .and_then(|s| serde_json::from_str::<Value>(&s).ok())
        .and_then(|v| v.as_object().cloned())
        .unwrap_or_default()
}
fn grava_cfg(app: &AppHandle, m: &Map<String, Value>) -> Result<(), Erro> {
    let p = arq_cfg(app).ok_or_else(|| erro("FALHA", "Sem pasta de configuração do app."))?;
    if let Some(d) = p.parent() {
        let _ = fs::create_dir_all(d);
    }
    fs::write(&p, serde_json::to_string_pretty(&Value::Object(m.clone())).unwrap_or_default())
        .map_err(|e| erro("FALHA", &format!("Não foi possível guardar a pasta escolhida: {e}")))
}
fn pasta_de(app: &AppHandle, chave: &str) -> Result<PathBuf, Erro> {
    if !chave_ok(chave) {
        return Err(erro("CHAVE", "Chave de pasta inválida."));
    }
    let cfg = le_cfg(app);
    let p = cfg
        .get(chave)
        .and_then(|v| v.as_str())
        .ok_or_else(|| erro("SEM_PASTA", "Nenhuma pasta escolhida ainda."))?;
    let d = PathBuf::from(p);
    if !d.is_dir() {
        return Err(erro(
            "NAO_ACHOU_PASTA",
            "A pasta não foi encontrada — pode ter sido renomeada ou removida. Escolha a pasta de novo.",
        ));
    }
    Ok(d)
}
fn nome_da_pasta(d: &Path) -> String {
    d.file_name()
        .map(|n| n.to_string_lossy().to_string())
        .filter(|s| !s.is_empty())
        .unwrap_or_else(|| d.to_string_lossy().to_string())
}
fn data_ms(p: &Path) -> Option<u64> {
    fs::metadata(p)
        .ok()?
        .modified()
        .ok()?
        .duration_since(UNIX_EPOCH)
        .ok()
        .map(|d| d.as_millis() as u64)
}

// ── os comandos do plugin "Pasta" ────────────────────────────────────────────
#[tauri::command]
async fn pasta_escolher(app: AppHandle, chave: String) -> R {
    if !chave_ok(&chave) {
        return Err(erro("CHAVE", "Chave de pasta inválida."));
    }
    let escolhida = app.dialog().file().set_title("Escolha a pasta").blocking_pick_folder();
    let d = match escolhida.and_then(|f| f.into_path().ok()) {
        Some(d) => d,
        None => return Err(erro("CANCELADO", "Cancelado.")),
    };
    let mut cfg = le_cfg(&app);
    cfg.insert(chave, Value::String(d.to_string_lossy().to_string()));
    grava_cfg(&app, &cfg)?;
    Ok(json!({ "ok": true, "nome": nome_da_pasta(&d) }))
}

#[tauri::command]
fn pasta_status(app: AppHandle, chave: String) -> R {
    match pasta_de(&app, &chave) {
        Ok(d) => Ok(json!({ "ok": true, "nome": nome_da_pasta(&d) })),
        Err(_) => Ok(json!({ "ok": false })),
    }
}

// Esquecer remove a REFERÊNCIA, nunca arquivos (BACKUP_NUVEM.md §4.6).
#[tauri::command]
fn pasta_esquecer(app: AppHandle, chave: String) -> R {
    if !chave_ok(&chave) {
        return Err(erro("CHAVE", "Chave de pasta inválida."));
    }
    let mut cfg = le_cfg(&app);
    cfg.remove(&chave);
    grava_cfg(&app, &cfg)?;
    Ok(json!({}))
}

fn grava(app: &AppHandle, chave: &str, nome: &str, dados: &[u8]) -> R {
    if !nome_ok(nome) {
        return Err(erro("NOME", &format!("Nome de arquivo inválido: {nome}")));
    }
    let d = pasta_de(app, chave)?;
    let f = d.join(nome);
    fs::write(&f, dados).map_err(|e| erro("FALHA", &format!("Falha ao gravar: {e}")))?;
    let mut r = json!({ "nome": nome, "pasta": nome_da_pasta(&d) });
    if let Some(ms) = data_ms(&f) {
        r["lastModified"] = json!(ms);
    }
    Ok(r)
}

#[tauri::command]
fn pasta_gravar(app: AppHandle, chave: String, nome: String, texto: Option<String>, base64: Option<String>) -> R {
    let dados: Vec<u8> = if let Some(b) = base64 {
        base64::engine::general_purpose::STANDARD
            .decode(b.as_bytes())
            .map_err(|_| erro("VAZIO", "Conteúdo inválido."))?
    } else if let Some(t) = texto {
        t.into_bytes()
    } else {
        return Err(erro("VAZIO", "Nada para gravar."));
    };
    grava(&app, &chave, &nome, &dados)
}

// Lê um arquivo da pasta (InvestTrack §97: o arquivo único que o celular e o PC dividem). Só lê.
#[tauri::command]
fn pasta_ler(app: AppHandle, chave: String, nome: String) -> R {
    if !nome_ok(&nome) {
        return Err(erro("NOME", &format!("Nome de arquivo inválido: {nome}")));
    }
    let d = pasta_de(&app, &chave)?;
    let f = d.join(&nome);
    if !f.is_file() {
        return Err(erro("NAO_ACHOU", "Arquivo não encontrado."));
    }
    let texto = fs::read_to_string(&f).map_err(|e| erro("FALHA", &format!("Falha ao ler: {e}")))?;
    let mut r = json!({ "nome": nome, "texto": texto });
    if let Some(ms) = data_ms(&f) {
        r["lastModified"] = json!(ms);
    }
    Ok(r)
}

// Backup automático: grava <prefixo>_auto_<data>.json e mantém só os N mais recentes.
#[tauri::command]
fn pasta_gravar_auto(app: AppHandle, chave: String, prefixo: String, data: String, texto: String, manter: Option<i64>) -> R {
    if !Regex::new(r"^[a-z0-9_]{1,40}$").unwrap().is_match(&prefixo) {
        return Err(erro("PREFIXO", "Prefixo inválido."));
    }
    if !Regex::new(r"^\d{4}-\d{2}-\d{2}$").unwrap().is_match(&data) {
        return Err(erro("DATA", "Data inválida."));
    }
    if texto.is_empty() {
        return Err(erro("VAZIO", "Nada para gravar."));
    }
    let manter = manter.unwrap_or(3).clamp(1, 30) as usize;
    let nome = format!("{prefixo}_auto_{data}.json");
    let mut r = grava(&app, &chave, &nome, texto.as_bytes())?;

    // 🔴 A trava da exceção à regra "o app nunca apaga nada" (InvestTrack §92.3).
    let auto = Regex::new(&format!("^{}_auto_\\d{{4}}-\\d{{2}}-\\d{{2}}\\.json$", regex::escape(&prefixo))).unwrap();
    let d = pasta_de(&app, &chave)?;
    let mut autos: Vec<String> = fs::read_dir(&d)
        .map(|it| {
            it.filter_map(|e| e.ok())
                .filter(|e| e.path().is_file())
                .map(|e| e.file_name().to_string_lossy().to_string())
                .filter(|n| auto.is_match(n))
                .collect()
        })
        .unwrap_or_default();
    autos.sort_by(|a, b| b.cmp(a)); // AAAA-MM-DD no nome: ordem alfabética = ordem das datas
    let mut apagados: Vec<String> = Vec::new();
    let mut nao: Vec<String> = Vec::new();
    for n in autos.iter().skip(manter) {
        if *n == nome { continue; } // nunca o que acabou de ser gravado
        match fs::remove_file(d.join(n)) {
            Ok(_) => apagados.push(n.clone()),
            Err(_) => nao.push(n.clone()),
        }
    }
    r["apagados"] = json!(apagados);
    if !nao.is_empty() {
        r["naoApagados"] = json!(nao);
    }
    Ok(r)
}

fn agora_ms() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_millis() as u64).unwrap_or(0)
}
fn arq_app(app: &AppHandle, nome: &str) -> Option<PathBuf> {
    app.path().app_config_dir().ok().map(|d| d.join(nome))
}
fn le_json(app: &AppHandle, nome: &str) -> Option<Value> {
    arq_app(app, nome).and_then(|p| fs::read_to_string(p).ok()).and_then(|s| serde_json::from_str(&s).ok())
}
fn grava_json(app: &AppHandle, nome: &str, v: &Value) -> Result<(), Erro> {
    let p = arq_app(app, nome).ok_or_else(|| erro("FALHA", "Sem pasta de configuração do app."))?;
    if let Some(d) = p.parent() {
        let _ = fs::create_dir_all(d);
    }
    fs::write(&p, serde_json::to_string(v).unwrap_or_default()).map_err(|e| erro("FALHA", &format!("Não foi possível guardar: {e}")))
}
fn eval_main(app: &AppHandle, js: &str) {
    if let Some(w) = app.get_webview_window("main") {
        let _ = w.eval(js);
    }
}

// ── Windows Hello: o plugin "Trava" (InvestTrack §98) ─────────────────────────────────────
// Quem tranca é a MOLDURA, como no Android (InvestTrack §96.2): ela decide antes de a página aparecer. A
// escolha mora NESTE computador (trava.json), não no backup. Ligada por padrão.
fn trava_ligada(app: &AppHandle) -> bool {
    le_json(app, "trava.json").and_then(|v| v.get("ligada").and_then(|x| x.as_bool())).unwrap_or(true)
}
async fn hello_disponivel() -> (bool, String) {
    tauri::async_runtime::spawn_blocking(sistema::hello_disponivel)
        .await
        .unwrap_or((false, sistema::SEM_HELLO.into()))
}
fn trava_json(app: &AppHandle, disp: &(bool, String)) -> Value {
    json!({ "disponivel": disp.0, "ligada": trava_ligada(app), "motivo": disp.1, "minutos": TRAVA_MIN })
}
fn tranca(app: &AppHandle) {
    TRAVADO.store(true, Ordering::SeqCst);
    eval_main(app, "window.__mtTrava&&window.__mtTrava();");
}

// A ponte pergunta ao carregar a página: está trancado? Sem Windows Hello, destrava (InvestTrack §97.1:
// "se não houver meios de bloqueio, abrir normalmente").
#[tauri::command]
async fn trava_estado() -> R {
    if TRAVADO.load(Ordering::SeqCst) && !hello_disponivel().await.0 {
        TRAVADO.store(false, Ordering::SeqCst);
    }
    Ok(json!({ "travado": TRAVADO.load(Ordering::SeqCst) }))
}

#[tauri::command]
async fn trava_pedir(app: AppHandle) -> R {
    if !TRAVADO.load(Ordering::SeqCst) {
        return Ok(json!({ "travado": false }));
    }
    if AUTENTICANDO.swap(true, Ordering::SeqCst) {
        return Ok(json!({ "travado": true, "emCurso": true }));
    }
    // O pedido abre na thread da janela, sobre ela; a espera é fora dela.
    let (tx, rx) = std::sync::mpsc::channel();
    let hwnd: isize = janela_hwnd(&app);
    let _ = app.run_on_main_thread(move || {
        let _ = tx.send(sistema::hello_inicia(hwnd, "Desbloquear o MoneyTrack"));
    });
    let res = tauri::async_runtime::spawn_blocking(move || match rx.recv_timeout(Duration::from_secs(10)) {
        Ok(op) => sistema::hello_espera(op),
        Err(_) => sistema::Pedido::Destrava("O Windows Hello não abriu.".into()),
    })
    .await
    .unwrap_or(sistema::Pedido::Destrava("O Windows Hello não respondeu.".into()));
    SAIU_MS.store(0, Ordering::SeqCst); // a ida e a volta do pedido não contam como "fora"
    AUTENTICANDO.store(false, Ordering::SeqCst);
    match res {
        sistema::Pedido::Ok => {
            TRAVADO.store(false, Ordering::SeqCst);
            Ok(json!({ "travado": false }))
        }
        sistema::Pedido::Mantem(m) => Ok(json!({ "travado": true, "motivo": m })),
        sistema::Pedido::Destrava(m) => {
            TRAVADO.store(false, Ordering::SeqCst); // regra 1: problema do aparelho nunca tranca fora
            Ok(json!({ "travado": false, "motivo": m }))
        }
    }
}
#[cfg(windows)]
fn janela_hwnd(app: &AppHandle) -> isize {
    app.get_webview_window("main").and_then(|w| w.hwnd().ok()).map(|h| h.0 as isize).unwrap_or(0)
}
#[cfg(not(windows))]
fn janela_hwnd(_: &AppHandle) -> isize {
    0
}

#[tauri::command]
async fn trava_status(app: AppHandle) -> R {
    let d = hello_disponivel().await;
    Ok(trava_json(&app, &d))
}

#[tauri::command]
async fn trava_ligar(app: AppHandle, ligada: bool) -> R {
    let d = hello_disponivel().await;
    if ligada && !d.0 {
        return Err(erro("SEM_BLOQUEIO", &d.1));
    }
    grava_json(&app, "trava.json", &json!({ "ligada": ligada }))?;
    if !ligada {
        TRAVADO.store(false, Ordering::SeqCst);
    }
    Ok(trava_json(&app, &d))
}

#[tauri::command]
async fn trava_bloquear(app: AppHandle) -> R {
    let d = hello_disponivel().await;
    if !d.0 || !trava_ligada(&app) {
        return Err(erro("SEM_BLOQUEIO", if d.0 { "O bloqueio está desligado." } else { &d.1 }));
    }
    tranca(&app);
    Ok(json!({}))
}

// ── Avisos: o plugin "LocalNotifications" de faz de conta (InvestTrack §98) ──────────────
// Decisão do Rodrigo: no Windows, os avisos chegam COM O APP ABERTO. A agenda fica na ponte;
// aqui só se mostra o aviso e se guarda a lista, para mostrar ao abrir o que caiu com o app
// fechado.
#[derive(serde::Deserialize)]
struct Acao {
    id: String,
    titulo: String,
}
fn aviso_xml(titulo: &str, corpo: &str, acoes: &[Acao], extra: &Value) -> String {
    let e = sistema::xml_esc;
    let toque = json!({ "acao": "tap", "extra": extra }).to_string();
    let mut x = format!(
        "<toast launch=\"{}\"><visual><binding template=\"ToastGeneric\"><text>{}</text><text>{}</text></binding></visual>",
        e(&toque), e(titulo), e(corpo)
    );
    if !acoes.is_empty() {
        x.push_str("<actions>");
        for a in acoes.iter().take(5) {
            let arg = json!({ "acao": a.id, "extra": extra }).to_string();
            x.push_str(&format!("<action content=\"{}\" arguments=\"{}\" activationType=\"foreground\"/>", e(&a.titulo), e(&arg)));
        }
        x.push_str("</actions>");
    }
    x.push_str("</toast>");
    x
}
// Tocar no aviso (ou num botão) traz a janela para a frente e entrega a ação à página, no
// mesmo formato do plugin do Android. Com o app já
// fechado o Windows não tem a quem entregar: o toque só some com o aviso.
fn aviso_tocado(app: &AppHandle, args: &str) {
    let v: Value = serde_json::from_str(args).unwrap_or_else(|_| json!({ "acao": "tap" }));
    if let Some(w) = app.get_webview_window("main") {
        let _ = w.unminimize();
        let _ = w.show();
        let _ = w.set_focus();
        let _ = w.eval(&format!("window.__mtAvisoAcao&&window.__mtAvisoAcao({v});"));
    }
}

#[tauri::command]
fn aviso_mostrar(app: AppHandle, titulo: String, corpo: String, acoes: Option<Vec<Acao>>, extra: Option<Value>) -> R {
    let xml = aviso_xml(&titulo, &corpo, acoes.as_deref().unwrap_or(&[]), &extra.unwrap_or(json!({})));
    let a2 = app.clone();
    sistema::toast(AUMID, &xml, move |args| aviso_tocado(&a2, &args)).map_err(|e| erro("FALHA", &format!("O Windows não mostrou o aviso: {e}")))?;
    Ok(json!({}))
}

#[tauri::command]
fn aviso_permissao() -> R {
    Ok(json!({ "display": if sistema::toast_ligado(AUMID) { "granted" } else { "denied" } }))
}

#[tauri::command]
fn avisos_guardar(app: AppHandle, lista: Value) -> R {
    let l: Vec<Value> = lista.as_array().cloned().unwrap_or_default().into_iter().take(200).collect();
    grava_json(&app, "avisos.json", &Value::Array(l))?;
    Ok(json!({}))
}

// Ao abrir: os que venceram com o app fechado (dos últimos ATRASO_MAX_DIAS dias) saem da lista
// e voltam para a ponte mostrar; os futuros continuam agendados.
#[tauri::command]
fn avisos_atrasados(app: AppHandle) -> R {
    let agora = agora_ms();
    let lim = agora.saturating_sub(ATRASO_MAX_DIAS * 86_400_000);
    let l = le_json(&app, "avisos.json").and_then(|v| v.as_array().cloned()).unwrap_or_default();
    let at = |v: &Value| v.get("at").and_then(|x| x.as_u64()).unwrap_or(0);
    let atrasados: Vec<Value> = l.iter().filter(|v| at(v) <= agora && at(v) >= lim).cloned().collect();
    let futuros: Vec<Value> = l.into_iter().filter(|v| at(v) > agora).collect();
    grava_json(&app, "avisos.json", &Value::Array(futuros.clone()))?;
    Ok(json!({ "atrasados": atrasados, "futuros": futuros }))
}

// v2.23 — a versão desta moldura (a do instalador, vinda de windows/VERSAO), para a página
// mostrar "App Windows x.y.z" ao lado da versão da página.
#[tauri::command]
fn app_versao(app: AppHandle) -> R {
    // "loja": rodando do pacote da Microsoft Store (o robô confere que o pacote é o que ele testa).
    Ok(json!({ "versao": app.package_info().version.to_string(), "loja": sistema::empacotado() }))
}

#[tauri::command]
fn fechar_ok(app: AppHandle) {
    FECHANDO.store(true, Ordering::SeqCst);
    app.exit(0);
}

// 🔴 Só a página do MoneyTrack usa os comandos (REGRAS §10). A capability não consegue dizer isso: o
// Tauri compara o endereço pelo cabeçalho Origin, que vem SEM o caminho, e "/MoneyTrack/*" ali recusa
// tudo ("Command … not allowed by ACL"). O InvestTrack mora no mesmo site: o caminho se confere aqui.
fn endereco_ok(u: &tauri::Url) -> bool {
    u.scheme() == "https" && u.host_str() == Some("rms0911.github.io") && u.path().starts_with("/MoneyTrack/")
}
fn pagina_ok(invoke: &tauri::ipc::Invoke) -> bool {
    invoke.message.webview_ref().url().map(|u| endereco_ok(&u)).unwrap_or(false)
}

fn main() {
    let comandos: Box<dyn Fn(tauri::ipc::Invoke) -> bool + Send + Sync> = Box::new(tauri::generate_handler![
        pasta_escolher,
        pasta_status,
        pasta_esquecer,
        pasta_gravar,
        pasta_ler,
        pasta_gravar_auto,
        trava_estado,
        trava_pedir,
        trava_status,
        trava_ligar,
        trava_bloquear,
        aviso_mostrar,
        aviso_permissao,
        avisos_guardar,
        avisos_atrasados,
        app_versao,
        fechar_ok
    ]);
    tauri::Builder::default()
        .plugin(tauri_plugin_dialog::init())
        .invoke_handler(move |invoke| {
            if !pagina_ok(&invoke) {
                invoke.resolver.reject(erro("PAGINA", "Só a página do MoneyTrack usa a moldura."));
                return true;
            }
            comandos(invoke)
        })
        .setup(|app| {
            sistema::define_aumid(AUMID);
            // 🔴 Tranca ao ABRIR (processo novo), antes de a página existir. Sem Windows Hello,
            // a primeira pergunta da ponte (trava_estado) destrava.
            TRAVADO.store(trava_ligada(app.handle()), Ordering::SeqCst);
            let url = URL_APP.parse().expect("endereço do app");
            WebviewWindowBuilder::new(app, "main", WebviewUrl::External(url))
                .title("MoneyTrack")
                .inner_size(1280.0, 860.0)
                .min_inner_size(900.0, 600.0)
                .maximized(true)
                .initialization_script(include_str!("ponte.js"))
                .build()?;
            Ok(())
        })
        .on_window_event(|janela, ev| {
            // "Fora" do app = janela minimizada ou atrás de outra (perdeu o foco). Voltar depois
            // de TRAVA_MIN minutos tranca. O pedido do Windows Hello também tira o foco da
            // janela: enquanto AUTENTICANDO, a ida e a volta não contam.
            if let WindowEvent::Focused(foco) = ev {
                if AUTENTICANDO.load(Ordering::SeqCst) {
                    return;
                }
                if !*foco {
                    if !TRAVADO.load(Ordering::SeqCst) {
                        SAIU_MS.store(agora_ms(), Ordering::SeqCst);
                    }
                } else {
                    let saiu = SAIU_MS.swap(0, Ordering::SeqCst);
                    let app = janela.app_handle();
                    if saiu > 0 && agora_ms().saturating_sub(saiu) >= TRAVA_MS && !TRAVADO.load(Ordering::SeqCst) && trava_ligada(app) {
                        tranca(app);
                    }
                }
                return;
            }
            // Fechar a janela: avisa a página, que grava o backup e devolve "fechar_ok". Se a
            // página não responder (sem internet na 1ª abertura, página que não carregou), o
            // prazo fecha do mesmo jeito — o app nunca fica preso aberto.
            if let WindowEvent::CloseRequested { api, .. } = ev {
                if FECHANDO.load(Ordering::SeqCst) {
                    return;
                }
                api.prevent_close();
                let app = janela.app_handle().clone();
                if let Some(w) = app.get_webview_window("main") {
                    let _ = w.eval("if(window.__mtFechar){window.__mtFechar();}else if(window.__TAURI_INTERNALS__){window.__TAURI_INTERNALS__.invoke('fechar_ok');}");
                }
                std::thread::spawn(move || {
                    std::thread::sleep(Duration::from_millis(PRAZO_FECHAR_MS));
                    FECHANDO.store(true, Ordering::SeqCst);
                    app.exit(0);
                });
            }
        })
        .run(tauri::generate_context!())
        .expect("erro ao iniciar o MoneyTrack");
}
