# Projet MSOA en un conteneur

Le conteneur construit les sources corrigées d’Auth, Catalog, Inventory, Orders, Gateway, Payments, Shipping, Analytics et du frontend. Il lance aussi PostgreSQL, MongoDB, Kafka, RabbitMQ et Keycloak. L’accès est limité aux ports de boucle locale.

```powershell
docker build -f integration/Dockerfile -t msoa-integration:local .
$env:MSOA_IMAGE = "msoa-integration:local"
docker compose -f infra/compose.yaml up -d
docker compose -f infra/compose.yaml exec -T lab python /opt/msoa/verify.py
python integration/verify-pkce.py
```

Ouvrir `http://localhost:15173` pour le frontend, `http://localhost:18180` pour Gateway et `http://localhost:18181` pour Keycloak. L’utilisateur de démonstration local est `msoa-lab` et son mot de passe de test est `msoa-local-test-only`. Le frontend utilise Authorization Code avec PKCE. Les identités techniques et les certificats sont générés au démarrage dans le conteneur.

Sur un conteneur neuf, le test crée des commandes par l’API et vérifie la réservation, le conflit de stock, le paiement, l’expédition, les annulations et le remboursement. Il contrôle aussi la déduplication d’une réservation et les indicateurs du Dashboard. Les journaux se trouvent dans `/run/msoa/`. Les données de démonstration sont supprimées lors de la recréation du conteneur.

`probe.py` et `payment-control.py` conservent les scénarios diagnostiques historiques des images envoyées par l’équipe. Le contrôle de la version corrigée utilise `verify.py`.
