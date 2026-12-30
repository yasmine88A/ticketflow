# Matrice de conformité TicketFlow

Audit de la branche `feature/suite-ticketflow` issue de `projet-ticketflow-ui`. Le cahier des charges fixe la cible. Les statuts reposent sur les contrôles serveur, les tests et les contrats identifiés. Les résultats exécutés figurent dans [VALIDATION.md](VALIDATION.md). Les noms de fichiers Java sont relatifs aux modules indiqués.

| Exigence | Statut | Code et preuves | Reste à livrer ou à valider |
|---|---|---|---|
| FR-001 Catalogue public | Partielle | EventController, EventService et EventRepository filtrent et paginent les publications. EventApiTests contrôle les deux routes. | Synthèse de disponibilité et prix par catégorie pour tous les événements renseignés. |
| FR-002 Filtres | Partielle | La recherche avancée de l’assistant combine catégorie, ville, période, prix de départ et horaire avant de limiter les résultats. Le catalogue Angular conserve sa recherche par nom. | Exposer les filtres dans le catalogue Angular et qualifier les volumes cibles. |
| FR-003 Fiche | Partielle | EventResponse, event.component.ts et tests d’accès aux brouillons. | Organisateur public, horaires complets, modalités et règles de publication des enrichissements. |
| FR-004 Gestion catalogue | Partielle | AdminEventController, ApiSecurity, UI admin et EventApiTests. | Affectations organisateur, archivage, règles de modification avec ventes confirmées, traçabilité complète. |
| FR-005 Comptes et profil | Partielle | Inscription OIDC/PKCE, rôle métier CUSTOMER par défaut, profil idempotent par sujet vérifié dans MyProfileController et espace client. Le CRUD historique reste réservé à l’administration. | Édition des champs métier, fermeture de compte, conservation, et vérification d’e-mail avec un service d’envoi. |
| FR-006 Autorisations | Partielle | JWT vérifiés par Gateway et services. BookingSecurityTests couvre les rôles et propriétaires. Event limite la lecture des synthèses aux événements affectés au gestionnaire. | Écritures de l’organisateur selon son périmètre, support par permission, administration plateforme séparée. |
| FR-007 Réserver | Réalisée | BookingService et InventoryService appliquent quantité, limite, date, disponibilité, prix figé et rejeu par sujet. BookingSecurityTests et InventoryConcurrencyTests. | Inclure le flux dans la recette de déploiement finale. |
| FR-008 Inventaire | Réalisée | InventoryService alloue et confirme sous le même verrou. InventoryConcurrencyTests vérifie les dernières places, le rejeu, l’expiration et le maintien des places vendues après échéance. | Recette du déploiement cible avec les nouvelles migrations. |
| FR-009 Paiement | Partielle | PaymentSimulator, PaymentService, migration propre et PaymentApiTests. Échec et annulation d’une tentative sans confirmation. Appel Payment–Booking authentifié et idempotent, rapproché par identifiant. | Adaptateur de prestataire et validation de ses callbacks si un prestataire est retenu. |
| FR-010 Confirmation | Réalisée | CheckoutService s’appuie sur la décision durable d’InventoryService. CheckoutServiceTests et InventoryConcurrencyTests vérifient référence stable, ambiguïté, concurrence et expiration. | Recette du déploiement cible. |
| FR-011 Billets | Réalisée pour l’espace client | TicketService émet un code UUID v4 par place confirmée et expose le statut au propriétaire. TicketApiTests vérifie l’unicité et l’isolation. | Cadre de contrôle opérationnel si un acteur distinct doit vérifier un billet. |
| FR-012 Annulation/remboursement | Réalisée en démonstration | CancellationService conserve les étapes. Event arbitre le délai et la restitution. Ticket invalide les codes et Payment enregistre le remboursement intégral simulé. Tests de propriété, de concurrence et de reprise. | Faire valider la politique de démonstration avant d’activer un mode réel. |
| FR-013 Espace client | Partielle | Mes réservations, Paiement et Mes billets affichent états, dates et lieu. Les API filtrent le sujet, y compris sur accès direct. Suites Booking, Payment, Ticket et Edge Alice/Bob. | Consignes spécifiques à l’événement et recette d’accessibilité étendue. |
| FR-014 Notifications | Validée en démo, partielle en exploitation | Outbox `BookingConfirmed`, déduplication, rappel à J-1, alertes de changement de date/lieu/publication et préférences par type et canal. Brave contrôle le rappel unique, le canal choisi et trois tentatives en cas de panne simulée. Voir [la recette Kafka](KAFKA-BOOKING.md). | Canal e-mail réel non testé, suivi des échecs et reprise d’exploitation. Les changements observés par interrogation peuvent manquer une modification annulée entre deux passages. |
| FR-015 Assistant public | Partielle | Dans Brave, la recherche combinée et son suivi utilisent Ollama local. Le catalogue calcule l’heure locale de Casablanca pour le filtre, la carte et les fiches. Voir [la recette FR-015](ASSISTANT-PUBLIC.md). | Qualifier le fournisseur cloud cible et élargir la recette à davantage de formulations. |
| FR-016 Assistant personnel | Manquante | La lecture personnelle REST est protégée. Aucun appel depuis Telegram. | Liaison vérifiée, scopes et filtrage du propriétaire à chaque lecture. |
| FR-017 Liaison Telegram | Manquante | Aucun code de liaison. | Usage unique, TTL, liaison et révocation côté serveur. |
| FR-018 Garde-fous agent | Partielle | L’assistant confronte la proposition du modèle aux critères reconnus avant d’appeler les deux outils publics en lecture seule. Les arguments sont bornés et le résultat est projeté. | Qualifier les comportements sur un corpus plus large et sur le fournisseur cible. |
| FR-019 Webhooks Telegram | Manquante | Aucune route publique de webhook. | Secret, anti-rejeu, déduplication, taille bornée et repli. |
| FR-020 Audit | Partielle | AdminEventController journalise action, sujet et événement. | Corrélation et horodatage cohérents, couverture des autres opérations, conservation contrôlée. |
| FR-021 Santé/support | Partielle | Actuator et scripts de santé, logs de démarrage et test de panne. | Dispositif d’exploitation avec dépendances, métriques et permissions support. |
| FR-022 Accessibilité/langue | Partielle | Angular français, mise en page responsive, liens et formulaires accessibles au clavier. Scénarios mobile Edge. | Localisation structurée, recette clavier/lecteur d’écran et critères d’accessibilité. |
| FR-023 Rapports | Réalisée pour la synthèse par événement | Angular et `GET /api/v1/admin/events/{id}/summary`. Event calcule la capacité et impose le périmètre, Booking compte les statuts, Payment totalise ses écritures. Réponse horodatée et agrégée. | Qualification sur les volumes et l’infrastructure cibles. |
| FR-024 Mémoire | Partielle | L’assistant public conserve en mémoire les filtres de la recherche précédente pendant 15 minutes d’inactivité. Le rechargement démarre une nouvelle recherche. | Qualifier l’effacement explicite du contexte côté serveur et la politique du déploiement cible. |

## Parcours et acteurs

| Parcours ou acteur | Statut et preuve | Critère de clôture |
|---|---|---|
| Visiteur et découverte | Partielle. EventController et catalogue Angular publics. L’assistant combine les filtres, affine une recherche existante et ouvre les fiches publiques via MCP. | Métadonnées et disponibilité complète, filtres dans le catalogue Angular et couverture de formulations plus larges. |
| Client et compte | Partielle. Inscription et authentification PKCE avec création et lecture du profil par sujet vérifié. Recette Edge et tests JWT. | Modification des champs autorisés, fermeture et conservation. |
| Client et réservation | Partielle. Réservation, paiement, billets, annulation et remboursement simulé sont disponibles dans Angular. | Consignes spécifiques et règles définitives pour le mode réel. |
| Organisateur/gestionnaire | Partielle. Le rôle EVENT_MANAGER permet de lister les événements affectés et de lire leur synthèse. L’administrateur configure l’affectation. | Droits d’écriture par périmètre pour les opérations de gestion du catalogue. |
| Support | Manquante. Actuator n’est pas un rôle métier. | Permissions minimales, diagnostic ciblé, accès personnel exceptionnel justifié et audité. |
| Administrateur plateforme | Partielle. Compte catalogue-admin et CRUD Customer protégé. | Gestion des rôles et référentiels, séparation du compte issu du realm master. |
| Paiement, billet, notification et suivi | Parcours démo validés. Payment et Ticket isolés, reprises persistantes et consultation par propriétaire. Confirmation Kafka, rappels, changements importants et historique par préférence. | Valider un canal externe et sa supervision. |
| Utilisateur Telegram | Manquante. Aucun webhook ni lien de compte. | Parcours public et lien vérifié pour les demandes personnelles. |
| Fournisseurs | Partielle. Adaptateur Chat Completions configurable pour l’assistant. | Fournisseur cloud retenu, adaptateurs Telegram, paiement et e-mail. |

## Architecture et livrables

| Domaine | Statut et preuves | Critère de clôture |
|---|---|---|
| Angular, Gateway, Eureka, Config | Partielle. Modules, BusinessRoutes, Config Server natif/local et JPAs des domaines. | Déploiement cohérent, séparation des accès internes, limites de débit et corrélation. |
| OpenFeign et résilience | Partielle. Échanges de Booking vers Event, Ticket et Payment, et de Payment vers Booking, avec délais bornés, circuit et reprise persistante. | Qualification d’exploitation et couverture des échanges futurs. |
| Données par domaine | Partielle. Bases H2 séparées et migrations Flyway pour Customer, Event, Booking, Payment, Ticket et Notification. Docker Compose Keycloak. | Recette PostgreSQL de l’ensemble et restauration des sauvegardes. |
| Contrats API | Partielle. DTO, OpenAPI JSON, erreurs HTTP, catalogue paginé, annulation idempotente et lecture privée du profil, des paiements et des billets. | Contrats des modules à venir, cohérence des filtres et validation des schémas. |
| Identité et secrets | Partielle. Realm local, client public PKCE, JWT issuer/audience/sub et autorisations serveur. | Rôles métier détaillés, identités service, HTTPS, configuration des secrets hors environnement local. |
| Kafka | Partielle. Broker Docker dédié, topic de confirmation versionné, reprise de l’outbox et déduplication persistante, topic de rejet pour le consommateur. | Événements de modification et de rappel, suivi des échecs et délais en exploitation, sécurisation et qualification du broker cible. |
| MCP et LLM | Partielle. MCP Streamable HTTP local, identité dédiée, deux outils publics et adaptateur Chat Completions avec validation et repli. | Qualifier le fournisseur cloud et le déploiement sur réseau privé. |
| Telegram | Manquante. Aucun webhook ni adaptateur de sortie. | Validation, liaison, quotas, reprise et tests de saisie. |
| Docker et exploitation | Partielle. Compose Keycloak et Kafka dédié, Dockerfile Customer, lanceur Windows et santé locale. | Compose de bout en bout, réseaux et volumes, tests de reprise en déploiement, profils démo et procédure de sauvegarde. |
| Documentation et preuves | Partielle. README, OpenAPI, DEMONSTRATION et VALIDATION. | Diagramme du déploiement livré, recette complète et références de vérification par exigence. |

## Arbitrages et ordre de réalisation

- Le cahier des charges présente paiement et billets comme optionnels au §2.1, puis les demande dans les parcours et FR-009 à FR-013. Le plan retient un paiement simulé et des billets, sans prestataire imposé.
- Les titres internes des deux TP et leurs en-têtes inversent TP6/TP7. Dans le Compose d’exemple du TP6, les deux listeners déclarent le même port d’écoute 9092, alors que le TP7 utilise localhost:19092. Pour la recette CLI, prévoir des ports distincts et vérifier les adresses annoncées. Les topics d’exemple ne constituent pas le contrat métier. Kafka Streams répond à l’exercice de transformation et de comptage. La notification et les rapports n’en dépendent pas à ce stade.
- Les réservations anciennes sans catégorie ou quantité restent des données historiques. Les rattacher automatiquement à un stock ou à un compte inventerait des données. Un organisateur n’hérite pas des droits du compte catalogue-admin.
- À arbitrer avant le paiement réel ou les remboursements : règles de prix/taxes et d’annulation, délai de maintien après incident de paiement, politique de rétention, permissions support, périmètre des rapports, mode d’hébergement et fournisseurs.
- Ordre par dépendances : (1) données et réservation temporaire avec reprise et contrat d’inventaire, (2) paiement simulé, confirmation et billets, (3) outbox Kafka et notifications, (4) enrichissements du catalogue, profils et permissions, (5) rapports, audit et santé, (6) annulation et remboursement, (7) assistant public puis personnel, MCP et Telegram, (8) accessibilité, Compose et recette finale. Le travail d’accessibilité s’applique aussi à chaque écran ajouté.

## Reste à livrer en priorité

1. Compléter FR-014 avec les rappels et changements importants, les préférences par type et canal et la gestion opérationnelle des échecs. Valider le choix des canaux réels et leur configuration.
2. Pour FR-015 et FR-018, élargir les formulations et qualifier l’adaptateur avec le fournisseur cloud retenu. Conserver la validation des propositions, les deux outils publics et le repli vérifiable en cas d’échec.
3. Pour FR-016, FR-017 et FR-019, sécuriser le webhook Telegram via la Gateway et tester son authentification, le rejeu, la déduplication et les limites. Ajouter le code de liaison temporaire, à usage unique et révocable avant les lectures personnelles. Vérifier le propriétaire dans chaque outil. FR-024 reste conditionnelle à l’activation d’une mémoire avec une durée de conservation et une suppression utilisateur.
4. Terminer les compléments catalogue, profil, permissions organisateur/support et audit. Qualifier le déploiement Compose PostgreSQL, les sauvegardes, les dépendances et l’accessibilité, puis rejouer la recette complète avec les rôles du cahier des charges.
