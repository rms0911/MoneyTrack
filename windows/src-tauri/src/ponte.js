// Ponte da moldura do Windows do MoneyTrack (RECEITA_APPS_MONEYTRACK §3; copiada do InvestTrack).
// Roda antes da página, em toda carga. A página do MoneyTrack já conversa com a moldura do
// Android por window.Capacitor e pelos plugins "Pasta", "Trava" e "LocalNotifications". Esta
// ponte fala a MESMA língua, por cima dos comandos do Tauri — a página publicada é uma só para
// os dois apps, e só os textos mudam pela plataforma (ehWindows()).
(function(){
  // 🔴 Só a página do MoneyTrack. O InvestTrack é publicado no MESMO site (mesma origem):
  // conferir só a origem deixaria a página de um app falar com a moldura do outro.
  if(location.origin!=="https://rms0911.github.io"||location.pathname.indexOf("/MoneyTrack/")!==0)return;
  var I=function(){return window.__TAURI_INTERNALS__;};
  var emVoo=0, ultimo=0;       // gravações em andamento: fechar nunca corta uma no meio
  function chama(cmd,args){
    return new Promise(function(ok,err){
      var t=I();
      if(!t||!t.invoke){var e=new Error("A moldura do Windows não respondeu.");e.code="FALHA";return err(e);}
      emVoo++;
      var sai=function(){emVoo--;ultimo=Date.now();};
      t.invoke(cmd,args||{}).then(function(r){sai();ok(r);},function(x){
        sai();
        var e=new Error((x&&x.message)||String(x||"Falha."));
        if(x&&x.code)e.code=x.code;
        err(e);
      });
    });
  }
  // Chamadas que NÃO seguram o fechar (trava, agenda): só as gravações e o aviso contam.
  function livre(cmd,args){
    var t=I();
    if(!t||!t.invoke){var e=new Error("A moldura do Windows não respondeu.");e.code="FALHA";return Promise.reject(e);}
    return t.invoke(cmd,args||{}).then(null,function(x){var e=new Error((x&&x.message)||String(x||"Falha."));if(x&&x.code)e.code=x.code;throw e;});
  }
  var ouvintes=[];
  function ouve(ev,cb){
    var h={ev:ev,cb:cb,remove:function(){ouvintes=ouvintes.filter(function(x){return x!==h;});return Promise.resolve();}};
    ouvintes.push(h);return Promise.resolve(h);
  }

  // ── Windows Hello: a capa ─────────────────────────────────────────────
  // Quem decide é a moldura (trava_estado). Até ela responder a página fica ESCONDIDA; travado,
  // uma capa opaca cobre tudo e o Windows Hello é pedido UMA vez por trava (cancelou, fica o
  // botão). 🔴 Erro da moldura destrava: o usuário nunca fica preso fora (regra do Android).
  var ATR="data-mt-trava", capa=null, travado=true, pedindo=false;
  function noDom(cb){
    if(document.documentElement)return cb();
    var mo=new MutationObserver(function(){if(document.documentElement){mo.disconnect();cb();}});
    mo.observe(document,{childList:true,subtree:true});
  }
  function esconde(){noDom(function(){
    var h=document.documentElement;h.setAttribute(ATR,"1");
    if(document.getElementById("mt-trava-css"))return;
    var s=document.createElement("style");s.id="mt-trava-css";
    s.textContent="html["+ATR+"]>body{visibility:hidden!important}"+
      "#mt-capa{position:fixed;inset:0;z-index:2147483647;background:#0f172a;color:#e2e8f0;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:12px;font-family:'Segoe UI',system-ui,sans-serif}"+
      "#mt-capa button{margin-top:8px;background:#2563eb;color:#fff;border:0;border-radius:12px;padding:10px 28px;font-size:15px;font-weight:600;cursor:pointer}"+
      "#mt-capa-msg{font-size:12px;color:#fca5a5;min-height:16px;max-width:420px;text-align:center}";
    h.appendChild(s);
  });}
  function msg(t){var m=document.getElementById("mt-capa-msg");if(m)m.textContent=t||"";}
  function mostraCapa(){noDom(function(){
    esconde();
    if(capa&&capa.isConnected)return;
    capa=document.createElement("div");capa.id="mt-capa";
    capa.innerHTML='<div style="font-size:44px">\uD83D\uDD12</div>'+
      '<div style="font-size:19px;font-weight:700">MoneyTrack bloqueado</div>'+
      '<div style="font-size:13px;color:#94a3b8">Use o Windows Hello (rosto, digital ou PIN) para desbloquear.</div>'+
      '<button type="button" id="mt-capa-bt">Desbloquear</button><div id="mt-capa-msg"></div>';
    document.documentElement.appendChild(capa);
    capa.querySelector("#mt-capa-bt").addEventListener("click",pede);
  });}
  function abre(){travado=false;noDom(function(){
    document.documentElement.removeAttribute(ATR);
    if(capa){capa.remove();capa=null;}
  });}
  function pede(){
    if(pedindo)return;pedindo=true;msg("");
    livre("trava_pedir").then(function(r){pedindo=false;
      if(r&&r.travado===false)abre();else if(!(r&&r.emCurso))msg((r&&r.motivo)||"");},
      function(){pedindo=false;abre();});
  }
  // A moldura chama ao voltar depois de 5 min fora, e no "Bloquear agora".
  window.__mtTrava=function(){travado=true;mostraCapa();pede();};
  // Travado, o teclado não chega à página escondida (só à capa).
  window.addEventListener("keydown",function(e){
    if(travado&&!(capa&&capa.contains(e.target))){e.stopImmediatePropagation();e.preventDefault();}
  },true);
  esconde();
  var respondeu=false;
  livre("trava_estado").then(function(r){respondeu=true;if(r&&r.travado){mostraCapa();pede();}else abre();},
    function(){respondeu=true;abre();});
  setTimeout(function(){if(!respondeu)abre();},10000);
  var Trava={
    status:function(){return livre("trava_status");},
    ligar:function(o){return livre("trava_ligar",{ligada:!!(o&&o.ligada)});},
    bloquear:function(){return livre("trava_bloquear");}
  };

  // ── Avisos: o plugin "LocalNotifications" de faz de conta ──────────────
  // Decisão do Rodrigo: no Windows os avisos chegam COM O APP ABERTO. A página agenda como no
  // Android; a agenda fica aqui, e a cada AVISO_PASSO_MS o que venceu vira aviso do Windows.
  // A lista também vai para a moldura (avisos_guardar): o que vencer com o app fechado aparece
  // na próxima abertura (avisos_atrasados), se for dos últimos 7 dias.
  var AVISO_PASSO_MS=15000, tiposAcao={}, agenda=[];
  // 🔴 O lembrete diário do MoneyTrack é agendado como no Android: `schedule.on` {hour,minute},
  // um aviso que se REPETE todo dia. A ponte do InvestTrack só conhecia `schedule.at`; copiada
  // sem isto, o lembrete viraria um aviso IMEDIATO a cada sincronização. Aqui ele vira a
  // próxima ocorrência e, depois de mostrado, é reagendado para o dia seguinte.
  function proxima(rep,depois){
    var d=new Date(depois);d.setSeconds(0,0);d.setHours(rep[0],rep[1]);
    if(d.getTime()<=depois)d.setDate(d.getDate()+1);
    return d.getTime();
  }
  function mini(n,at,rep){
    var x={id:n.id,at:at,titulo:String(n.title||""),corpo:String(n.body||""),
      acoes:(tiposAcao[n.actionTypeId]||[]).map(function(a){return{id:String(a.id),titulo:String(a.title||a.id)};}),
      extra:n.extra||{}};
    if(rep)x.rep=rep;
    return x;
  }
  function mostra(x){return chama("aviso_mostrar",{titulo:x.titulo,corpo:x.corpo,acoes:x.acoes||[],extra:x.extra||{}}).then(null,function(){});}
  function guarda(){return livre("avisos_guardar",{lista:agenda}).then(null,function(){});}
  function vence(){
    var t=Date.now(), ja=agenda.filter(function(x){return x.at<=t;});
    if(!ja.length)return;
    agenda=agenda.filter(function(x){return x.at>t;});
    ja.forEach(function(x){mostra(x);if(x.rep){var y=JSON.parse(JSON.stringify(x));y.at=proxima(x.rep,t);agenda.push(y);}});
    guarda();
  }
  setInterval(vence,AVISO_PASSO_MS);
  var z=function(n){return(n<10?"0":"")+n;};
  livre("avisos_atrasados").then(function(r){r=r||{};
    var agora=Date.now(), mudou=false;
    (r.futuros||[]).forEach(function(x){if(!agenda.some(function(y){return y.id===x.id;}))agenda.push(x);});
    (r.atrasados||[]).forEach(function(x){
      // O lembrete que venceu com o app fechado não é mostrado atrasado ("lançou os gastos de
      // hoje?" de outro dia não ajuda): só volta para a agenda, na próxima ocorrência.
      if(x.rep){if(!agenda.some(function(y){return y.id===x.id;})){x.at=proxima(x.rep,agora);agenda.push(x);mudou=true;}return;}
      var d=new Date(x.at);
      mostra({titulo:x.titulo,corpo:"Do dia "+z(d.getDate())+"/"+z(d.getMonth()+1)+" (o app estava fechado): "+x.corpo,acoes:x.acoes,extra:x.extra});});
    if(mudou)guarda();
  },function(){});
  var LN={
    createChannel:function(){return Promise.resolve();},
    registerActionTypes:function(o){((o&&o.types)||[]).forEach(function(t){tiposAcao[t.id]=t.actions||[];});return Promise.resolve();},
    checkPermissions:function(){return livre("aviso_permissao");},
    requestPermissions:function(){return livre("aviso_permissao");},
    getPending:function(){return Promise.resolve({notifications:agenda.map(function(x){return{id:x.id};})});},
    cancel:function(o){var ids=((o&&o.notifications)||[]).map(function(n){return n.id;});
      agenda=agenda.filter(function(x){return ids.indexOf(x.id)<0;});return guarda();},
    schedule:function(o){
      var L=(o&&o.notifications)||[], agora=Date.now(), mudou=false, ja=[];
      L.forEach(function(n){
        var on=n.schedule&&n.schedule.on, rep=on&&on.hour!=null?[+on.hour,+(on.minute||0)]:null;
        var at=rep?proxima(rep,agora):n.schedule&&n.schedule.at?Date.parse(n.schedule.at):NaN;
        agenda=agenda.filter(function(x){return x.id!==n.id;});
        if(at>agora){agenda.push(mini(n,at,rep));mudou=true;}else ja.push(mini(n,agora));
      });
      return Promise.all(ja.map(mostra)).then(function(){return mudou?guarda():null;})
        .then(function(){return{notifications:L.map(function(n){return{id:n.id};})};});
    },
    addListener:ouve
  };
  // Tocar no aviso chega da moldura no formato do plugin do Android.
  window.__mtAvisoAcao=function(o){o=o||{};
    ouvintes.forEach(function(h){if(h.ev==="localNotificationActionPerformed"){
      try{h.cb({actionId:String(o.acao||"tap"),notification:{extra:o.extra||{}}});}catch(e){}}});
  };

  var Pasta={
    escolher:function(o){return chama("pasta_escolher",{chave:o&&o.chave});},
    status:function(o){return chama("pasta_status",{chave:o&&o.chave});},
    esquecer:function(o){return chama("pasta_esquecer",{chave:o&&o.chave});},
    gravar:function(o){o=o||{};return chama("pasta_gravar",{chave:o.chave,nome:o.nome,texto:o.texto==null?null:o.texto,base64:o.base64==null?null:o.base64});},
    gravarAuto:function(o){o=o||{};return chama("pasta_gravar_auto",{chave:o.chave,prefixo:o.prefixo,data:o.data,texto:o.texto,manter:o.manter});},
    ler:function(o){o=o||{};return chama("pasta_ler",{chave:o.chave,nome:o.nome});},
    // v2.23 — a versão da moldura (não segura o fechar: livre, não chama).
    versao:function(){return livre("app_versao");},
    addListener:ouve
  };
  window.Capacitor={
    isNativePlatform:function(){return true;},
    getPlatform:function(){return "windows";},
    Plugins:{Pasta:Pasta,Trava:Trava}
  };
  // 🔴 Os avisos só aparecem para a página que sabe da chave "Avisar neste aparelho" (v2.22+,
  // que liga __mtAvisosWindows). A página v2.21 agendaria tudo no PC também — e o mesmo aviso
  // chegaria às 9h no celular e no PC (a mesma decisão do Rodrigo no InvestTrack).
  Object.defineProperty(window.Capacitor.Plugins,"LocalNotifications",{enumerable:true,
    get:function(){return window.__mtAvisosWindows?LN:undefined;}});
  // Chamada pela moldura quando o usuário fecha a janela: avisa a página ("pausa", como no
  // Android), espera o backup que ela disparou e só então pede para fechar. Se a página não
  // disparou nada, fecha logo. A moldura tem o seu próprio prazo, caso isto nunca responda.
  window.__mtFechar=function(){
    try{window.__mtAutoPromessa=null;}catch(e){}
    ouvintes.forEach(function(h){if(h.ev==="pausa"){try{h.cb({});}catch(e){}}});
    // Espera a promessa da página (__mtAutoPromessa, v2.19+) E que nenhuma gravação esteja em andamento há
    // 600 ms (página mais antiga, sem a promessa). Teto de 15 s; a moldura ainda tem o dela.
    var t0=Date.now(), pronta=false, feito=false;
    var fim=function(){if(feito)return;feito=true;
      var t=I();if(t&&t.invoke)t.invoke("fechar_ok",{}).catch(function(){});};
    setTimeout(function(){
      var p=window.__mtAutoPromessa;
      if(p&&typeof p.then==="function")p.then(function(){pronta=true;},function(){pronta=true;});
      else pronta=true;
      (function olha(){
        if(feito)return;
        if(Date.now()-t0>15000)return fim();
        if(pronta&&emVoo===0&&Date.now()-Math.max(ultimo,t0)>=600)return fim();
        setTimeout(olha,100);
      })();
    },0);
  };
})();
