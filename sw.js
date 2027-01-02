const C='classeur-v170';const CORE=['./','index.html','manifest.webmanifest','icon.svg','icon-192.png','icon-512.png','lib/pdfjs/pdf.min.js','lib/pdfjs/pdf.worker.min.js','lib/fonts/manrope-latin.woff2','lib/fonts/manrope-latin-ext.woff2','lib/fonds/vignettes.webp','lib/fonds/foret.webp','lib/fonds/nature.webp','lib/fonds/mer.webp','lib/fonds/ete.webp','lib/fonds/couchant.webp','lib/fonds/montagne.webp','lib/fonds/heros.webp','lib/fonds/abysses.webp','lib/fonds/aurore.webp','lib/fonds/automne.webp'];
// Toujours prendre les fichiers frais au moment de l'installation (pas le cache HTTP du navigateur).
self.addEventListener('install',e=>{e.waitUntil(caches.open(C).then(c=>Promise.all(CORE.map(async u=>{/* photos : déjà là = reprises sans les retélécharger (une photo changée doit changer de nom) */if(u.startsWith('lib/fonds/')){const h=await caches.match(u);if(h)return c.put(u,h)}return fetch(new Request(u,{cache:'reload'})).then(res=>{if(res.ok)return c.put(u,res)}).catch(()=>{})}))).then(()=>self.skipWaiting()))});
self.addEventListener('activate',e=>{e.waitUntil(caches.keys().then(k=>Promise.all(k.filter(x=>x!==C&&x!=='classeur-share').map(x=>caches.delete(x)))).then(()=>self.clients.claim()))});
self.addEventListener('message',e=>{if(e.data==='skip')self.skipWaiting()});
const put=(req,res)=>{if(res&&(res.ok||res.type==='opaque')){const cp=res.clone();caches.open(C).then(c=>c.put(req,cp))}return res};
self.addEventListener('fetch',e=>{const r=e.request;
  if(r.method==='POST'&&new URL(r.url).pathname.endsWith('/share')){e.respondWith((async()=>{const fd=await r.formData();const f=fd.get('file');if(f&&f.size){const c=await caches.open('classeur-share');await c.put('shared-file',new Response(f,{headers:{'content-type':f.type||'application/pdf','x-name':encodeURIComponent(f.name||'document')}}))}return Response.redirect('./?shared=1',303)})());return}
  if(r.method!=='GET')return;
  if(new URL(r.url).origin!==self.location.origin)return; // relais de synchro (flux continu) : jamais en cache
  const html=r.mode==='navigate'||(r.headers.get('accept')||'').includes('text/html');
  // Page : toujours la version en ligne (sans cache), sinon la copie gardée pour le hors-ligne.
  if(html){e.respondWith(fetch(r.url,{cache:'no-store',credentials:'same-origin'}).then(res=>put(r,res)).catch(()=>caches.match(r,{ignoreSearch:true}).then(h=>h||caches.match('index.html'))));return}
  e.respondWith(caches.match(r).then(hit=>{const net=fetch(r).then(res=>put(r,res)).catch(()=>hit);return hit||net}))});
