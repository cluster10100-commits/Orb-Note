/* Pont entre l'appli web et la fenêtre Windows. Ajouté par le .exe : l'appli web elle-même n'est pas modifiée. */
(() => {
  if (window.top !== window.self || !window.chrome || !chrome.webview) return;
  const pc = chrome.webview;
  const dire = m => pc.postMessage(m);
  const attentes = {};
  const attendre = (nom, ms) => new Promise(ok => { const t = setTimeout(ok, ms); attentes[nom] = () => { clearTimeout(t); ok(); }; });
  /* Synchro wifi : le programme parle au téléphone à la place de la page (voir « PC » dans index.html). */
  const lan = {}; let numero = 0, recherche = null;
  const lanDire = (suite, ms) => new Promise(ok => {
    const id = ++numero, t = setTimeout(() => { delete lan[id]; ok({ code: 0, text: '' }); }, ms);
    lan[id] = r => { clearTimeout(t); delete lan[id]; ok(r); };
    dire('lan|' + id + '|' + suite);
  });
  window.OrbPC = {
    version: '__VERSION__', // remplacé par la fenêtre
    fetch: async (base, chemin, corps, ms) => {
      const r = await lanDire([Math.round(ms), base, chemin, corps === null ? 'G' : 'P', corps === null ? '' : corps].join('|'), ms + 3000);
      if (!r.code) throw new Error('pas de réponse');
      return r;
    },
    /* raccourci sur le bureau : cible (d-… ou f-…), nom, images PNG de l'icône en base64 */
    bureau: (cible, nom, images) => lanDire('bureau|' + [cible, encodeURIComponent(nom), images.join(',')].join('|'), 15000).then(r => r.code === 200 ? 'ok' : ''),
    /* téléphones où l'appli est ouverte, sur les vrais réseaux de ce PC */
    find: () => recherche || (recherche = lanDire('cherche', 20000).then(r => {
      recherche = null;
      return r.text ? r.text.split(',').map(x => ({ ip: x.split(':')[0], port: +x.split(':')[1] })) : [];
    }))
  };

  pc.addEventListener('message', e => {
    if (typeof e.data === 'string' && e.data.startsWith('lan|')) {
      const [, id, code] = e.data.split('|', 3), f = lan[id];
      if (f) f({ code: +code, text: e.data.slice(6 + id.length + code.length) });
      return;
    }
    if (typeof e.data === 'string' && e.data.startsWith('ouvrir|')) { window.orbOuvrir && window.orbOuvrir(e.data.slice(7)); return; }
    if (attentes[e.data]) { attentes[e.data](); delete attentes[e.data]; }
    if (e.data === 'sauve') bandeau('Sauvegarde rangée dans Documents › Or Note To Be › Sauvegardes', 'Ouvrir le dossier', () => dire('dossier-sauvegardes'));
    if (e.data === 'sauve-rate') bandeau('La sauvegarde n\'a pas pu être enregistrée. Vérifiez la place sur le disque, puis réessayez.');
    if (e.data === 'dictee-rate') bandeau('Appuyez sur les touches Windows + H pour dicter.');
  });

  /* Les fichiers sont déjà sur le disque : le cache hors ligne est inutile. Le bouton « Mettre à jour » passe par la fenêtre. */
  try {
    const sw = navigator.serviceWorker;
    if (sw) {
      sw.register = () => Promise.resolve();
      sw.getRegistration = async () => { const fin = attendre('maj-faite', 45000); dire('maj'); await fin; return undefined; };
    }
  } catch (e) {}

  /* Une sauvegarde devient un fichier, pas un « partage ». */
  try {
    const peut = navigator.canShare && navigator.canShare.bind(navigator);
    if (peut) navigator.canShare = d => !(d && d.files && [...d.files].some(f => /\.json$/i.test(f.name))) && peut(d);
  } catch (e) {}

  window.__pcFermer = () => {
    try { document.activeElement && document.activeElement.blur(); } catch (e) {}
    window.dispatchEvent(new Event('pagehide'));
    return true;
  };

  /* Dictée : d'abord celle du moteur, sinon celle de Windows (Windows + H) dans une petite fenêtre. */
  const Moteur = window.SpeechRecognition || window.webkitSpeechRecognition;
  let moteurOK = !!Moteur;
  class Dictee {
    constructor() { this.lang = 'fr-FR'; this.interimResults = false; this.maxAlternatives = 1; }
    start() { if (moteurOK) this._moteur(); else this._windows(); }
    stop() { this._r && this._r.stop(); }
    abort() { this._r && this._r.abort(); }
    _fin() { this.onend && this.onend({}); }
    _moteur() {
      const r = this._r = new Moteur(); let repli = false, recu = false;
      const passer = () => { if (repli || recu) return; repli = true; moteurOK = false; clearTimeout(garde); try { r.abort(); } catch (e) {} this._windows(); };
      const garde = setTimeout(passer, 5000);
      r.lang = this.lang; r.interimResults = false; r.maxAlternatives = 1;
      r.onaudiostart = () => clearTimeout(garde);
      r.onresult = e => { recu = true; if (!repli && this.onresult) this.onresult(e); };
      r.onerror = e => {
        clearTimeout(garde); if (repli) return;
        if (e.error === 'no-speech') { bandeau('Rien entendu. Touchez le micro et parlez juste après.'); return; }
        if (e.error !== 'aborted') passer();
      };
      r.onend = () => { clearTimeout(garde); if (!repli) this._fin(); };
      try { r.start(); } catch (e) { passer(); }
    }
    _windows() {
      fenetreDictee(t => { if (t && this.onresult) this.onresult({ results: [[{ transcript: t, confidence: 1 }]] }); this._fin(); });
    }
  }
  window.SpeechRecognition = window.webkitSpeechRecognition = Dictee;

  const style = () => {
    if (document.getElementById('pc-style')) return;
    const s = document.createElement('style'); s.id = 'pc-style';
    s.textContent = `
/* en haut : le micro de Windows s'affiche en dessous */
.pc-dictee{margin:20px auto auto;border:0;border-radius:20px;padding:20px;width:min(520px,calc(100vw - 32px));background:var(--paper);color:var(--ink);font:inherit;box-shadow:0 20px 60px #0008}
.pc-dictee::backdrop{background:#0007}
.pc-dictee h3{margin:0 0 6px;font-size:20px}.pc-dictee p{margin:0 0 12px;opacity:.8;font-size:15px}
.pc-dictee textarea{width:100%;box-sizing:border-box;min-height:120px;border:1px solid var(--line);border-radius:12px;padding:12px;background:var(--bg);color:var(--ink);font:inherit;font-size:17px;resize:vertical}
.pc-dictee div{display:flex;gap:10px;justify-content:flex-end;margin-top:14px}
.pc-bandeau{position:fixed;left:50%;bottom:24px;transform:translateX(-50%);z-index:99999;display:flex;gap:14px;align-items:center;width:max-content;max-width:calc(100vw - 32px);box-sizing:border-box;padding:12px 16px;border-radius:14px;background:var(--head,#2b1d3a);color:var(--headink,#fff);font-size:15px;box-shadow:0 8px 30px #0006}
.pc-bandeau button{border:0;background:none;color:inherit;font:inherit;font-weight:700;text-decoration:underline;cursor:pointer;white-space:nowrap}`;
    document.head.appendChild(s);
  };

  function fenetreDictee(fini) {
    style();
    const d = document.createElement('dialog'); d.className = 'pc-dictee';
    d.innerHTML = '<h3>Parlez, le texte s\'écrit ici</h3><p>Le micro de Windows s\'ouvre tout seul. Sinon, appuyez sur les touches <b>Windows + H</b>.</p><textarea aria-label="Texte dicté"></textarea><div><button type="button" class="btn" data-x>Annuler</button><button type="button" class="btn pri" data-ok>Utiliser ce texte</button></div>';
    const z = d.querySelector('textarea'); let clos = false;
    const fermer = t => { if (clos) return; clos = true; d.close(); d.remove(); fini(t); };
    d.querySelector('[data-x]').onclick = () => fermer('');
    d.querySelector('[data-ok]').onclick = () => fermer(z.value.trim());
    d.addEventListener('cancel', e => { e.preventDefault(); fermer(''); });
    d.addEventListener('keydown', e => e.stopPropagation());
    document.body.appendChild(d); d.showModal(); z.focus();
    setTimeout(() => { if (!clos) { z.focus(); dire('dictee'); } }, 250);
  }

  function bandeau(texte, bouton, action) {
    style();
    document.querySelectorAll('.pc-bandeau').forEach(x => x.remove());
    const b = document.createElement('div'); b.className = 'pc-bandeau'; b.setAttribute('role', 'status');
    const s = document.createElement('span'); s.textContent = texte; b.appendChild(s);
    if (bouton) { const k = document.createElement('button'); k.type = 'button'; k.textContent = bouton; k.onclick = () => { b.remove(); action(); }; b.appendChild(k); }
    document.body.appendChild(b); setTimeout(() => b.remove(), 9000);
  }
})();
