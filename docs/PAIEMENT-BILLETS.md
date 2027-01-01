# Paiement simulé, confirmation et billets

Le paiement simulé est accessible au rôle CUSTOMER dans les profils Spring `demo` ou `test`. Les profils `prod` et `production` le désactivent même si un profil de simulation est également actif. Le choix de scénario est la seule information demandée au client. Le montant provient de la réservation, en MAD.

## Confirmation et reprise

1. Payment vérifie le propriétaire et lit le montant figé auprès de Booking. La tentative et sa clé UUID sont enregistrées dans la base Payment avant tout appel de confirmation. Un échec ou une annulation de tentative est terminal et laisse la réservation temporaire jusqu’à son échéance. Une seule tentative recevable peut être enregistrée par réservation. La même clé et le même scénario restituent la tentative d’origine, même après l’échéance. Une réutilisation de la clé avec un autre scénario renvoie HTTP 409.
2. Booking conserve l’identifiant de la tentative et l’état de rapprochement avant d’appeler Event. Event vérifie l’échéance sous le même verrou que l’allocation et convertit le blocage en places vendues. Un résultat accepté pour cet identifiant est rejouable après l’échéance d’origine. Si Event n’avait encore rien accepté, un blocage arrivé à échéance ne peut plus être converti. Dépublication et fermeture arrêtent les nouvelles réservations et préservent les engagements existants.
3. Booking enregistre la confirmation et conserve la même référence de réservation. Payment affiche `SUCCEEDED` après cette décision. Si un résultat est incertain, `PROCESSING` et `CONFIRMING` indiquent une reprise en cours. Payment et Booking relisent les tâches durables après redémarrage et réutilisent le même identifiant.
4. Booking demande l’émission après avoir enregistré sa confirmation. Ticket valide l’identité de service et crée un lot avec un code UUID v4 par place dans sa propre transaction. Le rejeu du même instantané renvoie le même nombre de billets sans remplacer les codes. Un résultat perdu entre Ticket et Booking est donc récupérable. Le client peut voir une réservation confirmée pendant que l’émission est en cours.

Le rapprochement se fait par appels OpenFeign bornés, puis par tâches persistantes. La décision définitive d’inventaire est locale à Event. Payment, Booking, Event et Ticket écrivent chacun uniquement leur base. Les appels internes utilisent trois secrets par liaison, absents de la Gateway et générés localement dans `.local-data/{inventory,payment,ticket}-token` lorsque leurs variables respectives ne sont pas fournies.

## Contrat public

| Route via la Gateway | Résultat |
|---|---|
| GET /api/v1/payments/simulation | Disponibilité du simulateur pour l’environnement. |
| POST /api/v1/payments/{bookingId}/simulate | Reçoit `Idempotency-Key` (UUID) et `{ "scenario": "SUCCESS" }`, avec `FAILURE` et `CANCELLED` comme autres choix. HTTP 201 pour une nouvelle tentative résolue, 202 en cours et 200 pour un rejeu résolu. HTTP 404 si la simulation est désactivée ou la réservation appartient à un autre compte, 409 en cas de conflit, 410 pour une nouvelle demande déjà expirée. Une expiration en cours de rapprochement apparaît comme `EXPIRED` sur la tentative. |
| GET /api/v1/payments/{bookingId} | Jusqu’à 50 tentatives du propriétaire, en commençant par les plus récentes. |
| GET /api/v1/payments/attempts/{id} | État d’une tentative du propriétaire, HTTP 404 pour les autres références. |
| GET /api/v1/me/tickets | Jusqu’à 200 billets personnels. Le filtre facultatif `bookingId` permet de retrouver tous les billets d’une réservation. |
| GET /api/v1/me/tickets/{code} | Détail et statut du billet du propriétaire. HTTP 404 pour un autre compte. |

Le JWT vérifié fixe le sujet utilisé par les services. Le code d’un billet ne contient ni identité ni montant. Le [schéma OpenAPI](openapi.json) décrit les données exposées. Le propriétaire peut annuler une réservation et déclencher un remboursement simulé selon la [politique de démonstration](DEMONSTRATION.md#politique-dannulation-de-démonstration). Le contrôle des billets par un opérateur, les rappels d’un prestataire et les notifications restent à mettre en place.

## Recette dans Edge

1. Démarrer la pile selon le [guide Windows](DEMONSTRATION.md). Avec `catalogue-admin`, publier un atelier à une date future avec deux places Standard à 12,50 MAD et une limite de deux par commande.
2. Dans un profil Edge distinct, se connecter comme Alice. Réserver deux places. Dans **Mes réservations**, ouvrir **Paiement · Simulation** et vérifier le total de 25 MAD. Simuler un échec puis annuler une nouvelle tentative. Vérifier que la réservation reste temporaire et qu’aucun billet n’est disponible.
3. Simuler une réussite. Attendre **Réservation confirmée**, puis ouvrir **Voir les billets**. Vérifier deux codes distincts, la date, le lieu et la même référence après actualisation. La fiche publique est complète et les places restent vendues après l’échéance initiale.
4. Dans un autre profil, se connecter comme Bob. Ouvrir `/paiement/<référence>` et `/mes-billets?reservation=<référence>` à partir de `http://localhost:4200`. Vérifier que le paiement est introuvable et qu’aucun billet n’apparaît.
5. Pour contrôler l’expiration, créer un deuxième événement puis réserver sans payer. Attendre l’échéance affichée. La simulation disparaît et une nouvelle tentative API renvoie HTTP 410.
6. Pour contrôler la reprise, avant une réussite sur une nouvelle réservation, exécuter `./scripts/Set-DemoTicketService.ps1 -Action Stop`. Vérifier **Émission des billets en cours**, puis exécuter `./scripts/Set-DemoTicketService.ps1 -Action Start`. Les billets apparaissent dès la reprise automatique.
