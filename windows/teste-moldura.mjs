// Teste da moldura do Windows COM O APP ABERTO (RECEITA_WINDOWS_ACL). Roda no robô, depois de compilar
// e antes de publicar: abre o .exe, espera a página publicada carregar e chama cada comando de
// dentro dela, como a ponte faz. Existe porque até a 1.1.0 o Tauri recusava TODOS os comandos
// ("Command … not allowed by ACL") e nenhuma conferência de texto do código mostrava isso.
// Uso: node teste-moldura.mjs <moneytrack.exe> <versão esperada>
//      node teste-moldura.mjs loja:<PFN>!App <versão esperada>   (pacote da Microsoft Store já instalado)
import { spawn, spawnSync } from "node:child_process";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";

// Escreve na pasta de configuração do app: só no robô, nunca no PC do Rodrigo.
if (!process.env.CI) { console.log("Só roda no robô do GitHub (CI)."); process.exit(1); }

const [exe, versao] = process.argv.slice(2);
// Pacote da Store: abre pelo menu Iniciar (shell:AppsFolder), como o usuário abre.
const LOJA = exe.startsWith("loja:") ? exe.slice(5) : "";
const EXE_NOME = LOJA ? "moneytrack.exe" : path.basename(exe);
const PORTA = 9333, dorme = ms => new Promise(r => setTimeout(r, ms));
let falhas = 0;
const t = (nome, ok, det) => { if (!ok) falhas++; console.log((ok ? "✓ " : "✗ ") + nome + (ok || det === undefined ? "" : " → " + JSON.stringify(det))); };

// Todos os comandos registrados no main.rs têm de ser exercitados abaixo.
const rs = fs.readFileSync(new URL("./src-tauri/src/main.rs", import.meta.url), "utf8");
const registrados = rs.match(/generate_handler!\[([^\]]+)\]/)[1].split(",").map(s => s.trim()).filter(Boolean);
const chamados = new Set();

// Uma pasta já "escolhida", para gravar e ler de verdade.
// Fora do AppData: no pacote da Store o Windows desvia o AppData para dentro do pacote.
const pasta = fs.mkdtempSync(path.join(process.env.RUNNER_TEMP || os.tmpdir(), "mt-"));
const cfg = path.join(process.env.APPDATA, "io.github.rms0911.moneytrack");
fs.mkdirSync(cfg, { recursive: true });
fs.writeFileSync(path.join(cfg, "pastas.json"), JSON.stringify({ teste: pasta }));
if (LOJA) {  // a cópia que o app do pacote enxerga primeiro
  const cfgLoja = path.join(process.env.LOCALAPPDATA, "Packages", LOJA.split("!")[0], "LocalCache", "Roaming", "io.github.rms0911.moneytrack");
  fs.mkdirSync(cfgLoja, { recursive: true });
  fs.writeFileSync(path.join(cfgLoja, "pastas.json"), JSON.stringify({ teste: pasta }));
}

// A variável de ambiente nem sempre é aceita pelo WebView2; a política do registro, sim. Só no robô.
for (const raiz of ["HKLM", "HKCU"])
  spawnSync("reg", ["add", raiz + "\\Software\\Policies\\Microsoft\\Edge\\WebView2\\AdditionalBrowserArguments", "/v", EXE_NOME, "/t", "REG_SZ", "/d", `--remote-debugging-port=${PORTA} --remote-allow-origins=*`, "/f"]);
let saiu = false, app = null;
if (LOJA) {
  spawn("explorer.exe", ["shell:AppsFolder\\" + LOJA], { stdio: "ignore" });
  const vivo = () => (spawnSync("tasklist", ["/FI", "IMAGENAME eq moneytrack.exe", "/NH"], { encoding: "utf8" }).stdout || "").toLowerCase().includes("moneytrack.exe");
  let viu = false;
  setInterval(() => { const v = vivo(); if (v) viu = true; else if (viu) saiu = true; }, 500).unref();
} else {
  app = spawn(exe, [], { stdio: "inherit", env: { ...process.env, WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS: `--remote-debugging-port=${PORTA} --remote-allow-origins=*` } });
  app.on("exit", () => { saiu = true; });
}
const sai = c => { if (!saiu) { if (app) app.kill(); else spawnSync("taskkill", ["/IM", "moneytrack.exe", "/F"]); } process.exit(c); };
setTimeout(() => { console.log("✗ o teste passou de 5 minutos"); sai(1); }, 300000).unref();

let alvo;
for (let i = 0; i < 60 && !alvo; i++) {
  await dorme(1000);
  try { alvo = (await (await fetch(`http://127.0.0.1:${PORTA}/json`)).json()).find(x => x.type === "page" && x.url.startsWith("https://rms0911.github.io/MoneyTrack/")); } catch {}
}
if (!alvo) {
  console.log("✗ a janela não abriu a página publicada (app " + (saiu ? "fechou" : "aberto") + ")");
  try { console.log(await (await fetch(`http://127.0.0.1:${PORTA}/json`)).text()); } catch (e) { console.log("porta: " + (e.cause?.code || e)); }
  console.log(spawnSync("powershell", ["-NoProfile", "-Command", "Get-CimInstance Win32_Process | Where-Object { $_.Name -match 'moneytrack|msedgewebview2' } | ForEach-Object { $_.Name + ' :: ' + $_.CommandLine }"], { encoding: "utf8" }).stdout);
  sai(1);
}
const ws = new WebSocket(alvo.webSocketDebuggerUrl);
await new Promise((ok, err) => { ws.onopen = ok; ws.onerror = err; });
let n = 0; const espera = new Map();
ws.onmessage = m => { const d = JSON.parse(m.data); if (espera.has(d.id)) { espera.get(d.id)(d); espera.delete(d.id); } };
const avalia = expr => new Promise(ok => { const id = ++n; espera.set(id, d => ok(d.result?.result?.value ?? d)); ws.send(JSON.stringify({ id, method: "Runtime.evaluate", params: { expression: expr, awaitPromise: true, returnByValue: true } })); });
const cmd = (c, a = {}) => { chamados.add(c); return avalia(`Promise.race([window.__TAURI_INTERNALS__.invoke(${JSON.stringify(c)},${JSON.stringify(a)}).then(r=>({ok:r}),e=>({erro:(e&&e.code)||String((e&&e.message)||e)})),new Promise(r=>setTimeout(()=>r({erro:"SEM RESPOSTA"}),40000))])`); };
await dorme(5000);

let r;
r = await cmd("app_versao"); t("app_versao = " + versao, r.ok?.versao === versao, r);
t(LOJA ? "🔴 roda de dentro do pacote da Store" : "roda fora do pacote da Store", r.ok?.loja === !!LOJA, r);
r = await cmd("trava_estado"); t("trava_estado", typeof r.ok?.travado === "boolean", r);
r = await cmd("trava_status"); t("trava_status", r.ok?.minutos === 5, r);
r = await cmd("trava_ligar", { ligada: false }); t("trava_ligar", r.ok?.ligada === false, r);
r = await cmd("trava_pedir"); t("trava_pedir destravado", r.ok?.travado === false, r);
r = await cmd("trava_bloquear"); t("trava_bloquear recusa com o bloqueio desligado", r.erro === "SEM_BLOQUEIO", r);
r = await cmd("pasta_status", { chave: "teste" }); t("pasta_status", r.ok?.ok === true, r);
r = await cmd("pasta_gravar", { chave: "teste", nome: "moneytrack_backup.json", texto: "{\"a\":\"ç\"}", base64: null });
t("pasta_gravar grava na pasta", !!r.ok && fs.existsSync(path.join(pasta, "moneytrack_backup.json")), r);
r = await cmd("pasta_ler", { chave: "teste", nome: "moneytrack_backup.json" }); t("pasta_ler devolve o gravado", r.ok?.texto === "{\"a\":\"ç\"}", r);
for (const d of ["01", "02", "03", "04"]) r = await cmd("pasta_gravar_auto", { chave: "teste", prefixo: "moneytrack", data: "2026-01-" + d, texto: "{}", manter: 3 });
t("pasta_gravar_auto guarda 3 e não toca no arquivo fixo", fs.readdirSync(pasta).sort().join() === "moneytrack_auto_2026-01-02.json,moneytrack_auto_2026-01-03.json,moneytrack_auto_2026-01-04.json,moneytrack_backup.json", [r, fs.readdirSync(pasta)]);
r = await cmd("aviso_permissao"); t("aviso_permissao", !!r.ok?.display, r);
r = await cmd("avisos_guardar", { lista: [] }); t("avisos_guardar", !!r.ok, r);
r = await cmd("avisos_atrasados"); t("avisos_atrasados", Array.isArray(r.ok?.futuros), r);
// O robô pode não ter a central de avisos: aqui só se exige que o comando seja aceito.
r = await cmd("aviso_mostrar", { titulo: "Teste", corpo: "Teste", acoes: [], extra: {} }); t("aviso_mostrar aceito", !!r.ok || r.erro === "FALHA", r);

// O caso do Rodrigo: o seletor de pasta tem de ABRIR. Fechar sem escolher = "CANCELADO".
const pedido = cmd("pasta_escolher", { chave: "local" });
await dorme(4000);
const ps = `Add-Type -Namespace W -Name U -MemberDefinition '[DllImport("user32.dll",CharSet=CharSet.Unicode)]public static extern IntPtr FindWindow(string c,string t);[DllImport("user32.dll")]public static extern bool PostMessage(IntPtr h,uint m,IntPtr w,IntPtr l);'
$h=[W.U]::FindWindow([NullString]::Value,'Escolha a pasta'); if($h -eq [IntPtr]::Zero){'NAO'}else{[void][W.U]::PostMessage($h,0x10,[IntPtr]::Zero,[IntPtr]::Zero);'ABRIU'}`;
const jan = spawnSync("powershell", ["-NoProfile", "-Command", ps], { encoding: "utf8" });
t("🔴 pasta_escolher abre o seletor de pasta do Windows", (jan.stdout || "").trim() === "ABRIU", [jan.stdout, jan.stderr]);
r = await pedido; t("pasta_escolher cancelado devolve CANCELADO", r.erro === "CANCELADO", r);
r = await cmd("pasta_esquecer", { chave: "teste" }); t("pasta_esquecer não apaga arquivo", !!r.ok && fs.readdirSync(pasta).length === 4, r);

// O InvestTrack mora no mesmo site: a página dele, nesta janela, tem de ser recusada pela moldura.
const vai = async u => { await avalia(`void(location.href=${JSON.stringify(u)})`); for (let i = 0; i < 30; i++) { await dorme(1000); if (await avalia("document.readyState==='complete'?location.href:''") === u) return true; } return false; };
t("abre a página do InvestTrack na mesma janela", await vai("https://rms0911.github.io/InvestTrack/"));
r = await cmd("app_versao"); t("🔴 a página do InvestTrack NÃO usa a moldura (app_versao)", r.erro === "PAGINA", r);
r = await cmd("pasta_status", { chave: "teste" }); t("🔴 … nem as pastas", r.erro === "PAGINA", r);
t("volta para o MoneyTrack", await vai("https://rms0911.github.io/MoneyTrack/"));
r = await cmd("app_versao"); t("de volta ao MoneyTrack, a moldura responde", r.ok?.versao === versao, r);

chamados.add("fechar_ok");
avalia("window.__TAURI_INTERNALS__.invoke('fechar_ok').catch(()=>{})");
for (let i = 0; i < 10 && !saiu; i++) await dorme(500);
t("fechar_ok fecha o app", saiu);
const faltou = registrados.filter(c => !chamados.has(c));
t("todos os " + registrados.length + " comandos registrados foram testados", !faltou.length, faltou);
console.log(falhas ? `\n${falhas} FALHA(S)` : "\nTudo certo");
sai(falhas ? 1 : 0);
