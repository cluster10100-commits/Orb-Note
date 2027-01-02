# Or Note To Be pour Windows

Une petite fenêtre Windows (C#, WebView2) qui affiche l'appli web `index.html`, et son installeur (Inno Setup).

- `src/` : la fenêtre. `pont.js` : ce qui relie l'appli à Windows (dictée Windows + H, sauvegardes, mise à jour).
- `construire.ps1` : fabrique `sortie/Or-Note-To-Be-Installer.exe` (sous Windows).
- `tests/essai.js` : installe, écrit, ferme, rouvre, met à jour, réinstalle et désinstalle.
- Mises à jour entre appareils : chaque appareil annonce sa version (`myVers` dans `index.html`), `__VERSION__` de `pont.js` est remplacé par la version du programme.
- Synchro : `src/Reseau.cs` cherche le téléphone sur les vrais réseaux du PC et lui parle en direct (ports 47821 à 47824, page déjà chiffrée). Aucun relais Internet. Côté page : ce qui commence par `PC` dans `index.html`.
- Raccourcis du bureau : `src/Raccourcis.cs` écrit le raccourci et son icône, puis relance le programme avec `--ouvrir <numéro>`. Dans `index.html`, tout ce qui commence par `desk`, et `orbOuvrir`. Le raccourci ne contient que le nom et le numéro ; le code est toujours demandé.
- Notes : `%LOCALAPPDATA%\Or Note To Be\Donnees`. Elles sont liées à l'adresse interne `ornotetobe.example` : **ne jamais changer cette adresse** (`Hote` dans `Fenetre.cs`).
- L'appli web se met à jour seule depuis GitHub Pages (liste `CORE` de `sw.js`). Un changement dans `windows/` demande un nouvel installeur.
- Le `.exe` n'est pas encore signé.
