// MoneyTrack — o que só o Windows sabe fazer (copiado do InvestTrack, CLAUDE.md §98 de lá): Windows Hello e os avisos
// (toasts). Fora do Windows (a conferência no Linux) tudo aqui vira "não disponível", e a
// moldura se comporta como um PC sem Windows Hello: abre normalmente, sem trava.

/// Resultado de um pedido do Windows Hello, já na regra do celular (InvestTrack §96.2):
/// - `Ok`: verificou → destrava;
/// - `Mantem`: depende do usuário (cancelou, errou demais, sensor ocupado) → a capa fica;
/// - `Destrava`: problema do aparelho (sem Hello, desligado por política, erro) → destrava.
///   🔴 O usuário nunca fica preso fora do próprio app.
pub enum Pedido {
    Ok,
    Mantem(String),
    Destrava(String),
}

pub const SEM_HELLO: &str = "O Windows Hello não está configurado neste computador — o app abre normalmente, sem bloqueio. Configure em Configurações do Windows › Contas › Opções de entrada (rosto, digital ou PIN) e volte aqui.";

#[cfg(windows)]
mod win {
    use super::{Pedido, SEM_HELLO};
    use std::sync::Mutex;
    use windows::core::{Interface, HSTRING, IInspectable};
    use windows::Data::Xml::Dom::XmlDocument;
    use windows::Foundation::TypedEventHandler;
    use windows::Security::Credentials::UI::{
        UserConsentVerificationResult as Res, UserConsentVerifier, UserConsentVerifierAvailability as Disp,
    };
    use windows::UI::Notifications::{NotificationSetting, ToastActivatedEventArgs, ToastNotification, ToastNotificationManager};
    use windows::Win32::Foundation::HWND;
    use windows::Win32::System::WinRT::IUserConsentVerifierInterop;
    use windows_future::IAsyncOperation;

    // O Windows só chama o "Activated" de um aviso enquanto o objeto existe: os últimos ficam aqui.
    static VIVOS: Mutex<Vec<ToastNotification>> = Mutex::new(Vec::new());

    // 🔴 Pacote da Microsoft Store (MSIX): o Windows já dá ao app a identidade do pacote. Trocar o
    // AppUserModelID ou pedir os avisos por outro nome ali faz o aviso sumir em silêncio.
    pub fn empacotado() -> bool {
        let mut n = 0u32;
        // Sem pacote, o Windows responde APPMODEL_ERROR_NO_PACKAGE (15700); com pacote, pede espaço (122).
        unsafe { windows::Win32::Storage::Packaging::Appx::GetCurrentPackageFullName(&mut n, None).0 == 122 }
    }

    fn notificador(aumid: &str) -> windows::core::Result<windows::UI::Notifications::ToastNotifier> {
        if empacotado() {
            ToastNotificationManager::CreateToastNotifier()
        } else {
            ToastNotificationManager::CreateToastNotifierWithId(&HSTRING::from(aumid))
        }
    }

    pub fn define_aumid(aumid: &str) {
        if empacotado() {
            return;
        }
        unsafe {
            let _ = windows::Win32::UI::Shell::SetCurrentProcessExplicitAppUserModelID(&HSTRING::from(aumid));
        }
    }

    pub fn hello_disponivel() -> (bool, String) {
        match UserConsentVerifier::CheckAvailabilityAsync().and_then(|op| op.join()) {
            Ok(Disp::Available) => (true, String::new()),
            Ok(Disp::DisabledByPolicy) => (false, "O Windows Hello está desligado pela política deste computador — o app abre normalmente.".into()),
            Ok(Disp::DeviceBusy) => (true, String::new()),
            Ok(_) => (false, SEM_HELLO.into()),
            Err(_) => (false, SEM_HELLO.into()),
        }
    }

    pub type Operacao = IAsyncOperation<Res>;

    /// Abre o pedido do Windows Hello sobre a janela do app. Chamado na thread da janela.
    pub fn hello_inicia(hwnd: isize, texto: &str) -> Option<Operacao> {
        let i = windows::core::factory::<UserConsentVerifier, IUserConsentVerifierInterop>().ok()?;
        unsafe { i.RequestVerificationForWindowAsync::<Operacao>(HWND(hwnd as *mut _), &HSTRING::from(texto)).ok() }
    }

    /// Espera a resposta (fora da thread da janela).
    pub fn hello_espera(op: Option<Operacao>) -> Pedido {
        let op = match op {
            Some(o) => o,
            None => return Pedido::Destrava("O Windows Hello não abriu.".into()),
        };
        match op.join() {
            Ok(Res::Verified) => Pedido::Ok,
            Ok(Res::Canceled) => Pedido::Mantem("Cancelado.".into()),
            Ok(Res::RetriesExhausted) => Pedido::Mantem("Tentativas esgotadas — tente de novo.".into()),
            Ok(Res::DeviceBusy) => Pedido::Mantem("O Windows Hello está ocupado — tente de novo.".into()),
            Ok(Res::DisabledByPolicy) => Pedido::Destrava("O Windows Hello está desligado pela política deste computador.".into()),
            Ok(_) => Pedido::Destrava(SEM_HELLO.into()),
            Err(e) => Pedido::Destrava(format!("O Windows Hello não respondeu ({e}).")),
        }
    }

    pub fn toast_ligado(aumid: &str) -> bool {
        match notificador(aumid).and_then(|n| n.Setting()) {
            Ok(s) => s == NotificationSetting::Enabled,
            Err(_) => true, // sem resposta do Windows não é "bloqueado": tenta mostrar
        }
    }

    pub fn toast(aumid: &str, xml: &str, ao_tocar: impl Fn(String) + Send + Sync + 'static) -> Result<(), String> {
        let doc = XmlDocument::new().map_err(|e| e.to_string())?;
        doc.LoadXml(&HSTRING::from(xml)).map_err(|e| e.to_string())?;
        let t = ToastNotification::CreateToastNotification(&doc).map_err(|e| e.to_string())?;
        t.Activated(&TypedEventHandler::<ToastNotification, IInspectable>::new(move |_, args| {
            let mut a = String::new();
            if let Some(x) = args.as_ref() {
                if let Ok(ev) = x.cast::<ToastActivatedEventArgs>() {
                    a = ev.Arguments().map(|h| h.to_string()).unwrap_or_default();
                }
            }
            ao_tocar(a);
            Ok(())
        }))
        .map_err(|e| e.to_string())?;
        let n = notificador(aumid).map_err(|e| e.to_string())?;
        n.Show(&t).map_err(|e| e.to_string())?;
        if let Ok(mut v) = VIVOS.lock() {
            v.push(t);
            let sobra = v.len().saturating_sub(50);
            v.drain(0..sobra);
        }
        Ok(())
    }
}

#[cfg(not(windows))]
mod win {
    use super::{Pedido, SEM_HELLO};
    pub fn empacotado() -> bool {
        false
    }
    pub fn define_aumid(_: &str) {}
    pub fn hello_disponivel() -> (bool, String) {
        (false, SEM_HELLO.into())
    }
    pub type Operacao = ();
    pub fn hello_inicia(_: isize, _: &str) -> Option<Operacao> {
        None
    }
    pub fn hello_espera(_: Option<Operacao>) -> Pedido {
        Pedido::Destrava(SEM_HELLO.into())
    }
    pub fn toast_ligado(_: &str) -> bool {
        true
    }
    pub fn toast(_: &str, _: &str, _: impl Fn(String) + Send + Sync + 'static) -> Result<(), String> {
        Ok(())
    }
}

pub use win::*;

/// Texto seguro para dentro do XML do aviso (conteúdo e atributos).
pub fn xml_esc(s: &str) -> String {
    s.replace('&', "&amp;").replace('<', "&lt;").replace('>', "&gt;").replace('"', "&quot;").replace('\'', "&apos;")
}
