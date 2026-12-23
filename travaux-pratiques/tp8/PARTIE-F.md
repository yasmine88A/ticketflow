# TP8 · Partie F « Pour aller plus loin »

## Event dans Docker

L’émetteur est l’adresse inscrite dans `iss`. L’URL JWKS indique où Event télécharge les clés publiques. Si Event rejoint le réseau Docker du laboratoire, les réglages existants permettent de conserver l’émetteur visible du client et de joindre Keycloak par son nom de service sur le réseau Docker.

```yaml
environment:
  TICKETFLOW_SECURITY_ISSUER: http://localhost:28180/realms/ticketflow
  TICKETFLOW_SECURITY_JWK_SET_URI: http://keycloak:8080/realms/ticketflow/protocol/openid-connect/certs
```

Cette variante Docker d’Event reste à tester. La recette principale exécute Event sur Windows.

## Propriété dans Booking

La vérification de la propriété se fait à partir du `sub` du jeton validé. Les scénarios complémentaires couvrent une réservation anonyme refusée, une réservation réussie par Salma, une tentative d’annulation par Youssef refusée et une annulation autorisée pour Salma. Le sujet évoque aussi un accès de lecture pour Amina. Ce dernier demanderait une règle métier distincte et ses propres tests.

Ces exercices complémentaires sont distincts des cinq appels HTTP exécutés sur Event. Les contrôles de Booking de la branche de départ restent en place.
