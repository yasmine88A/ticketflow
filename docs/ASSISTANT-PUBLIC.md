# Assistant public · FR-015

Le parcours **Assistant** est disponible sans connexion. Il comprend un nom d’événement ou une demande simple telle que « Je cherche Atelier », retourne jusqu’à six événements publiés, puis affiche la fiche sélectionnée. Une recherche vide propose les six publications les plus récentes. Les résultats reflètent la réponse du catalogue au moment de la lecture.

## Démo dans Brave

Ouvrir Docker Desktop, puis exécuter les commandes depuis la racine du projet. Si une pile TicketFlow tourne déjà, l’arrêter avec `Stop-Demo.ps1 -KeepKeycloak` avant de changer de dossier de données. La démo utilise ses propres bases H2.

```powershell
Set-Location C:\Users\user\IdeaProjects\ticketflow
.\scripts\Start-Demo.ps1 -SeedDemo -Assistant -DataDirectory '.local-data/fr015-lab'
& "$env:LOCALAPPDATA\BraveSoftware\Brave-Browser\Application\brave.exe" 'http://localhost:4200/assistant'
```

`-SkipBuild` réutilise les JAR après une première compilation. Pour vérifier le parcours :

1. Cliquer sur **Chercher** avec le champ vide. Relever un nom dans la liste puis saisir « Je cherche » suivi de ce nom. Cliquer sur **Voir la fiche** et vérifier la date, le lieu, la catégorie, le prix public et la disponibilité, selon les champs renseignés pour cet événement.
2. Chercher `introuvable-fr015-987654`. Brave doit afficher **Aucun événement publié ne correspond**.
3. Pour vérifier le message **Le catalogue est momentanément indisponible**, suivre la recette de panne ci-dessous.

## Recette automatisée

Lancer la recette uniquement sur le dossier de démo dédié. Le test crée un événement publié et un brouillon dont les noms partagent un préfixe. Un relais HTTP local permet de couper puis de rétablir l’accès de MCP au catalogue, tout en laissant la base ouverte. Pour utiliser ce relais, arrêter d’abord une éventuelle pile existante avec `Stop-Demo.ps1 -KeepKeycloak`. Dans un PowerShell depuis la racine, lancer le relais et garder ce terminal ouvert.

```powershell
node.exe .\frontend\e2e\catalogue-proxy.cjs '.local-data/fr015-lab'
```

Dans un second PowerShell, depuis la même racine, démarrer la pile et exécuter la recette Brave. Le test crée et retire lui-même le marqueur de panne.

```powershell
$env:TICKETFLOW_MCP_CATALOGUE_URL = 'http://127.0.0.1:8089'
.\scripts\Start-Demo.ps1 -SkipBuild -SeedDemo -Assistant -DataDirectory '.local-data/fr015-lab'
$env:TICKETFLOW_E2E_BROWSER_PATH = "$env:LOCALAPPDATA\BraveSoftware\Brave-Browser\Application\brave.exe"
$env:TICKETFLOW_FR015_DATA_DIR = Join-Path $PWD '.local-data\fr015-lab'
Push-Location frontend
npm.cmd run test:e2e -- --grep FR015 --workers=1
Pop-Location
```

Pour observer manuellement la panne dans Brave, utiliser cette même pile et créer le marqueur dans le second terminal. Relancer la recherche après avoir retiré le fichier. Fermer le terminal du relais après la démo.

```powershell
$marker = '.local-data\fr015-lab\catalogue.offline'
New-Item -ItemType File -Path $marker
# Dans Brave, refaire la recherche et observer le message d’indisponibilité.
Remove-Item -LiteralPath $marker
# Dans Brave, refaire la même recherche et retrouver les résultats.
```

Les résultats réellement observés figurent dans [VALIDATION.md](VALIDATION.md#fr-015--assistant-public).

## Contrats et périmètre

- La Gateway expose uniquement `GET /api/v1/assistant/events?q=…` et `GET /api/v1/assistant/events/{id}`. Ces lectures publiques ne transmettent pas de jeton utilisateur à Assistant Service. L’identifiant d’un événement non publié reçoit HTTP 404. Une panne bloquante renvoie HTTP 503.
- Assistant Service appelle le serveur privé sur `127.0.0.1:8087/mcp` via MCP Streamable HTTP avec le SDK Java. Le script fournit une identité de service dédiée conservée sous `.local-data`. La Gateway ne route pas `/mcp`. Le serveur refuse les appels sans identité et les requêtes portant un en-tête `Origin`.
- La liste d’outils contient `search_public_events` et `get_public_event`. Chaque appel valide son schéma et utilise seulement les deux méthodes GET publiques d’Event Service, qui applique le statut `PUBLISHED`. La projection conserve la référence, le nom, la date, le lieu, la catégorie, le prix de départ et la disponibilité. Les descriptions libres, les identités et les données de réservation restent hors de cette projection.
- Cette étape traite des formulations simples et des fiches structurées, sans fournisseur LLM ni mémoire de conversation. Les outils personnels et les intégrations de canal font l’objet d’autres exigences.
