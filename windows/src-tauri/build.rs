// 🔴 A página vem da INTERNET (rms0911.github.io), e para página remota o Tauri só aceita comando
// com permissão explícita. Comando novo entra em TRÊS lugares: no generate_handler! do main.rs,
// nesta lista e em capabilities/default.json ("allow-" + nome com hífen). Faltando um, a chamada
// volta "Command … not allowed by ACL". O teste-moldura.mjs (robô) e a suíte conferem.
const COMANDOS: &[&str] = &[
    "pasta_escolher",
    "pasta_status",
    "pasta_esquecer",
    "pasta_gravar",
    "pasta_ler",
    "pasta_gravar_auto",
    "trava_estado",
    "trava_pedir",
    "trava_status",
    "trava_ligar",
    "trava_bloquear",
    "aviso_mostrar",
    "aviso_permissao",
    "avisos_guardar",
    "avisos_atrasados",
    "app_versao",
    "fechar_ok",
];

fn main() {
    tauri_build::try_build(
        tauri_build::Attributes::new().app_manifest(tauri_build::AppManifest::new().commands(COMANDOS)),
    )
    .expect("falha no tauri_build");
}
