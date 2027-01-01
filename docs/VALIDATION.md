# Résultats de validation TicketFlow

## Déploiement Docker Compose et PostgreSQL

Dans le projet isolé `ticketflow-rendu`, les sept historiques Flyway sont présents sur PostgreSQL 16 et toutes les migrations relevées réussissent. Le rôle `booking` ne peut pas se connecter à la base `ticket`. Le projet conserve séparément le Keycloak et la base de données historique de l’installation Windows.

La recette initiale a passé sur l’événement nº 6 et la réservation nº 2. La recette finale reproduit le résultat sur l’événement nº 7 et la réservation nº 3. Le paiement simulé de 60 MAD émet un billet unique, invalidé avec le même code lors de l’annulation. Bob ne peut pas consulter ce billet. La synthèse affiche deux places disponibles, 60 MAD bruts, 60 MAD remboursés et un net de 0 MAD. Le test accepte HTTP 202 au rapprochement puis attend le blocage durable.

Les 23 migrations Flyway ont réussi dans les sept bases métier. `Compose-Demo.ps1 -Action Backup` a produit huit sauvegardes, Keycloak compris. Les huit ont été restaurées avec `pg_restore --exit-on-error` dans un autre conteneur PostgreSQL 16, sans accès réseau et avec les sauvegardes montées en lecture seule.

## Recette Compose finale

| Vérification | Résultat observé |
|---|---|
| PostgreSQL, paiement, billets et remboursement dans Brave | Réussie sur la réservation nº 3. |
| Rôles, profil et audit dans Brave | Réussie. L’organisateur gère et archive son événement nº 9 et reçoit HTTP 404 pour modifier, publier ou consulter la synthèse de l’événement nº 8, hors périmètre. L’affectation de gestionnaire, le diagnostic support et les opérations client sont refusés aux rôles non autorisés. Le support voit l’état de la réservation nº 4 sans données personnelles. L’édition du profil et la demande de fermeture sont isolées et idempotentes. Le journal associe le sujet vérifié et l’identifiant de réponse HTTP 201 à l’événement nº 9. |
| SMTP vers Mailpit | Réussie. Une confirmation reçue pour la réservation nº 5 sur une adresse `example.test`, état `DELIVERED` et une tentative. Le rejeu du paiement ne livre pas un second e-mail. Aucun e-mail externe envoyé. |
| Telegram HTTPS local | Réussie. Un certificat local explicite vérifie l’authenticité de l’entrée HTTPS. Le mauvais secret reçoit HTTP 401. Le rejeu est ignoré. Alice consulte la réservation nº 6 et Bob reçoit « Réservation introuvable dans votre compte. ». |
| Effacement du contexte assistant | Réussi. La Gateway répond HTTP 204 à l’effacement, puis le suivi avec l’ancienne référence demande la recherche de départ. |
| Connecteur Chat Completions | Deux tests Maven passent avec un serveur HTTP de test. Ils vérifient le modèle, l’utilisation d’une clé synthétique, le repli et le rejet d’un envoi de clé cloud à l’Ollama HTTP de Docker. Aucun appel authentifié chez un fournisseur externe. |

Les cinq scénarios Compose dans Brave ont passé en 2 min 30 s. Les suites Maven ont totalisé **66 tests réussis**. Au premier passage le test de détail organisateur attendait encore HTTP 403 pour un événement affecté. Après mise à jour de l’assertion, le réacteur repris depuis Event enchaîne les modules restants sans échec. Le build Angular et la vérification TypeScript des fichiers de recette ont réussi.

Le fournisseur IA cloud, la réception et la réponse via le bot Telegram public ainsi que le relais SMTP réel restent à vérifier avec la configuration décrite dans le [README](../README.md#fournisseurs-externes).

## Compléments de conformité

- **Assistant personnel.** Trois tests Brave passent sur le webhook local et les deux points d’entrée MCP. Alice retrouve la réservation nº 7, Bob est refusé et une demande d’annulation reste sans effet. Le jeton MCP public reçoit HTTP 401 sur le point d’entrée personnel, qui refuse les arguments d’identité et n’annonce que ses deux lectures.
- **Identité.** Avec `-MailTest -VerifyEmail`, un nouveau compte synthétique reçoit un lien Keycloak dans Mailpit. Brave ouvre le lien, affiche l’adresse vérifiée dans **Mon profil** et contrôle que le compte n’a pas d’accès administratif. La console du realm isolé a journalisé deux opérations sur les rôles avec acteur et heure. Les représentations JSON envoyées à l’API d’administration sont exclues de cette journalisation. [Guide Keycloak](https://www.keycloak.org/docs/26.4.7/server_admin/)
- **Localisation.** Le projet Angular extrait 225 libellés en XLIFF. Le build Angular et le contrôle des types de la recette réussissent.
- **Recette PostgreSQL finale.** Les 26 migrations s’appliquent dans sept bases métier et la restauration des huit sauvegardes, Keycloak compris, réussit dans un conteneur séparé hors réseau. Le parcours normal sur la réservation nº 8 et l’arrêt brutal de Ticket sur la réservation nº 9 donnent le même résultat. Le billet garde son code après invalidation, le remboursement unique est de 60 MAD et deux places redeviennent disponibles. Les consignes de l’événement restent visibles depuis **Mes réservations**.
- **Alertes après arrêt.** Pour la réservation nº 12, Notification était arrêté pendant une dépublication puis une republication, elle-même rejouée. Le redémarrage rejoue les deux changements dans l’application, sans doublon et sans modifier l’état confirmé de la réservation. Sur la réservation nº 11, Mailpit reçoit un seul e-mail de confirmation après rejeu du paiement.
- **Tests serveur.** `mvn.cmd -B -ntp test` termine avec 67 tests réussis. L’agent Mockito est déclaré dans le projet afin de permettre l’exécution sans attachement dynamique de test. Le test de la limitation distingue les quotas et vérifie leur remise à zéro. Les contrôles Support dans Brave vérifient le diagnostic et la disponibilité de dépendances.
- **Bilan navigateur.** Neuf scénarios sont passés dans le premier lancement de la recette finale. Le test clavier a révélé un chargement tardif du contenu et un retour à l’accueil à l’activation du lien « Aller au contenu ». Après correction du lien et recompilation Angular, le rejeu ciblé valide le focus et le maintien sur le catalogue à 390 px. Les dix scénarios ont ainsi été validés.

## FR-011 et FR-012 · Reprise après arrêt forcé · 31 décembre 2026

Le test isolé utilise deux copies indépendantes du même fichier H2 de recette. Avec Ticket Service sous H2 2.5.250, la requête d’émission confirme deux billets. Après l’arrêt forcé, aucun des deux ne reste sur disque. Avec H2 2.6.260, les deux billets survivent au premier arrêt. Le rejeu conserve les mêmes codes et les deux invalidations restent enregistrées après le deuxième arrêt. Le correctif H2 porte sur la perte d’écritures validées après la réouverture d’une base ayant subi un arrêt brutal. [Incident H2 #4446](https://github.com/h2database/h2database/issues/4446) · [Notes de version H2 2.6.260](https://github.com/h2database/h2database/releases/tag/version-2.6.260)

Les copies des sept bases H2 de recette s’ouvrent avec 2.6.260 en lecture seule. Les fichiers originaux ne sont pas ouverts par la nouvelle version pendant ce contrôle. Les billets déjà absents des anciens essais restent des données de recette perdues. La sauvegarde du dossier de données avant un premier lancement avec les nouveaux JAR est décrite dans le [guide Windows](DEMONSTRATION.md).

Le scénario intégral FR-012 dans Brave reproduit d’abord la perte avec H2 2.5.250. Il passe ensuite avec Ticket Service sous H2 2.6.260 sur une copie de cette base de recette. Alice retrouve les deux mêmes codes invalidés après le redémarrage, avec un remboursement simulé de **120 MAD** et **deux places disponibles** pour la réservation nº 4. Le rejeu conserve ces résultats. Le scénario vérifie aussi l’annulation d’une réservation temporaire et HTTP 404 pour Bob et catalogue-admin quand ils tentent d’annuler celle d’Alice. Les **64 tests Maven** réussissent avec H2 2.6.260, ainsi que la vérification TypeScript de la recette Playwright.

La pile de recette est arrêtée après les vérifications. Les JAR ont été reconstruits et les sept modules qui utilisent H2 embarquent `h2-2.6.260.jar`.

## Recette du rendu · 30 décembre 2026

- `mvn.cmd -B -ntp -o test` réussit sur l’ensemble du dépôt avec **64 tests, 0 échec, 0 erreur**. Les quatre services reconstruits pour la recette sont Gateway, Event, Booking et Assistant. `npm.cmd run build` et la vérification TypeScript des tests Playwright avec la résolution `bundler` réussissent.
- `Test-DemoReadiness.ps1 -Assistant -Notifications -KafkaProject ticketflow-suite-kafka` confirme **16 contrôles disponibles**, dont le catalogue via Gateway et MCP, et les deux topics Kafka.
- Brave vérifie le catalogue public, la fiche et le mobile. Sur 15 événements de recette, les filtres gardent 13 publications, excluent le brouillon et l’événement de Rabat. Ils affichent 12 résultats sur la première page puis un sur la seconde. La création administrative renvoie un identifiant de requête généré par la Gateway qui se retrouve dans le journal d’audit.
- Brave vérifie aussi l’administration, l’inscription Keycloak et FR‑023. La synthèse vérifie les compteurs avant réservation, après blocage et après paiement. Après annulation, elle affiche deux places disponibles, 60 MAD bruts, 60 MAD remboursés et 0 MAD net. Le gestionnaire reçoit un refus hors de son périmètre. Le rejeu renforcé sur l’événement nº 168 et la réservation nº 44 retrouve exactement le même billet, passé de `ACTIVE` à `INVALIDATED`.
- Pour FR‑015, la première question renvoie les événements nº 8, 7 et 6 (`RULES`). Le suivi conserve les critères et Ollama (`LLM`) ne renvoie que le nº 8 à 80 DH, affiché à 19:00 dans la carte et la fiche. Les variantes, la navigation et la déconnexion sont vérifiées. Les identifiants du fournisseur cloud sont absents.
- La reprise de l’outbox Kafka est également rejouée. Après l’arrêt du broker Docker isolé, la réservation nº 40 est confirmée avec paiement réussi. Après redémarrage, `BookingConfirmed` apparaît sur `ticketflow.booking.confirmed.v1`.
- La recette d’annulation sans paiement et le refus d’annuler pour Bob sont observés dans le scénario FR‑012. Après un arrêt volontairement brutal de Ticket Service sur la base H2 de recette, le remboursement et la restitution terminent, mais les deux billets de test émis avant l’arrêt ne figurent plus dans l’API. Ce contrôle a échoué de nouveau avec la synchronisation H2 explicite, puis avec les écritures synchrones. La copie en lecture seule confirme l’absence des lignes d’émission pour les réservations de test concernées. Les réglages expérimentaux ont été retirés. La recette d’arrêt brutal reste ouverte et distincte du parcours normal d’invalidation validé dans Brave. [Modes de persistance H2](https://h2database.github.io/html/advanced.html#durability_problems)

## FR-016 à FR-019 · Assistant personnel Telegram

Le 30 décembre 2026, `FR019 Telegram` réussit dans Brave sans fenêtre avec de vraies sessions Keycloak Alice et Bob. Le webhook a été appelé sur la Gateway locale avec des mises à jour de démo. Le code généré dans Angular relie Alice et ne fonctionne qu’une fois. Alice retrouve sa réservation nº 33, Bob reçoit la même réponse que pour une référence inexistante. Demander d’annuler laisse la réservation temporaire. La révocation rend les lectures privées indisponibles pour cet identifiant de chat.

Le mauvais secret reçoit HTTP 401, un corps de plus de 16 Kio reçoit HTTP 413 et un message de 300 caractères affiche la limite attendue. Le rejeu et l’update ancien reçoivent un accusé vide. L’API privée Booking refuse le jeton du client seul. Les trois tests `TelegramStoreTest` réussissent et couvrent le code expiré, le changement de code, la consommation concurrente et la révocation. Le script PowerShell appelle aussi avec succès la commande publique `/evenements` en démo. Aucun bot ni webhook HTTPS réel n’a été activé. [Procédure de recette](TELEGRAM.md)

## FR-015 · Heure du catalogue et formulations

L’atelier nº 8 conserve l’instant `2027-01-03T18:00:00Z`. L’API catalogue renvoie désormais `2027-01-03T19:00` dans `startsAtLocal`, calculée en `Africa/Casablanca`. La conversion Windows a été relevée à 18:00 pour le même instant. Le filtre serveur après 18 h ne renvoie que le nº 8 à 80 DH. La carte et les fiches utilisent le champ local, sans conversion par la machine du visiteur.

Les 17 tests Maven du catalogue et le build Angular passent. Aucun identifiant cloud n’était disponible dans la configuration locale. L’essai de l’adaptateur utilise l’API Chat Completions d’Ollama, en boucle locale.

Les deux scénarios Brave sont passés. Les deux questions de référence ont utilisé Ollama. La première retourne les ateliers nº 6, 7 et 8. La seconde conserve les critères et ne retourne que le nº 8. La carte, la fiche de l’assistant et la fiche publique ont affiché 19:00. Les variantes « Montre-moi les ateliers à Casa ce weekend, sous les 100 dirhams » et « Dans ces résultats, lesquels débutent après 18h30 ? » ont renvoyé respectivement les trois mêmes ateliers puis le nº 8.

## FR-015 · Filtres combinés et suivi

Recette exécutée dans Brave sans fenêtre, sur la base dédiée `.local-data/fr015-filters-lab`, avec le modèle local Ollama `qwen3-vl:2b-instruct`. La migration V6 a ajouté la ville sans la déduire du lieu. Le catalogue applique les filtres avant de limiter les résultats, en heure du Maroc.

| Contrôle exécuté | Résultat observé |
|---|---|
| « Je cherche un atelier à Casablanca ce week-end, à moins de 100 DH » | Week-end des 2 et 3 janvier 2027. Trois publications vérifiées, le nº 6 à 16 h pour 60 DH, le nº 7 à 18 h pour 70 DH et le nº 8 à 19 h pour 80 DH. L’API a indiqué `interpretation: LLM`. |
| « Et parmi ceux-là, lesquels commencent après 18 h ? » | Seul le nº 8 est resté. Les critères Atelier, Casablanca, 2–3 janvier et prix de départ inférieur à 100 DH ont été conservés. 18 h exactement a été exclu. L’API a indiqué `interpretation: LLM`. |
| Critères discriminants et publication | Les événements créés à Rabat, le lundi, dans la catégorie Concert, au prix exact de 100 DH ou laissés en brouillon ont été écartés. La fiche du brouillon a renvoyé HTTP 404. |
| Critères invérifiables | La ville absente a été signalée avec des résultats à Casablanca et sans résultat confirmé à Marrakech. Un budget en USD a demandé de préciser le critère. Un suivi après rechargement a demandé de reformuler la recherche de départ. |
| Mode sans modèle | Un processus Assistant séparé, sans endpoint LLM mais raccordé au même MCP, a renvoyé les mêmes trois résultats puis un, sous `interpretation: RULES`. |
| Non-régression et build | Deux scénarios Brave réussis, dont la fiche publique, le contrôle d’accès MCP, l’absence de résultat, la panne du lien catalogue et le rétablissement. 18 tests Maven, build Angular et vérification TypeScript réussis. |

Au premier passage, le test du suivi attendait `18:00` alors que l’API sérialise `18:00:00`. L’affichage conserve l’heure et les minutes. La recette finale vérifie le format réel, les critères et les identifiants retournés. Le fournisseur cloud et les formulations hors des critères reconnus restent à qualifier.

## FR-015 · Assistant public

La pile de recette utilise les bases H2 de `.local-data/fr015-lab` et le realm Keycloak local. La procédure de démarrage, de panne et de reprise figure dans [ASSISTANT-PUBLIC.md](ASSISTANT-PUBLIC.md).

- Les quatre modules Gateway, Event, Assistant et MCP compilent. Les suites existantes Gateway et Event totalisent **18 tests Maven réussis**.
- Le build Angular et le contrôle TypeScript du scénario Playwright sont réussis. Un premier appel à Assistant a renvoyé HTTP 200 et trois publications de démo via MCP.
- La recette finale dans Brave sans connexion a réussi. « Je cherche… » a ramené la publication nº 65 et sa fiche à 60 MAD. Le brouillon nº 66 est resté absent de la liste et sa fiche a reçu HTTP 404. La fiche transmise ne contenait ni la description de recette, ni les champs internes du catalogue. Sur le chemin de recherche, une écriture authentifiée a reçu HTTP 404.
- Une recherche inconnue a reçu HTTP 200 avec une liste vide et le message attendu. Le serveur MCP a refusé l’accès anonyme (HTTP 401) et l’origine navigateur (HTTP 403). Avec l’identité de service, la liste contenait exactement les deux outils publics et l’argument hors schéma a été refusé.
- L’arrêt forcé d’Event Service a bien provoqué HTTP 503 et le message d’indisponibilité dans Brave. Cette méthode a aussi fait disparaître une fixture fraîchement créée dans la seule base de recette. La vérification de reprise utilise donc un relais HTTP qui coupe l’accès au catalogue sans arrêter sa base.
- Avec le relais coupé, Brave a affiché le message d’indisponibilité (HTTP 503) tandis qu’Event Service répondait encore à son contrôle de santé. Une fois le marqueur retiré, la recherche a renvoyé HTTP 200 et le même événement nº 65 était de nouveau visible.

## FR-014 · Confirmation et notifications

Recette réalisée le 29 décembre 2026 avec Docker Desktop, Kafka 4.0.0, Brave sans fenêtre, le realm Keycloak local et les bases H2 dédiées dans `.local-data/fr014-lab`. Les commandes Windows, dont celles de démarrage et d’arrêt, figurent dans [KAFKA-BOOKING.md](KAFKA-BOOKING.md).

| Contrôle exécuté | Résultat observé |
|---|---|
| Maven Booking, Gateway et Notification | Construction réussie. 19 tests Booking et 1 test Gateway réussis. Notification a été vérifié via la recette Brave et le topic de rejet. |
| Build Angular et vérification TypeScript Playwright | Réussis. |
| Brave et panne réelle du broker Docker | Réservation nº 2 confirmée avec un paiement simulé réussi pendant l’arrêt du conteneur. Après relance, `BookingConfirmed` version 1 observé sur le topic avec la clé `2` et l’identifiant `6439b1f2-479b-43cd-85e8-8765a18b2446`. |
| Brave et rejeu du même message Kafka | Réservation nº 33, préférence activée. Le service a journalisé le doublon `8b02461a-f4f6-4f9b-bf39-c84fd15a517d` et l’API a conservé une seule ligne `SIMULATED` avec une tentative. |
| Brave et désactivation de la préférence | Réservation nº 34, `SKIPPED` avec zéro tentative. |
| Brave et panne du canal démo | Réservation nº 35, `FAILED` après trois tentatives. Booking est resté `CONFIRMED` et Payment `SUCCEEDED`. L’historique affichait l’échec. Bob ne pouvait lire aucune des trois entrées d’Alice. L’accès sans jeton a reçu HTTP 401 et l’URL interne directe a refusé le jeton d’Alice avec HTTP 401. |
| Enveloppe Kafka invalide | Message de recette `{}` lu sur `ticketflow.booking.confirmed.v1.DLT`. |

Le premier lecteur Kafka de la recette de reprise expirait avant de trouver le message. Une lecture directe a confirmé sa présence et la recette Brave est passée après correction du délai. Les tests ont utilisé le canal simulé. L’envoi réel, la reprise complète du service Notification après arrêt et sa migration PostgreSQL restent à qualifier.

Le 30 décembre, les deux scénarios Brave `FR014-programmation` et `FR014-notifications` ont réussi avec le broker Docker isolé `ticketflow-suite-kafka`. Pour la réservation nº 3, un seul rappel est apparu dans TicketFlow. Le retrait a produit un e-mail simulé et la republication pendant la panne une seule alerte `FAILED` après trois tentatives. Pour la réservation nº 4, le rejeu du même message Kafka a laissé une confirmation unique. La préférence désactivée a donné `SKIPPED` sans tentative pour le nº 5. La panne du canal a laissé le paiement réussi et la réservation nº 6 confirmée après trois tentatives en échec. L’historique est resté isolé entre Alice et Bob. Le premier rejeu a nécessité d’augmenter le délai du lecteur Kafka. Le build Maven ciblé a exécuté 17 tests Event et 19 tests Booking sans échec. Le build Angular a réussi.

## Synthèse par événement FR-023 — 11 décembre 2026

- Les suites d’Event, Booking et Payment totalisent **44 tests Maven réussis**. Elles vérifient le périmètre appliqué avant pagination, les réservations regroupées par statut, l’agrégation du registre de paiements et le refus en cas de source indisponible. Le build Angular et la vérification TypeScript passent.
- La recette **Brave** est réussie sur la pile locale. L’événement de test 355 possède deux places Standard à 60 MAD. Sa synthèse initiale indique deux places disponibles, aucune réservation et des ventes à zéro. Après la réservation d’une place, elle indique une place disponible et une bloquée. Après le paiement réussi, elle indique une place disponible, une confirmée et 60 MAD nets. Après l’annulation de la réservation 481, elle indique deux places disponibles, une réservation annulée, 60 MAD de ventes brutes, 60 MAD remboursés et 0 MAD net. La synthèse affiche son heure de calcul.
- Le gestionnaire de recette voit uniquement son événement affecté. Un accès hors périmètre reçoit HTTP 404 via la Gateway et en accès direct à Event. Un client reçoit HTTP 403 sur la synthèse et le gestionnaire reçoit HTTP 403 s’il tente de changer une affectation. Le scénario contrôle que la réponse du gestionnaire contient les seuls champs d’agrégation et de contexte de l’événement.

## Inscription et annulation — 10 décembre 2026

- **56 tests Maven passent**, sans échec, erreur ou test ignoré. Les nouvelles vérifications couvrent le profil idempotent par sujet et la séparation des permissions, la course d’inventaire entre paiement et annulation, la reprise après réponses perdues, le refus au début de l’événement, les remboursements concurrents et le blocage d’une émission tardive.
- **18 tests ciblés passent sur PostgreSQL 16.16** dans quatre bases vierges séparées. Les suites `InventoryConcurrencyTests`, `CancellationServiceTests`, `PaymentApiTests` et `TicketApiTests` valident les migrations et les transitions d’Event, Booking, Payment et Ticket. Le conteneur jetable a été arrêté après validation. Customer a été vérifié sur H2.
- Le build Angular et la vérification TypeScript de la recette Edge passent. Les cinq bases locales ont été copiées avant les migrations.
- Le script Windows a appliqué les réglages sur le realm Keycloak existant. Le realm annonce l’inscription ouverte, les e-mails uniques, une longueur minimale de 12 caractères et la vérification d’e-mail désactivée. L’activation utilise le rôle métier CUSTOMER et conserve les autres comptes.
- L’import du JSON a réussi dans un conteneur Keycloak isolé. Avec le realm local existant, Edge a vérifié le lien d’inscription de Keycloak, le bouton Angular, le refus d’un mot de passe court et des doublons d’e-mail et de nom d’utilisateur, le retour PKCE, le même profil à la reconnexion et le refus d’accès administratif côté Gateway et Event.
- Le premier arrêt brutal de Ticket Service a fait disparaître les deux billets de la réservation de recette créée juste avant l’arrêt. Une reproduction sur deux fichiers H2 isolés a confirmé la perte d’une ligne validée avec la temporisation par défaut et sa conservation avec `WRITE_DELAY=0`. La pile Windows utilise désormais ce réglage pour les cinq bases sur disque. [Documentation H2](https://h2database.github.io/html/commands.html#set_write_delay)
- Les trois nouveaux scénarios Edge passent avec ce réglage. Alice annule une réservation temporaire de deux places. La disponibilité remonte de zéro à deux et un paiement ultérieur reçoit HTTP 409. Bob et catalogue-admin reçoivent HTTP 404, via la Gateway et en appel direct à Booking, lorsqu’ils essaient d’annuler la réservation d’Alice.
- Après un paiement de 120 MAD, Ticket Service est arrêté brutalement pendant la recette. L’interface affiche l’invalidation en cours et le stock reste à zéro. Après redémarrage, Alice retrouve les deux mêmes codes invalidés, le remboursement simulé de 120 MAD et les deux places disponibles. La répétition du PUT et l’actualisation conservent ces résultats. Après le début d’un événement, l’annulation d’une vente reçoit HTTP 409 et le billet reste actif.
- Les cinq scénarios de non-régression Edge passent aussi avec le réglage H2 final. Ils couvrent la vitrine et le mobile, la connexion et la reprise après arrêt d’Event et de Booking, l’administration, le paiement simulé et l’expiration réelle.

## Correction du refus de paiement — 9 décembre 2026

- Dans Edge, les nouvelles réservations d’Alice (170, deux places, 120 MAD) et de catalogue-admin (171, une place, 60 MAD) ont été créées avec de vrais jetons Keycloak. Les lectures de l’historique et de la disponibilité de la simulation répondaient HTTP 200. Le clic sur « Simuler un échec » déclenchait `POST /api/v1/payments/{id}/simulate`, qui répondait HTTP 403, corps vide. Le même résultat en accès direct sur 8084 situait la réponse dans Payment Service. Les deux jetons avaient CUSTOMER et l’audience attendue. Le profil `demo` était actif.
- Payment avait déjà obtenu de Booking une réservation payable appartenant au sujet du jeton. L’insertion échouait ensuite sur un `CHECK (... IN (...))`. Sous H2 2.4.240, la contrainte pouvait continuer à utiliser la connexion JDBC qui l’avait créée après sa fermeture. Le traitement interne de l’exception aboutissait à un HTTP 403, que le client affichait comme un refus de droits. [Correctif H2](https://github.com/h2database/h2database/pull/4311)
- Maven fixe H2 à 2.5.250, version qui inclut le correctif. Payment conserve le statut d’origine sur les dispatches d’erreur du conteneur. Un accès HTTP direct à `/error` reste interdit. Angular affiche un message de panne pour HTTP 500. Les routes, rôles, contrôles de propriété, jetons interservices et profils de simulation sont inchangés. [Notes H2 2.5.250](https://github.com/h2database/h2database/releases/tag/version-2.5.250)
- Les cinq bases H2 ont été copiées après arrêt de la pile. Des copies ont été ouvertes en lecture avec H2 2.5.250 avant de relancer les services sur les bases habituelles. Les scripts de schéma existants restent valides. Après redémarrage, la Gateway renvoie toujours les réservations 168 et 169 à leurs propriétaires, au statut `EXPIRED` et aux montants de 120 et 60 MAD.
- `mvn.cmd -B -ntp verify` passe avec **48 tests, 0 échec et 0 erreur**. PaymentPersistenceTests reproduit l’erreur avec H2 2.4.240 et passe avec H2 2.5.250. Il applique le SQL de migration dans une connexion, la ferme et vérifie les paiements ainsi que le maintien des contraintes depuis une autre connexion. Les tests HTTP de Payment couvrent le statut 500 et le refus de la simulation en profil production, même avec `demo` actif. Le build Angular et la vérification TypeScript passent.
- Le lanceur Windows force désormais la recréation des JAR lors du build. Sans cette option, Maven pouvait réutiliser un JAR exécutable avec l’ancienne dépendance lorsque les fichiers Java du service étaient inchangés.
- Dans Edge, Alice a créé une nouvelle réservation à 120 MAD, testé le refus et l’annulation sans confirmation, puis confirmé deux places sur une réussite. Ticket Service a repris l’émission après redémarrage. Les deux codes et la tentative de paiement réussie sont restés uniques après actualisation et rejeu. Bob n’a pu ni payer ni consulter ces opérations et billets. Catalogue-admin a confirmé sa propre réservation à 60 MAD avec un billet et s’est vu refuser la lecture de ceux d’Alice.
- Une nouvelle réservation a réellement expiré dans Edge. La page a affiché « Réservation expirée », le POST a répondu HTTP 410 avec le détail métier et aucun billet n’a été émis.
- **Cinq scénarios Edge validés** sur la pile locale. Administration, paiement et expiration passent au premier lancement. Les deux scénarios catalogue et connexion ont été relancés après remplacement de la sélection du premier événement, qui était passé, par une donnée de test à date future. La reprise après arrêt réel d’Event et redémarrage de Booking passe également.

## Paiement simulé, confirmation et billets — 8–9 décembre 2026

- `mvn.cmd -B -ntp verify` passe sur les huit modules exécutables avec **45 tests, 0 échec, 0 erreur, 0 ignoré**. Les nouvelles suites couvrent la confirmation concurrente de l’inventaire, la reprise de Booking après une réponse distante incertaine, la simulation et ses profils, et l’émission concurrente des billets.
- **12 tests ciblés passent sur PostgreSQL 16.16**, avec une base vierge par service. Les suites InventoryConcurrencyTests, CheckoutServiceTests, PaymentApiTests et TicketApiTests appliquent les migrations et vérifient les verrous, les contraintes d’unicité et la reprise. Le conteneur jetable a été arrêté après les tests.
- Le build Angular de production et la vérification TypeScript de la recette Edge passent. Les scripts PowerShell sont analysés par le parseur Windows.
- Les bases H2 existantes d’Event et de Booking ont été copiées avant la migration V3. Payment et Ticket possèdent leur propre base et appliquent leur migration V1.
- Les **cinq scénarios Microsoft Edge sont validés** sur la pile H2 persistante et le vrai formulaire Keycloak. Les trois scénarios existants passent lors du premier lancement. Les deux nouveaux passent après relance ciblée suite à la correction du sélecteur de réservation et du contrôle d’arrêt Windows.
- Alice vérifie le montant de 25 MAD pour deux places, puis un refus et une annulation sans confirmation ni billet. Lors de la réussite, Booking confirme alors que Ticket Service est arrêté. Le rejeu garde le même identifiant. Après redémarrage de Ticket Service, deux codes distincts apparaissent et restent identiques après actualisation. La disponibilité publique reste à zéro.
- Bob voit une réservation introuvable et une liste de billets vide dans Angular. Les API, via la Gateway et en accès direct, refusent sa tentative sur la réservation d’Alice et la lecture de sa tentative et de ses billets. Le scénario d’expiration réel confirme HTTP 410 et l’absence de billets.

Le [contrat de paiement et des billets](PAIEMENT-BILLETS.md) décrit les règles et la recette manuelle.

## Réservations temporaires et inventaire

- Le build Angular de production et la vérification TypeScript des scénarios Edge passent.
- Maven verify passe sur les six modules exécutables avec **36 tests, 0 échec et 0 erreur** sur H2. Flyway applique les deux migrations par service.
- **22 tests ciblés passent aussi sur PostgreSQL 16.16**, dans deux bases vierges distinctes. Ils couvrent le catalogue, les allocations concurrentes, le rapprochement Feign et les contrôles Booking. Le conteneur de test a été arrêté après la recette.
- InventoryConcurrencyTests oppose deux demandes à une seule place, rejoue les décisions, teste la restitution à l’échéance et vérifie qu’une seule nouvelle demande peut prendre la place restituée. Les tests couvrent le prix figé, la limite par commande, la date de début, la dépublication et la fermeture pendant un blocage.
- BookingSecurityTests couvre les JWT signés, l’isolation des sujets, les références historiques, la clé rejouée ou réutilisée avec un autre corps, la demande incertaine et le refus HTTP 410 après expiration.
- BookingResilienceTests exerce OpenFeign et Resilience4j avec un serveur HTTP de test. Après une réponse 503 simulée après enregistrement distant, la reprise utilise le même identifiant et conserve une seule réservation.
- EventApiTests vérifie la reprise d’une structure historique H2, le catalogue publié, les refus directs et le secret de service de l’API interne. Les bases locales Event et Booking ont été copiées avant leur migration.
- Les **3 scénarios Edge passent en 2,7 minutes** sur la pile locale migrée. Le test couvre notamment le prix enregistré, l’événement complet après la prise de la dernière place, le rejeu avec la même référence, l’isolation Alice/Bob et le maintien d’une réservation après dépublication.
- Le test de panne arrête Event Service et reçoit HTTP 202. La demande est toujours en attente après le redémarrage de Booking. Après le redémarrage d’Event, elle est résolue automatiquement et son rejeu renvoie la même référence. Les trois événements historiques de démonstration gardent leurs identifiants.

Cette recette antérieure vérifiait les migrations d’origine, le stock temporaire et sa reprise. Les résultats relatifs au paiement et au transfert vers les places vendues figurent à la section précédente.

Le [contrat d’inventaire et de réservation](RESERVATIONS-TEMPORAIRES.md) précise les règles et la séparation des deux transactions.

## Administration du catalogue

- Le build Angular de production réussit. La vérification TypeScript des scénarios Playwright et de leur configuration réussit également.
- Maven verify réussit sur les six services avec **32 tests, 0 échec et 0 erreur**. Les huit tests du module Event Service repassent après le dernier ajustement de validation de la capacité.
- Les tests Event Service vérifient le cycle brouillon, publication et dépublication, le filtrage avant pagination, la validation du tarif et de la capacité, et le refus des opérations administratives sans rôle ADMIN.
- Lors du redémarrage sur la base H2 existante, les trois événements historiques restent publics avec leurs identifiants et leurs noms d’origine.
- Les **trois scénarios Microsoft Edge passent** sur la pile locale. Le nouveau scénario d’administration se termine en 20,1 secondes. La liste administrative a été vérifiée sur bureau et à 390 px.
- Catalogue-admin crée un brouillon, modifie le lieu, publie l’événement, puis le dépublie depuis Angular. Alice ouvre la fiche publiée et reçoit un HTTP 201 après confirmation de la réservation.
- Alice et Bob voient le refus d’accès à l’administration. Leurs vrais jetons Keycloak reçoivent un HTTP 403 sur les six opérations administratives, via la Gateway et directement sur Event Service.
- Après dépublication, l’événement disparaît de la recherche et la fiche publique est introuvable. Une nouvelle réservation reçoit un HTTP 404 via la Gateway et directement sur Booking Service. L’ancienne réservation reste visible pour Alice avec la même référence et le même nom.
- Les scénarios de catalogue public, PKCE, isolation des réservations et panne réelle d’Event Service repassent. Le prévol CORS de la Gateway autorise PUT depuis Angular (HTTP 200).

Le test navigateur laisse un brouillon dépublié et sa réservation de démonstration dans la base locale.

## Historique · Validation initiale du parcours de réservation

Les résultats et limites ci-dessous décrivent la version initiale issue des premiers TP. La conformité de la branche du rendu figure dans les sections précédentes.

## Build Angular

**Réussi** : npm run build, Angular 21.2.27 avec Node 20.19.6.

Build de production final : environ 351 ko bruts, 92 ko de transfert estimé pour les fichiers initiaux. Les polices sont fournies dans les dépendances locales ; le build et l’affichage ne dépendent pas de Google Fonts.

## Backend Maven

**28 tests réussis, 0 échec, 0 erreur, 0 ignoré**, sur les six modules exécutables.

Les contrôles ont été exécutés avec mvn verify puis des reprises ciblées (-rf) après correction des échecs de configuration. Les rapports Surefire finaux de chaque module sont tous verts. La commande complète est documentée pour reproduction ; aucun test n’a été désactivé pour obtenir ce résultat.

| Suite | Tests |
|---|---:|
| BookingSecurityTests | 10 |
| BookingResilienceTests | 1 |
| BookingServiceApplicationTests | 1 |
| EventApiTests | 3 |
| EventServiceApplicationTests | 1 |
| CustomerControllerTest | 5 |
| CustomerServiceApplicationTests | 1 |
| ZCustomerServiceTest | 3 |
| GatewayApplicationTests | 1 |
| DiscoveryServerApplicationTests | 1 |
| ConfigServerApplicationTests | 1 |
| **Total** | **28** |

BookingSecurityTests passe les requêtes dans la vraie chaîne Spring Security, avec JWT signés RSA et une JWKS HTTP locale. Le client Event est contrôlé dans cette suite. BookingResilienceTests utilise les vrais OpenFeign, Resilience4j et une dépendance HTTP contrôlée, et vérifie aussi qu’un circuit ouvert empêche l’appel sans créer de ligne.

## Parcours réel dans Edge

**2 scénarios réussis en 44,5 secondes**, avec la pile Java complète, Keycloak Docker et les données persistantes. Les comptes ont été connectés via le véritable formulaire Keycloak ; aucune connexion simulée ni password grant.

1. Accueil, catalogue public, recherche sans résultat, retour au catalogue, fiche publique, affichage mobile à 390 px sans débordement horizontal, événement inexistant et message français. Aucune erreur JavaScript relevée dans ce scénario.
2. Connexion Alice avec Authorization Code et PKCE S256 vérifiés dans l’URL d’autorisation ; retour à la fiche initialement demandée ; ouverture et annulation de la confirmation ; confirmation explicite et création HTTP 201 ; affichage dans Mes réservations ; déconnexion ; connexion Bob dans un contexte séparé ; isolation et contrôles directs d’API ; panne réelle d’Event Service ; redémarrage sans doublon ; déconnexion Bob.

Rapport local : frontend/playwright-report/index.html.

## Sécurité et scénarios métier

| Contrôle | Résultat exécuté |
|---|---|
| Catalogue et détail sans connexion | HTTP 200 dans les tests serveur et le navigateur |
| Réservation anonyme, Gateway et service direct | HTTP 401, aucune création |
| JWT malformé, signature différente, issuer ou audience incorrects, jeton expiré, sub absent | HTTP 401 dans les tests avec vrais JWT signés |
| Jeton valide sans rôle CUSTOMER | HTTP 403 |
| Identifiant de propriétaire injecté dans le JSON | Ignoré ; propriétaire réellement enregistré = sub vérifié |
| Réservation d’un événement existant | HTTP 201 réel, référence visible dans l’espace Alice |
| Événement absent | HTTP 404, aucune nouvelle ligne ; vérifié directement et via Gateway |
| Event Service indisponible | HTTP 503, aucune nouvelle réservation |
| Arrêt réel du processus Event Service | HTTP 503, nombre de réservations inchangé ; service restauré automatiquement |
| Anciennes lignes sans propriétaire | Non attribuées et invisibles, y compris par identifiant |
| Alice et Bob | Listes séparées et lecture de la réservation de l’autre refusée par HTTP 404 |
| ownerSubject dans la query string | Ne modifie pas l’utilisateur courant |
| Accès direct à Booking Service | Mêmes contrôles d’identité et de propriété |
| Création d’événement par Bob | HTTP 403 directement sur Event Service |
| API d’administration clients | HTTP 401 anonyme, HTTP 403 client, CRUD ADMIN testé |
| Redémarrage Event Service avec bootstrap DÉMO | Trois événements conservés, aucun doublon |
| Scripts PowerShell | Aucune erreur de syntaxe ; démarrage complet et scénario de panne exécutés |
| Git | Branche projet-ticketflow-ui issue du TP5 ; aucun reset, push ou merge vers main |

La configuration du realm a été corrigée pendant l’intégration pour affecter le scope Keycloak basic au client public : il fournit notamment le claim sub obligatoire. Le JSON versionné et le realm local actif incluent ce scope.

## Limites des contrôles

- Aucun scénario requis n’est resté bloqué par un service inaccessible à la fin des vérifications.
- Tests locaux de démonstration : ce n’est ni un audit de sécurité de production, ni un test de charge ou d’inventaire concurrent.
- Le CRUD administratif Event/Customer est contrôlé par les tests serveur ; aucune console Angular d’administration n’est livrée.
- La procédure d’export de l’état effectif Keycloak est documentée ; elle n’a pas été exécutée. Le JSON d’import local est fourni.
- Le script Stop-Demo a été vérifié syntaxiquement ; l’arrêt complet de la pile n’a pas été exécuté en fin de travail afin de laisser l’application accessible.
- Le dépôt externe ticketflow-config n’a pas été modifié ou publié. Le profil natif local reste servi par Config Server.
- Les tests navigateur créent de vraies réservations DÉMO qui restent dans la base locale. Les captures, traces, rapports et données sont ignorés par Git.
- Paiement, billets, inventaire atomique, Kafka, chatbot, Telegram et les TP6/TP7 ne sont pas inclus. Le détail est dans [DEMONSTRATION.md](DEMONSTRATION.md).
