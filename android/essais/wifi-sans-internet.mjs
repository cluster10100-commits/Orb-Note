// Essai automatique : sur un Android sans aucun réseau extérieur, un « PC » associé échange une fiche avec la vraie appli
// par sa porte wifi, et un inconnu n'obtient rien. usage : node wifi-sans-internet.mjs appli.apk
import { execFileSync } from 'node:child_process';
const PKG = 'com.orbnote.app', CLE = 'c1e0000000000000000000ff', MOI = 'pc-essai', BASE = 'http://127.0.0.1:47821';
const adb = (...a) => execFileSync('adb', a, { encoding: 'utf8' }).trim();
const pause = ms => new Promise(r => setTimeout(r, ms));
const verifie = (ok, quoi) => { console.log((ok ? 'OK    ' : 'ÉCHEC ') + quoi); if (!ok) process.exit(1); };
const ouvrir = () => adb('shell', 'am', 'start', '-n', PKG + '/.MainActivity');
async function page() {
  for (let i = 0; i < 90; i++) {
    try {
      adb('forward', 'tcp:9333', 'localabstract:webview_devtools_remote_' + adb('shell', 'pidof', PKG));
      const t = (await (await fetch('http://127.0.0.1:9333/json')).json()).find(x => x.type === 'page' && x.url.includes('/Orb-Note/'));
      const ws = new WebSocket(t.webSocketDebuggerUrl); await new Promise((r, j) => { ws.onopen = r; ws.onerror = j; });
      const js = expression => new Promise((r, j) => { const d = setTimeout(() => j(new Error('pas de réponse')), 20000);
        ws.onmessage = m => { const o = JSON.parse(m.data); clearTimeout(d); o.result?.exceptionDetails ? j(new Error(JSON.stringify(o.result.exceptionDetails))) : r(o.result.result.value); };
        ws.send(JSON.stringify({ id: 1, method: 'Runtime.evaluate', params: { expression, awaitPromise: true, returnByValue: true } })); });
      if (await js("document.readyState==='complete'&&!!document.querySelector('.memo')")) return js;
      ws.close();
    } catch (e) { }
    await pause(2000);
  }
  throw new Error("l'appli ne s'affiche pas");
}
const b64 = b => Buffer.from(b).toString('base64'), hex = n => Buffer.from(crypto.getRandomValues(new Uint8Array(n))).toString('hex');
const cle = async t => crypto.subtle.importKey('raw', await crypto.subtle.digest('SHA-256', new TextEncoder().encode(t)), 'AES-GCM', false, ['encrypt', 'decrypt']);
const chiffre = async (k, iv, o) => b64(await crypto.subtle.encrypt({ name: 'AES-GCM', iv }, k, new TextEncoder().encode(JSON.stringify(o))));
const ouvre = async (k, iv, s) => JSON.parse(new TextDecoder().decode(await crypto.subtle.decrypt({ name: 'AES-GCM', iv }, k, Buffer.from(s, 'base64'))));
const num = (d, n) => { const v = new Uint8Array(12); v[0] = d; new DataView(v.buffer).setUint32(8, n); return v; };
const poste = (chemin, body) => fetch(BASE + chemin, { method: 'POST', body, signal: AbortSignal.timeout(45000) });
const bonjour = async (secret, tel, n) => { const iv = crypto.getRandomValues(new Uint8Array(12)); return poste('/orb/hi', JSON.stringify({ iv: b64(iv), c: await chiffre(await cle('orb-wifi|' + secret), iv, { q: 1, from: MOI, to: tel, n }) })); };

adb('install', '-r', process.argv[2]); ouvrir(); let js = await page();
const tel = await js(`(()=>{const d=JSON.parse(localStorage.getItem('classeur-devId')||'"tel-essai"');localStorage.setItem('classeur-devId',JSON.stringify(d));localStorage.setItem('classeur-syncPairs',JSON.stringify([{dev:'${MOI}',name:'PC',key:'${CLE}'}]));return d})()`);
await pause(3000);
adb('shell', 'am', 'force-stop', PKG); adb('shell', 'svc', 'wifi', 'disable'); adb('shell', 'svc', 'data', 'disable'); await pause(3000);
ouvrir(); js = await page(); adb('forward', 'tcp:47821', 'tcp:47821');
let ping = ''; for (let i = 0; i < 20 && ping !== 'orb1'; i++) { await pause(1000); ping = await fetch(BASE + '/orb/ping').then(r => r.text()).catch(() => ''); }
verifie(ping === 'orb1', 'la vraie appli ouvre sa porte, sans Internet');
verifie((await bonjour('fausse cle', tel, hex(16))).status === 403, 'un appareil inconnu est refusé');

const n = hex(16), r = await bonjour(CLE, tel, n); verifie(r.status === 200, 'le PC associé est reconnu');
const o = await r.json(), h = await ouvre(await cle('orb-wifi|' + CLE), Buffer.from(o.iv, 'base64'), o.c);
const k = await cle('orb-wifi|' + CLE + '|' + n + '|' + h.n); let tx = 0, rx = 0, reste = ''; const recus = [];
const envoie = async m => { const s = JSON.stringify(m), a = []; for (let i = 0; i < s.length; i += 16000) a.push((i + 16000 >= s.length ? 'E' : 'P') + s.slice(i, i + 16000)); tx++; const r = await poste('/orb/tx?' + h.sid, tx + '.' + await chiffre(k, num(1, tx), a)); if (r.status !== 200) throw new Error('envoi ' + r.status); };
const attend = async nom => { for (;;) { const i = recus.findIndex(x => x.k === nom); if (i >= 0) return recus.splice(i, 1)[0];
  const r = await poste('/orb/rx?' + h.sid, String(rx)); if (r.status === 204) continue; if (r.status !== 200) throw new Error('réception ' + r.status);
  const t = await r.text(), p = t.indexOf('.'); rx = +t.slice(0, p);
  for (const f of await ouvre(k, num(2, rx), t.slice(p + 1))) { reste += f.slice(1); if (f[0] === 'E') { recus.push(JSON.parse(reste)); reste = ''; } } } };
await envoie({ k: 'hello', dev: MOI, name: 'PC', v: 'essai' });
verifie((await attend('hello')).dev === tel, 'les deux appareils se présentent');
await envoie({ k: 'round', mode: 'apply' });
const t = Date.now(), items = [{ id: 'cl-essai', kind: 'binder', name: 'Du PC', color: '#2f6fe0', created: t }, { id: 'on-essai', kind: 'tab', binderId: 'cl-essai', name: 'Onglet', created: t },
  { id: 'fi-essai', kind: 'note', tabId: 'on-essai', title: 'FICHE VENUE DU PC', body: 'x'.repeat(300000), created: t, updated: t, files: [] }];
await envoie({ k: 'state', items, tombs: {}, ls: {}, blobs: [], now: t, last: 0, lastPeer: 0 });
await attend('state'); await envoie({ k: 'snap', ok: true }); verifie((await attend('snap')).ok, 'copie de secours faite sur le téléphone');
await envoie({ k: 'need', ids: [] }); await attend('need'); await envoie({ k: 'done' }); await attend('done'); await pause(1500);
verifie(await js(`new Promise(r=>{const q=indexedDB.open('classeur');q.onsuccess=()=>{const g=q.result.transaction('items').objectStore('items').get('fi-essai');g.onsuccess=()=>{q.result.close();r(!!g.result&&g.result.body.length===300000)}}})`), 'la fiche du PC est enregistrée sur le téléphone');
console.log('TOUT EST BON'); process.exit(0);
