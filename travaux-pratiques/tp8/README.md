# TP8 · Keycloak et contrôle des rôles

## Parties A à D

Depuis la racine du dépôt, avec Java 21, Maven, PowerShell et Docker Desktop en mode Linux :

```powershell
mvn -pl services/event-service package
.\travaux-pratiques\tp8\Verifier-Tp8.ps1
```

Le script lance Keycloak sur `localhost:28180` dans un projet Docker propre à l’exécution. Il génère un realm temporaire nommé `ticketflow` à partir des réglages OIDC existants, crée un volume indépendant et lance Event sur `localhost:28082` avec une base H2 en mémoire. Il arrête ces deux processus et retire le stockage du laboratoire après les vérifications.

- Salma et Youssef reçoivent `CUSTOMER`, Karim reçoit `ORGANIZER` et Amina reçoit `ADMIN`.
- `ticketflow-cli` utilise le flux par mot de passe uniquement dans ce realm de test. Le client `web-frontend` reprend les réglages du client Angular existant, dont le parcours standard et PKCE S256. Les mots de passe sont générés à chaque exécution. Les jetons et les mots de passe ne sont pas écrits dans les résultats.
- Le script lit la découverte OIDC et décode localement le payload des jetons. Il contrôle l’émetteur, l’audience `ticketflow-api`, les sujets distincts, le rôle métier et une durée de 300 secondes. Event vérifie les jetons reçus via ses règles Spring Security existantes et les clés publiques du Keycloak de test.
- L’option activée par la recette autorise `ORGANIZER` à créer un brouillon via le POST historique `/api/events`. La requête utilise le champ `name` attendu par ce service. L’option `ticketflow.security.tp8-organizer-create` est désactivée par défaut. Les routes administratives de TicketFlow conservent leurs règles.

### Vérification HTTP

Voir [le script PowerShell](Verifier-Tp8.ps1) pour les cinq commandes HTTP et les assertions. Les numéros correspondent à la partie D.

| Appel | Identité | Code observé |
|---|---|---:|
| 1. GET `/api/events` | Anonyme | 200 |
| 2. POST `/api/events` | Anonyme | 401 |
| 3. POST `/api/events` | Salma · CUSTOMER | 403 |
| 4. POST `/api/events` | Karim · ORGANIZER | 201 |
| 5. POST `/api/events` | Amina · ADMIN | 201 |

Les cinq codes observés correspondent au sujet. La découverte a renvoyé l’émetteur `http://localhost:28180/realms/ticketflow` et son endpoint JWKS. Quatre jetons ont été émis localement avec les rôles attendus, quatre sujets distincts et une durée vérifiée de 300 secondes. Maven a exécuté 17 tests Event sans échec. Le journal de la recette confirme la suppression du conteneur et du volume temporaires.

Les propriétés de base d’Event sont reprises dans un fichier temporaire. L’import du Config Server est absent de ce fichier pour que le laboratoire puisse démarrer indépendamment de TicketFlow.

## Bilan

1. **Pourquoi Event ne stocke-t-il pas les mots de passe ?** Keycloak authentifie l’utilisateur. Event valide la signature du jeton et ses claims à l’aide des clés publiques de l’émetteur.
2. **Quelle différence entre 401 et 403 ?** 401 indique une identité absente ou non valide. 403 indique que l’identité est reconnue et que la permission manque.
3. **Pourquoi tester les deux codes ?** Ils couvrent deux branches de décision et deux actions côté client, s’authentifier ou faire vérifier ses droits.
4. **Que se passe-t-il si Keycloak s’arrête ?** Event peut encore vérifier les jetons non expirés dont la clé publique est en cache. La connexion et le renouvellement demandent Keycloak. Si le service doit récupérer une clé, la vérification dépend à nouveau du serveur d’identité.
5. **Pourquoi une durée courte ?** Elle limite la période pendant laquelle un bearer dérobé peut être réutilisé lorsque le service le vérifie localement.
6. **Pourquoi le rôle CUSTOMER ne suffit-il pas pour Booking ?** Deux clients peuvent avoir le même rôle. Pour chaque réservation il faut aussi comparer le propriétaire avec le sujet `sub` du jeton vérifié.

## Partie F

[Pour aller plus loin](PARTIE-F.md)
