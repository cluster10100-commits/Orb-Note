// Vérifie sur un vrai Android (émulateur) qu'une mise à jour garde les fiches, même quand le site n'existe plus.
// usage : node notes-gardees.mjs ancienne.apk nouvelle.apk
import { execFileSync, spawn } from 'node:child_process';
import { openSync, readFileSync } from 'node:fs';
const [ancienne, nouvelle] = process.argv.slice(2), PKG = 'com.orbnote.app';
const adb = (...a) => execFileSync('adb', a, { encoding: 'utf8' }).trim();
// Journal recopié au fil de l'eau : il reste lisible si le téléphone simulé s'arrête en plein essai.
spawn('adb', ['logcat', '-b', 'all'], { stdio: ['ignore', openSync('/tmp/journal-android.txt', 'w'), 'ignore'] }).unref();
let perdu = 0; const simulateur = e => { if (!/device .* not found|device offline|no devices/.test(String(e.stderr || e.message))) { perdu = 0; return; }
  if (++perdu < 5) return; console.log('FIN DU JOURNAL\n' + readFileSync('/tmp/journal-android.txt', 'utf8').split('\n').slice(-60).map(x => x.slice(0, 220)).join('\n'));
  console.log("ÉCHEC le téléphone simulé s'est arrêté pendant l'essai"); process.exit(1); };
const pause = ms => new Promise(r => setTimeout(r, ms));
const verifie = (ok, quoi) => { console.log((ok ? 'OK    ' : 'ÉCHEC ') + quoi); if (!ok) process.exit(1); };

// Pourquoi l'appli ne répond plus. Cas connu, sans faute de l'appli : le simulateur redémarre Google Play Services
// et ferme l'appli avec (« depends on provider … in dying proc »).
function journal(pid) {
  try {
    return 'JOURNAL\n' + execFileSync('adb', ['logcat', '-b', 'all', '-d'], { encoding: 'utf8', maxBuffer: 3e8 }).split('\n')
      .filter(x => (/orbnote/i.test(x) && /am_|kill|died|crash|ANR|exit|dying/i.test(x)) || /FATAL|Fatal signal|lowmemorykiller/i.test(x) || (x.includes(' ' + pid + ' ') && / [EF] /.test(x)))
      .slice(-40).map(x => x.slice(0, 260)).join('\n');
  } catch (e) { return 'journal illisible : ' + e.message; }
}

async function page() {
  let souci = '';
  for (let i = 0; i < 60; i++) {
    try {
      const pid = adb('shell', 'pidof', PKG);
      adb('forward', 'tcp:9333', 'localabstract:webview_devtools_remote_' + pid);
      const t = (await (await fetch('http://127.0.0.1:9333/json')).json()).find(x => x.type === 'page' && x.url.includes('/Orb-Note/'));
      if (t) {
        const ws = new WebSocket(t.webSocketDebuggerUrl); await new Promise((r, j) => { ws.onopen = r; ws.onerror = j; });
        const js = (expression) => new Promise((r, j) => {
          const d = setTimeout(() => { console.log(journal(pid)); j(new Error('pas de réponse')); }, 20000);
          ws.onmessage = m => { const o = JSON.parse(m.data); if (o.id !== 1) return; clearTimeout(d); o.result?.exceptionDetails ? j(new Error(JSON.stringify(o.result.exceptionDetails))) : r(o.result.result.value); };
          ws.send(JSON.stringify({ id: 1, method: 'Runtime.evaluate', params: { expression, awaitPromise: true, returnByValue: true } }));
        });
        if (await js("document.readyState==='complete'&&!!document.querySelector('.memo')")) { await pause(4000); return js; }
        souci = 'page : ' + await js('location.href+" | "+document.readyState+" | "+document.body.innerText.slice(0,300)');
        ws.close();
        // Réseau de l'émulateur pas encore prêt : on rouvre l'appli, comme le ferait une personne.
        if (souci.includes('chrome-error')) { adb('shell', 'am', 'force-stop', PKG); await pause(5000); ouvrir(); }
      }
    } catch (e) { souci = String(e.message).slice(0, 300); simulateur(e); }
    await pause(2000);
  }
  console.log(journal('aucun'));
  throw new Error("l'appli ne s'affiche pas. Dernier constat : " + souci);
}
const ouvrir = () => adb('shell', 'am', 'start', '-n', PKG + '/.MainActivity');
const LIRE = `new Promise((r,j)=>{const q=indexedDB.open('classeur');q.onerror=()=>j(q.error);q.onsuccess=async()=>{const d=q.result,o={};
  for(const s of [...d.objectStoreNames]){o[s]=await new Promise((a,b)=>{const g=d.transaction(s).objectStore(s).getAll();g.onsuccess=()=>a(g.result);g.onerror=()=>b(g.error)})}
  const txt=async b=>b?await b.text():null;const blobs=await Promise.all((o.blobs||[]).map(async b=>b.id+':'+await txt(b.blob)));
  const items=(o.items||[]).map(x=>x.id+':'+JSON.stringify(x)).sort();d.close();r(JSON.stringify({items,blobs:blobs.sort(),reglage:localStorage.getItem('temoin')}))}})`;
const VERSION = "(document.body.innerText.match(/version (\\d+)/i)||[])[1]";

for (let i = 0; i < 30; i++) { try { adb('shell', 'ping', '-c', '1', '-W', '2', 'cluster10100-commits.github.io'); break; } catch (e) { const t = String(e.stdout || '') + String(e.stderr || ''); if (!/unknown host/i.test(t)) break; await pause(3000); } }
adb('install', '-r', ancienne); ouvrir();
let js = await page();
const vAvant = await js(VERSION);
await js(`new Promise((r,j)=>{localStorage.setItem('temoin','réglage gardé');const q=indexedDB.open('classeur');q.onsuccess=()=>{const d=q.result,t=d.transaction(['items','blobs'],'readwrite'),s=t.objectStore('items'),g=s.getAll();
  g.onsuccess=()=>{const m=g.result.find(x=>x.pinned&&x.title)||g.result.find(x=>x.tabId&&x.title)||g.result.find(x=>x.title);const n={...m,id:'temoin1',title:'FICHE TEMOIN é☑',updated:Date.now(),files:[]};s.put(n);t.objectStore('blobs').put({id:'photo1',blob:new Blob(['contenu photo'])})};
  t.oncomplete=()=>{d.close();r(1)};t.onerror=()=>j(t.error)}})`);
await pause(3000);
adb('shell', 'am', 'force-stop', PKG); ouvrir(); js = await page();
const avant = JSON.parse(await js(LIRE));
verifie(avant.items.some(x => x.includes('FICHE TEMOIN')) && avant.blobs.length > 0, `ancienne appli (page ${vAvant}) : ${avant.items.length} éléments et ${avant.blobs.length} photo enregistrés`);

adb('shell', 'am', 'force-stop', PKG);
adb('shell', 'svc', 'wifi', 'disable'); adb('shell', 'svc', 'data', 'disable'); await pause(5000);
adb('install', '-r', nouvelle); ouvrir(); js = await page();
const vApres = await js(VERSION);
verifie(Number(vApres) > Number(vAvant), `sans Internet, la nouvelle appli affiche ses propres pages (page ${vApres})`);
verifie(!(await js("fetch('https://api.github.com/').then(()=>true,()=>false)")), "Internet est bien coupé pendant l'essai");
const apres = JSON.parse(await js(LIRE)), perdus = avant.items.filter(x => !apres.items.includes(x));
if (perdus.length) console.log(perdus.slice(0, 3).join('\n').slice(0, 1500), '\n', apres.items.filter(x => !avant.items.includes(x)).slice(0, 3).join('\n').slice(0, 1500));
verifie(perdus.length === 0, `les ${avant.items.length} éléments sont identiques après la mise à jour`);
verifie(JSON.stringify(apres.blobs) === JSON.stringify(avant.blobs) && apres.reglage === avant.reglage, 'photo et réglages gardés');
verifie(await js("document.body.innerText.includes('FICHE TEMOIN')"), "la fiche témoin s'affiche à l'accueil");
adb('shell', 'am', 'force-stop', PKG); ouvrir(); js = await page();
verifie((await js(VERSION)) === vApres && JSON.parse(await js(LIRE)).items.some(x => x.includes('FICHE TEMOIN')), 'toujours bon à la deuxième ouverture');

adb('uninstall', PKG); adb('install', nouvelle); ouvrir(); js = await page();
verifie((await js(VERSION)) === vApres, "une installation neuve s'ouvre aussi sans Internet");
process.exit(0);
