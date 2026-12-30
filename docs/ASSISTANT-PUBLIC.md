# Assistant public · FR-015

Le bouton rouge en bas à droite ouvre le chat du catalogue après connexion. Il combine le nom, la catégorie, la ville, les dates et le prix de départ, puis retourne jusqu’à six événements publiés. **Voir les événements récents** affiche les dernières publications. Le chat conserve les messages et la recherche en cours pendant la navigation dans l’application et après fermeture de sa fenêtre. Une déconnexion ou un rechargement complet efface l’historique côté navigateur.

## Démo dans Brave

Ouvrir Docker Desktop, puis exécuter les commandes depuis la racine du projet. Si une pile TicketFlow tourne déjà, l’arrêter avec `Stop-Demo.ps1 -KeepKeycloak` avant de changer de dossier de données. La démo utilise ses propres bases H2.

```powershell
Set-Location C:\Users\user\IdeaProjects\ticketflow
.\scripts\Start-Demo.ps1 -SeedDemo -Assistant -DataDirectory '.local-data/fr015-filters-lab'
& "$env:LOCALAPPDATA\BraveSoftware\Brave-Browser\Application\brave.exe" 'http://localhost:4200/'
```

`-SkipBuild` réutilise les JAR après une première compilation. Pour vérifier le parcours :

1. Préparer les événements de la recette ci-dessous ou les créer dans l’administration en renseignant **Ville** séparément de **Lieu**. Prévoir à Casablanca un atelier publié le samedi à 16 h à 60 DH, et deux le dimanche, à 18 h à 70 DH et à 19 h à 80 DH.
2. Connecter Alice dans Brave. Ouvrir le bouton rouge avec le robot, saisir **Je cherche un atelier à Casablanca ce week-end, à moins de 100 DH** et appuyer sur **Envoyer**. Les trois ateliers publiés figurent dans la réponse.
3. Fermer le chat avec **Échap**, ouvrir **Les événements**, puis rouvrir le chat. La première question et ses résultats sont toujours visibles. Saisir **Et parmi ceux-là, lesquels commencent après 18 h ?**. Seul l’atelier de 19 h figure dans la nouvelle réponse. La carte et la fiche affichent **19:00**. Les critères Atelier, Casablanca, dates du week-end et prix inférieur à 100 DH restent appliqués.
4. Pour vérifier les exclusions, créer un événement qui diffère par un seul critère. La recette couvre Rabat, le lundi, un concert, le prix de 100 DH et un brouillon. Elle crée aussi une publication dont la ville manque. L’assistant signale alors que la ville n’a pas pu être vérifiée.

## Recette automatisée

Lancer la recette uniquement sur le dossier de démo dédié. Les événements synthétiques de la recherche combinée sont identifiés par le samedi du week-end et réutilisés si la recette est relancée pendant la même semaine. Un relais HTTP local permet de couper puis de rétablir l’accès de MCP au catalogue en laissant la base ouverte. Pour utiliser ce relais, arrêter d’abord la pile existante avec `Stop-Demo.ps1 -KeepKeycloak`. Dans un PowerShell depuis la racine, lancer le relais et garder ce terminal ouvert.

```powershell
node.exe .\frontend\e2e\catalogue-proxy.cjs '.local-data/fr015-filters-lab'
```

Dans un second PowerShell, configurer le fournisseur local et démarrer la pile. Pour cette recette, Ollama doit être démarré sur ce PC et le modèle `qwen3-vl:2b-instruct` doit être installé. `-SkipBuild` suppose des JAR à jour. Le test crée et retire lui-même le marqueur de panne.

```powershell
$env:TICKETFLOW_MCP_CATALOGUE_URL = 'http://127.0.0.1:8089'
$env:TICKETFLOW_LLM_URL = 'http://127.0.0.1:11434/v1/chat/completions'
$env:TICKETFLOW_LLM_MODEL = 'qwen3-vl:2b-instruct'
.\scripts\Start-Demo.ps1 -SkipBuild -SeedDemo -Assistant -DataDirectory '.local-data/fr015-filters-lab'
$warm = @{ model = $env:TICKETFLOW_LLM_MODEL; keep_alive = '20m'; stream = $false } | ConvertTo-Json
Invoke-RestMethod 'http://127.0.0.1:11434/api/generate' -Method Post -ContentType 'application/json' -Body $warm
$env:TICKETFLOW_E2E_BROWSER_PATH = "$env:LOCALAPPDATA\BraveSoftware\Brave-Browser\Application\brave.exe"
$env:TICKETFLOW_FR015_DATA_DIR = Join-Path $PWD '.local-data\fr015-filters-lab'
$env:TICKETFLOW_FR015_MODEL_REQUIRED = '1'
Push-Location frontend
npm.cmd run test:e2e -- --grep FR015 --workers=1
Pop-Location
```

Pour observer manuellement la panne dans Brave, utiliser cette même pile et créer le marqueur dans le second terminal. Relancer la recherche après avoir retiré le fichier. Fermer le terminal du relais après la démo.

```powershell
$marker = '.local-data\fr015-filters-lab\catalogue.offline'
New-Item -ItemType File -Path $marker
# Dans Brave, refaire la recherche et observer le message d’indisponibilité.
Remove-Item -LiteralPath $marker
# Dans Brave, refaire la même recherche et retrouver les résultats.
```

Les résultats réellement observés figurent dans [VALIDATION.md](VALIDATION.md#fr-015--filtres-combinés-et-suivi).

## Contrats et périmètre

- `POST /api/v1/assistant/search` reçoit une question publique et, au suivi, un identifiant temporaire. `GET /api/v1/assistant/events/{id}` retourne la fiche, avec HTTP 404 pour un événement non publié. Le GET de recherche simple demeure compatible. La Gateway retire les jetons utilisateur de ces appels.
- Assistant Service appelle le serveur privé sur `127.0.0.1:8087/mcp` via MCP Streamable HTTP avec le SDK Java. Le script fournit une identité de service dédiée conservée sous `.local-data`. La Gateway ne route pas `/mcp`. Le serveur refuse les appels sans identité et les requêtes portant un en-tête `Origin`.
- Les outils `search_public_events` et `get_public_event` sont en lecture seule. Le catalogue applique le statut publié et tous les filtres avant la limite. Une ville absente sur une publication qui pourrait correspondre est signalée. Les dates et horaires sont interprétés en heure du Maroc. Un week-end va du samedi au dimanche inclus. Les seuils « moins de 100 DH » et « après 18 h » sont stricts. Le tarif comparé est le prix de départ publié.
- L’API conserve l’instant `startsAt`. Le catalogue calcule `startsAtLocal` en `Africa/Casablanca` et Brave affiche cette heure sans la reconvertir. L’administration envoie son heure de saisie marocaine au serveur. Les instants existants ne sont pas migrés.
- L’adaptateur accepte un endpoint Chat Completions compatible via `TICKETFLOW_LLM_URL`, `TICKETFLOW_LLM_MODEL` et, si nécessaire, une clé `TICKETFLOW_LLM_API_KEY` fournie au lancement. Ollama en boucle locale fonctionne sans clé. Le modèle propose des filtres structurés. Le serveur les valide avant toute lecture MCP. Le champ `interpretation` distingue `LLM` de `RULES`. Sans modèle, ou si la réponse est inutilisable, les formulations reconnues restent couvertes par les règles locales. Une demande hors périmètre affiche ce qui doit être précisé. [Compatibilité Ollama](https://docs.ollama.com/api/openai-compatibility)
- Le suivi conserve uniquement les filtres, y compris le terme de recherche s’il y en a un, en mémoire serveur pendant 15 minutes d’inactivité. Un rechargement de la page démarre un contexte neuf. Le serveur n’enregistre pas d’historique des messages. Il ne transmet au modèle aucune description, identité ou réservation issue de TicketFlow.
