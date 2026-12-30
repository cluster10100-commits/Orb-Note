# Or Note To Be pour Windows

Une petite fenêtre Windows (C#, WebView2) qui affiche l'appli web `index.html`, et son installeur (Inno Setup).

- `src/` : la fenêtre. `pont.js` : ce qui relie l'appli à Windows (dictée Windows + H, sauvegardes, mise à jour).
- `construire.ps1` : fabrique `sortie/Or-Note-To-Be-Installer.exe` (sous Windows).
- `tests/essai.js` : installe, écrit, ferme, rouvre, met à jour, réinstalle et désinstalle.
- Notes : `%LOCALAPPDATA%\Or Note To Be\Donnees`. Elles sont liées à l'adresse interne `ornotetobe.example` : **ne jamais changer cette adresse** (`Hote` dans `Fenetre.cs`).
- L'appli web se met à jour seule depuis GitHub Pages (liste `CORE` de `sw.js`). Un changement dans `windows/` demande un nouvel installeur.
- Le `.exe` n'est pas encore signé.
