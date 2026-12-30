# Tests d’intégration MSOA

Le fichier `infra/compose.yaml` lance Auth, Catalog, Inventory, Orders, Gateway, Payments, Shipping, Analytics et le frontend, chacun dans son propre conteneur. PostgreSQL, MongoDB, Kafka, RabbitMQ et Keycloak font partie du même groupe Docker Desktop `msoa`.

Depuis `msoa-spring-mvc` :

```powershell
docker compose -f infra/compose.yaml up -d
docker compose -f infra/compose.yaml run --rm --no-deps verify
python integration/verify-pkce.py
```

Le frontend est disponible sur `http://localhost:15173`. L’utilisateur local est `msoa-lab` et son mot de passe de démonstration est `msoa-local-test-only`. Le client frontend utilise Authorization Code avec PKCE. Les mots de passe locaux peuvent être définis dans le fichier `.env`, d’après `.env.example`. PostgreSQL, MongoDB, les brokers et les certificats gRPC utilisent des volumes Docker.

Sur un environnement neuf, le test crée les commandes par l’API. Il vérifie la réservation, le conflit de stock, le paiement, l’expédition, l’annulation, le remboursement, la déduplication et le Dashboard. Les scénarios `probe.py` et `payment-control.py` gardent aussi l’historique des diagnostics sur les premières images de l’équipe.
