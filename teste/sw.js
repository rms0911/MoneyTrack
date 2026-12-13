// MoneyTrack — service worker (v2.18, RECEITA_APPS_MONEYTRACK §1.2; copiado do InvestTrack).
// Guarda o app no aparelho para abrir sem internet, e entrega a versão nova só quando o
// Rodrigo toca em "Atualizar" (a página manda a mensagem "pular"). Cada pasta publicada —
// principal e teste/ — tem o seu, e os caches de uma não encostam nos da outra.
// 🔴 VER = APP_VER do MoneyTrack.html, sem "STABLE" — a suíte confere (§26).
const VER="v2.22.1";
const BASE="moneytrack|"+self.registration.scope+"|";
const CACHE=BASE+VER;
const ARQS=["./","index.html","manifest.webmanifest","icon-192.png","icon-512.png"];

self.addEventListener("install",e=>{
  e.waitUntil(caches.open(CACHE).then(c=>c.addAll(ARQS.map(u=>new Request(u,{cache:"reload"})))));
});
self.addEventListener("activate",e=>{
  // Apaga só os caches do PRÓPRIO escopo, de versões anteriores.
  e.waitUntil(caches.keys()
    .then(ks=>Promise.all(ks.filter(k=>k.indexOf(BASE)===0&&k!==CACHE).map(k=>caches.delete(k))))
    .then(()=>self.clients.claim()));
});
// Não pula a espera sozinho: só depois do toque em "Atualizar".
self.addEventListener("message",e=>{if(e.data==="pular")self.skipWaiting();});
self.addEventListener("fetch",e=>{
  const r=e.request;
  if(r.method!=="GET")return;
  const u=new URL(r.url);
  if(u.origin!==location.origin||r.url.indexOf(self.registration.scope)!==0)return;
  // A pasta teste/ tem o seu próprio service worker: o principal não responde por ela.
  const resto=u.pathname.slice(new URL(self.registration.scope).pathname.length);
  if(resto.indexOf("teste/")===0)return;
  e.respondWith(caches.open(CACHE).then(c=>
    c.match(r,{ignoreSearch:true})
     .then(hit=>hit||(r.mode==="navigate"?c.match("index.html"):null))
     .then(hit=>hit||fetch(r))));
});
