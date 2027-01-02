/* Essai complet sur un vrai Windows : installer, écrire, fermer, rouvrir, mettre à jour, réinstaller, désinstaller. */
const { chromium } = require('playwright-core');
const { execFileSync, spawn } = require('child_process');
const http = require('http'), fs = require('fs'), path = require('path');
const RACINE = path.join(__dirname, '..', '..'), LOCAL = process.env.LOCALAPPDATA;
const EXE = path.join(LOCAL, 'Programs', 'Or Note To Be', 'Or Note To Be.exe');
const INSTALLEUR = path.join(__dirname, '..', 'sortie', 'Or-Note-To-Be-Installer.exe');
const CAPT = path.join(__dirname, '..', 'captures'); fs.mkdirSync(CAPT, { recursive: true });
const dors = ms => new Promise(r => setTimeout(r, ms));
let ok = 0, ko = 0; const verif = (c, m) => { c ? ok++ : ko++; console.log((c ? 'OK    ' : 'RATE  ') + m); };
const ps = s => execFileSync('powershell', ['-NoProfile', '-Command', s], { encoding: 'utf8' }).trim();
const BUREAU = ps("[Environment]::GetFolderPath('Desktop')"), DOCS = ps("[Environment]::GetFolderPath('MyDocuments')");
const nbFenetres = () => +ps("@(Get-Process | Where-Object { $_.ProcessName -eq 'Or Note To Be' }).Count");
const ecran = n => ps(`Add-Type -AssemblyName System.Windows.Forms,System.Drawing; $b=[Windows.Forms.Screen]::PrimaryScreen.Bounds; $i=New-Object Drawing.Bitmap $b.Width,$b.Height; [Drawing.Graphics]::FromImage($i).CopyFromScreen(0,0,0,0,$i.Size); $i.Save('${path.join(CAPT, n)}')`);

/* Faux site : même appli, numéro de version 99998 */
let demandes = 0;
const site = http.createServer((q, r) => {
  demandes++; const f = decodeURIComponent(q.url.split('?')[0]).slice(1); const p = path.join(RACINE, f);
  if (!fs.existsSync(p) || !fs.statSync(p).isFile()) { r.writeHead(404); return r.end(); }
  let d = fs.readFileSync(p);
  if (f === 'sw.js') d = Buffer.from(d.toString().replace(/classeur-v\d+/, 'classeur-v99998'));
  if (f === 'index.html') d = Buffer.from(d.toString().replace(/WEBV='\d+'/, "WEBV='99998'"));
  r.end(d);
});
const journal = () => { try { console.log(fs.readFileSync(path.join(LOCAL, 'Or Note To Be', 'journal.txt'), 'utf8')); } catch (_) {} };
const erreurs = [];
let nav;
async function ouvrir() {
  spawn(EXE, [], { detached: true, stdio: 'ignore', env: { ...process.env, ORNOTE_SOURCE: 'http://127.0.0.1:8123/', ORNOTE_ESSAI: '--remote-debugging-port=9222 --use-fake-device-for-media-stream' } }).unref();
  const t = Date.now();
  for (let i = 0; i < 80; i++) {
    await dors(500);
    try {
      nav = await chromium.connectOverCDP('http://127.0.0.1:9222');
      const pg = nav.contexts()[0].pages().find(p => p.url().includes('ornotetobe.example'));
      if (pg) { await pg.waitForSelector('#memot', { timeout: 15000 }); pg.on('pageerror', e => erreurs.push(e.message)); console.log('      ouverte en ' + (Date.now() - t) + ' ms'); await dors(1200); return pg; }
      await nav.close();
    } catch (e) { if (i === 79) throw e; }
  }
  throw new Error('la fenêtre ne s\'ouvre pas');
}
async function fermer() {
  ps("Get-Process | Where-Object { $_.ProcessName -eq 'Or Note To Be' } | ForEach-Object { [void]$_.CloseMainWindow() }");
  for (let i = 0; i < 30 && nbFenetres(); i++) await dors(500);
  await nav.close().catch(() => {}); await dors(2500); return nbFenetres() === 0;
}
const version = pg => pg.evaluate(async () => (await (await fetch('index.html')).text()).match(/WEBV='(\d+)'/)[1]);
const fiches = pg => pg.evaluate(() => new Promise(r => { const q = indexedDB.open('classeur'); q.onsuccess = () => { const t = q.result.transaction('items').objectStore('items').getAll(); t.onsuccess = () => { q.result.close(); r(t.result); }; }; }));
const attendre = async (f, ms) => { for (const t = Date.now(); Date.now() - t < ms; await dors(300)) { const v = await f().catch(() => null); if (v) return v; } return null; };

/* Un « téléphone » : la même appli dans un autre navigateur, avec la porte wifi de LanServer.java refaite ici.
   Il écoute sur la vraie adresse réseau de la machine : le programme doit le trouver tout seul. */
async function telephone() {
  const ip = ps("(Get-NetIPConfiguration | Where-Object { $_.IPv4DefaultGateway } | Select-Object -First 1).IPv4Address.IPAddress");
  const nv = await chromium.launch({ channel: 'msedge' }), ctx = await nv.newContext({ locale: 'fr-FR' });
  await ctx.route('https://tel.test/**', r => { const f = new URL(r.request().url()).pathname.slice(1) || 'index.html', p = path.join(RACINE, f); fs.existsSync(p) && f !== 'sw.js' ? r.fulfill({ path: p }) : r.fulfill({ status: 404, body: '' }); });
  await ctx.route('https://ntfy.sh/**', r => r.abort());
  const attentes = {}; let num = 0;
  await ctx.exposeFunction('__rep', (id, code, corps) => attentes[id] && attentes[id](code, corps));
  await ctx.addInitScript(ip => {
    localStorage.setItem('classeur-devName', '"Téléphone"');
    if (navigator.serviceWorker) navigator.serviceWorker.register = () => Promise.resolve(); // pas de site réel derrière ce faux téléphone
    window.OrbAndroid = new Proxy({ lanStart: () => JSON.stringify({ port: 47821, ips: [ip] }), lanStop: () => {}, lanReply: (i, c, b) => window.__rep(i, c, b), appVersion: () => '9.9.9', isViewer: () => false, isFind: () => false, folderName: () => '' }, { get: (o, k) => o[k] });
  }, ip);
  const pg = await ctx.newPage(); pg.on('pageerror', e => erreurs.push('téléphone : ' + e.message));
  await pg.goto('https://tel.test/index.html'); await pg.waitForSelector('#memot');
  const srv = http.createServer((q, r) => {
    const fin = (c, b) => { r.writeHead(c, { 'Content-Type': 'text/plain; charset=utf-8' }); r.end(b); };
    const [chemin, session = ''] = q.url.split('?'); if (chemin === '/orb/ping') return fin(200, 'orb1');
    let d = ''; q.setEncoding('utf8'); q.on('data', x => d += x); q.on('end', () => { const id = ++num; attentes[id] = (c, b) => { delete attentes[id]; fin(c, b); }; pg.evaluate(a => window.orbLan(...a), [id, chemin.slice(5), session, d]).catch(() => fin(504, '')); });
  });
  await new Promise((r, j) => { srv.on('error', j); srv.listen(47821, ip, r); });
  return { pg, ip, fin: async () => { srv.close(); srv.closeAllConnections(); await nv.close(); } };
}
const postit = async (pg, t) => { await pg.click('#postit'); await pg.waitForTimeout(400); const c = await pg.$('[data-m=app],[data-pi=app]'); if (c) await c.click(); await pg.waitForSelector('#pitxt'); await pg.fill('#pitxt', t); await pg.click('[data-pi=ok]'); await dors(500); };
const a = async (pg, t) => (await fiches(pg)).some(n => (n.body || '').includes(t));
const installer = () => execFileSync(INSTALLEUR, ['/VERYSILENT', '/SUPPRESSMSGBOXES', '/NORESTART', '/LANG=fr', '/TASKS=bureau']);

(async () => {
  const locale = fs.readFileSync(path.join(RACINE, 'sw.js'), 'utf8').match(/classeur-v(\d+)/)[1];
  ps(`$s=(New-Object -ComObject WScript.Shell).CreateShortcut('${path.join(BUREAU, 'Or Note To Be.lnk')}'); $s.TargetPath='C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe'; $s.Save()`);
  const enLigne = await (await fetch('https://cluster10100-commits.github.io/Orb-Note/sw.js')).text().catch(() => '');
  verif(/classeur-v\d+/.test(enLigne), 'adresse des mises à jour joignable : ' + (enLigne.match(/classeur-v\d+/) || [''])[0]);
  installer();
  verif(fs.existsSync(EXE), 'installé sans mot de passe administrateur');
  verif(fs.existsSync(path.join(BUREAU, 'Or Note To Be.lnk')), 'raccourci sur le bureau');
  verif(fs.existsSync(path.join(BUREAU, 'Or Note To Be (Edge).lnk')), 'ancien raccourci Edge gardé sous un autre nom');

  let pg = await ouvrir();
  verif(await version(pg) === locale, 'ouvre la version livrée (v' + locale + '), site éteint');
  verif(await pg.evaluate(() => isSecureContext && !!indexedDB), 'stockage des notes disponible');
  verif(await pg.evaluate(() => navigator.storage.persisted()), 'notes protégées si le disque est plein');
  ecran('1-accueil.png');
  await postit(pg, 'Acheter du pain');
  verif((await fiches(pg)).some(n => /Acheter du pain/.test(n.body || '')), 'post-it créé');
  await pg.click('#memot'); await pg.keyboard.type('Rappeler le garage'); // fermeture aussitôt, en pleine frappe
  verif(await fermer(), 'se ferme proprement');

  pg = await ouvrir();
  verif(await pg.inputValue('#memot') === 'Rappeler le garage', 'mémo retrouvé, même fermé en pleine frappe');
  verif((await fiches(pg)).some(n => /Acheter du pain/.test(n.body || '')), 'post-it retrouvé après réouverture');
  spawn(EXE, [], { stdio: 'ignore' }); await dors(3000);
  verif(nbFenetres() === 1, 'relancer ne crée pas une deuxième fenêtre');

  // Que répond la dictée intégrée au moteur ? (information)
  console.log('      dictée du moteur : ' + await pg.evaluate(() => new Promise(r => { const f = document.createElement('iframe'); document.body.appendChild(f); const S = f.contentWindow.webkitSpeechRecognition; if (!S) return r('absente'); const x = new S(), l = []; x.lang = 'fr-FR'; ['start', 'audiostart', 'end'].forEach(k => x['on' + k] = () => l.push(k)); x.onerror = e => l.push('erreur ' + e.error); try { x.start(); } catch (e) { l.push(e.message); } setTimeout(() => { f.remove(); r(l.join(', ') || 'aucune réponse'); }, 8000); })));
  await pg.click('#qmic');
  const dic = await pg.waitForSelector('.pc-dictee textarea', { timeout: 15000 }).catch(() => null);
  if (dic) {
    await dors(1500); ecran('2-dictee.png'); await pg.keyboard.press('Escape').catch(() => {});
    if (!await pg.$('.pc-dictee')) { await pg.click('#qmic'); await pg.waitForSelector('.pc-dictee textarea'); }
    await pg.fill('.pc-dictee textarea', 'garage'); await pg.click('.pc-dictee [data-ok]'); await dors(600);
    verif(await pg.inputValue('#q') === 'garage', 'texte dicté envoyé dans la recherche');
    await pg.click('#qclear');
  } else console.log('      dictée de secours non déclenchée (le moteur écoute)');

  // Association et synchro avec un téléphone du réseau
  const tel = await telephone(); console.log('      téléphone d\'essai sur ' + tel.ip);
  await postit(tel.pg, 'Venu du téléphone');
  await tel.pg.click('#menu'); await tel.pg.click('[data-m=wsync]'); await tel.pg.click('[data-m=code]');
  const code = (await tel.pg.textContent('.synccode')).trim();
  await pg.click('#menu'); await pg.click('[data-m=wsync]'); await pg.screenshot({ path: path.join(CAPT, '4-synchro.png') });
  verif(!await pg.$('#mbox [data-m=code]') && /Sur le téléphone/.test(await pg.textContent('#mbox')), 'le PC explique le bon sens : code sur le téléphone');
  await pg.click('[data-m=enter]'); await pg.fill('#paircode', code); const t0 = Date.now(); await pg.click('[data-m=ok]');
  const oui = await tel.pg.waitForSelector('#mbox [data-m=ok]', { timeout: 30000 }).catch(() => null);
  verif(oui, 'téléphone trouvé tout seul, sans question du navigateur, en ' + (Date.now() - t0) + ' ms');
  await oui.click();
  verif(await attendre(() => pg.evaluate(() => JSON.parse(localStorage.getItem('classeur-syncPairs') || '[]').length), 20000), 'appareils associés');
  const maj = await pg.waitForSelector('#mbox [data-syncgo]', { timeout: 30000 }).catch(() => null);
  verif(maj, 'le PC voit les nouveautés du téléphone'); await dors(500); await pg.screenshot({ path: path.join(CAPT, '5-synchro-nouveautes.png') });
  await pg.click('#mbox [data-syncgo]');
  verif(await attendre(() => a(pg, 'Venu du téléphone'), 30000), 'fiche du téléphone reçue sur le PC');
  const surTel = await attendre(() => a(tel.pg, 'Acheter du pain'), 5000);
  if (!surTel) { const b = await tel.pg.waitForSelector('[data-syncgo]', { timeout: 20000 }).catch(() => null); if (b) await b.click(); }
  verif(surTel || await attendre(() => a(tel.pg, 'Acheter du pain'), 30000), 'fiche du PC reçue sur le téléphone');
  await dors(1500); await pg.screenshot({ path: path.join(CAPT, '6-synchro-faite.png') });
  verif(!await pg.evaluate(() => performance.getEntriesByType('resource').some(x => /ntfy/.test(x.name))), 'aucun relais Internet utilisé');
  await pg.click('#mbox [data-m=no]');
  verif(await fermer(), 'se ferme pendant la liaison'); pg = await ouvrir();
  verif(await attendre(() => pg.evaluate(async () => { document.querySelector('#menu').click(); await new Promise(r => setTimeout(r, 300)); document.querySelector('[data-m=wsync]').click(); await new Promise(r => setTimeout(r, 300)); return /en direct par le wifi/.test(document.querySelector('#mbox').textContent); }), 40000), 'retrouve le téléphone tout seul après réouverture');
  await pg.click('#mbox [data-m=no]'); await tel.fin();

  const dossierS = path.join(DOCS, 'Or Note To Be', 'Sauvegardes');
  // Playwright détourne les téléchargements : on rend la main à l'appli.
  await (await nav.newBrowserCDPSession()).send('Browser.setDownloadBehavior', { behavior: 'default' });
  await pg.evaluate(() => { const b = document.createElement('button'); b.dataset.act = 'backup'; b.id = 'tsv'; document.querySelector('#app').appendChild(b); b.click(); });
  await dors(4000); ecran('3-sauvegarde.png');
  const sv = fs.existsSync(dossierS) ? fs.readdirSync(dossierS) : [];
  verif(sv.length === 1 && JSON.parse(fs.readFileSync(path.join(dossierS, sv[0]))).items.some(n => /Acheter du pain/.test(n.body || '')), 'sauvegarde dans Documents, lisible et complète : ' + sv);

  await new Promise(r => site.listen(8123, '127.0.0.1', r));
  await pg.click('#refresh'); await dors(9000);
  verif(await version(pg) === '99998', 'le bouton Rafraîchir installe la nouvelle version (' + demandes + ' fichiers demandés)');
  verif(await pg.inputValue('#memot') === 'Rappeler le garage', 'notes toujours là après la mise à jour');
  verif(await fermer(), 'se ferme encore proprement'); site.close(); site.closeAllConnections();

  pg = await ouvrir();
  verif(await version(pg) === '99998', 'garde la nouvelle version, sans Internet');
  await fermer();
  installer(); pg = await ouvrir();
  verif(await pg.inputValue('#memot') === 'Rappeler le garage' && (await fiches(pg)).some(n => /Acheter du pain/.test(n.body || '')), 'notes gardées après réinstallation');
  verif(!erreurs.length, 'aucune erreur dans la page ' + erreurs.join(' | '));
  await fermer();
  execFileSync(path.join(path.dirname(EXE), 'unins000.exe'), ['/VERYSILENT', '/SUPPRESSMSGBOXES', '/NORESTART']); await dors(4000);
  verif(!fs.existsSync(EXE) && !fs.existsSync(path.join(BUREAU, 'Or Note To Be.lnk')), 'désinstallé');
  verif(fs.existsSync(path.join(LOCAL, 'Or Note To Be', 'Donnees')), 'notes gardées après désinstallation');
  journal(); console.log(`\n${ok} OK, ${ko} ratés`); process.exit(ko ? 1 : 0);
})().catch(e => {
  console.log('ARRET ' + e.stack); try { ecran('erreur.png'); } catch (_) {}
  try { console.log(fs.readFileSync(path.join(LOCAL, 'Or Note To Be', 'journal.txt'), 'utf8')); } catch (_) {}
  process.exit(1);
});
