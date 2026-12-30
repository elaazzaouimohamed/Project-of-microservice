# Projet MSOA · Orders et API Gateway

`orders` et `gateway` sont deux applications Spring Boot MVC. Le [Compose](compose.yaml) définit un seul service Docker, `app`, qui lance les deux applications. Les dépendances tournent à l’extérieur de Compose. Le [déploiement Kubernetes](infra/k8s) couvre le projet complet avec les images de l’équipe.

Le contrat fixe les routes, les schémas JSON, la réservation Inventory et les échanges Kafka et RabbitMQ. Le schéma de l’architecture cible fixe PostgreSQL, MongoDB, Dashboard, Keycloak, le réseau interne et le dimensionnement Kubernetes.

## Un seul conteneur avec Docker Compose

Préparer une base PostgreSQL `orders_db` et son compte applicatif, un broker Kafka avec le topic `orders`, le realm Keycloak `msoa`, puis les services externes requis. Le broker doit annoncer une adresse accessible au conteneur. RabbitMQ est utilisé par Payments et Shipping. Leurs producteurs et consommateurs utilisent la file durable `shipping_requests`.

Sous PowerShell, copier le modèle puis renseigner `DB_PASSWORD`, les adresses et les paramètres JWT dans `.env` avant le démarrage.

```powershell
Copy-Item .env.example .env
docker compose config --services
docker compose up -d --build
docker compose ps
Invoke-RestMethod http://localhost:8180/actuator/health
```

Après avoir configuré les dépendances et `.env`, l’image Docker Hub peut être démarrée avec les commandes suivantes.

```powershell
docker compose pull app
docker compose up -d --no-build
```

Le navigateur accède à Gateway par `http://localhost:8180`. Le port Orders `127.0.0.1:8084` est publié pour les rappels Payments et Shipping depuis l’hôte. Si les services distants doivent rappeler Orders, adapter `ORDERS_HOST_BIND` et configurer leur URL Orders. Par défaut, le conteneur joint les dépendances de l’hôte via `host.docker.internal`. Les références d’images d’équipe dans `x-team-images` servent de catalogue de configuration.

## Déploiement Kubernetes complet

Le namespace est `msoa`. Les manifests créent Kafka KRaft avec les topics `orders`, `payments`, `shipments`, `auth`, `catalog` et `inventory`, RabbitMQ avec `shipping_requests`, PostgreSQL avec sept bases et sept rôles, MongoDB avec `catalog_db`, Keycloak, les workloads et les Services DNS. Les HPA des applications Spring et des services métier utilisent une cible CPU de 70 %, une requête de 200 mCPU et une plage de 1 à 6 réplicas.

Le cluster doit disposer d’une StorageClass par défaut, d’un contrôleur compatible avec la classe Ingress `nginx` et d’un Metrics Server compatible avec sa version. L’Ingress du TP retire le préfixe `/backend`. [Guide du contrôleur Ingress du TP](https://kubernetes.github.io/ingress-nginx/deploy/) · [Installation de Metrics Server](https://kubernetes-sigs.github.io/metrics-server/)

1. Construire les deux images Kubernetes à partir du même Dockerfile. Les rendre accessibles aux nœuds via le registre de l’équipe ou par import dans un cluster de TP.

   ```powershell
   docker build --target orders -t registre-equipe/msoa/order:1.0.0 .
   docker build --target gateway -t registre-equipe/msoa/gateway:1.0.0 .
   ```

2. Remplacer les références `example.invalid/msoa/*` dans les manifestes, ou déclarer les substitutions ci-dessous dans `infra/k8s/kustomization.yaml` pour utiliser des images réelles.

   ```yaml
   images:
     - name: example.invalid/msoa/order
       newName: registre-equipe/msoa/order
       newTag: "1.0.0"
   ```

   Appliquer la même substitution à Gateway, Auth, Catalog, Inventory, Payments, Shipping, Dashboard et Frontend avec leurs références respectives. Ajuster les variables des images tierces si leur contrat de configuration diffère. L’image frontend doit utiliser `/backend` comme base API. Avec Vite, définir cette valeur lors du build si elle est intégrée au bundle.

3. Copier `infra/k8s/secrets.env.example` en `infra/k8s/secrets-local.env` et remplir toutes les valeurs. Utiliser des caractères alphanumériques pour le mot de passe Catalog, qui entre dans une URI MongoDB. Créer les secrets de données et d’Ingress. Les deux certificats HTTPS doivent couvrir les noms correspondants.

   ```powershell
   kubectl apply -f infra/k8s/namespace.yaml
   kubectl -n msoa create secret generic msoa-secrets --from-env-file=infra/k8s/secrets-local.env
   kubectl -n msoa create secret tls msoa-ingress-tls --cert=msoa.crt --key=msoa.key
   kubectl -n msoa create secret tls msoa-id-ingress-tls --cert=id-msoa.crt --key=id-msoa.key
   ```

4. Faire résoudre `msoa.test` et `id.msoa.test` vers l’Ingress, puis appliquer le rendu. Pour activer mTLS, installer les CRD et le contrôleur cert-manager, puis appliquer `infra/k8s-mtls` à la place de la base. L’overlay configure une CA, délivre un certificat par service participant et active la vérification des certificats dans les deux applications livrées. Les images externes doivent prendre en charge le bundle TLS Spring côté REST. Inventory doit utiliser les fichiers `GRPC_TLS_CA`, `GRPC_TLS_CERT` et `GRPC_TLS_KEY` côté gRPC et exiger un certificat client. Les clients internes de Payments et Shipping doivent aussi présenter leur certificat pour joindre Orders.

   ```powershell
   kubectl kustomize infra/k8s
   kubectl apply -k infra/k8s
   kubectl -n msoa wait --for=condition=complete job/init-kafka job/init-rabbitmq --timeout=180s
   kubectl -n msoa get pods,hpa,pvc,ingress
   ```

Le realm importé fournit le client public `msoa-frontend` en Authorization Code avec PKCE et le scope d’audience `msoa-api`. Configurer les utilisateurs et les clients confidentiels de l’équipe dans Keycloak. Affecter les rôles de realm `ADMIN`, `PAYMENTS` et `SHIPPING` aux identités concernées et inclure le scope `msoa-api` dans leurs jetons. Auth et les clients utilisent `sub` comme identifiant du propriétaire. Dans Compose, `JWT_ISSUER` doit correspondre exactement à `iss` du jeton et `JWT_JWKS` doit être accessible au conteneur.

## Commandes et intégrations

| Méthode | Route | Usage |
|---|---|---|
| GET | `/api/orders?userId={id}` | Liste du propriétaire ou lecture par un administrateur |
| GET | `/api/orders/{id}` | Détail avec contrôle du propriétaire ou du rôle |
| POST | `/api/orders` | Lit les prix de Catalog, vérifie le stock en gRPC, réserve par REST et crée une commande à payer |
| PATCH | `/api/orders/{id}/status` | Transitions `PAID`, `SHIPPED`, `DELIVERED` et `CANCELLED` |
| POST | `/api/orders/{id}/cancel` | Coordonne Shipping si la commande est payée, puis libère le stock |
| POST | `/api/orders/{id}/payment-failed` | Permet à Payments de signaler un refus définitif et de libérer le stock |

Le paiement est déclenché par la route Payments du contrat. Le remboursement après annulation dépend du traitement de `OrderCancelled` par l’image Payments. Orders et Gateway contrôlent les JWT RS256, dont l’émetteur, l’audience et l’expiration. Gateway transmet le jeton en aval. Le Dashboard est réservé à `ADMIN` ou à la portée `dashboard.read`.

La transaction PostgreSQL enregistre ensemble la commande et son événement `OrderCreated`, `OrderPaid` ou `OrderCancelled`. Le relais Kafka reprend les publications en attente, avec `orderId` comme clé. La livraison est au moins une fois et les consommateurs dédupliquent par `eventId`. Le journal `order_stock_operations` conserve les quantités, les identifiants de réservation et de libération et l’état des tentatives. Lorsqu’une réponse Inventory se perd, l’opération reste à rapprocher avant une nouvelle tentative du même identifiant. Une reprise automatique des résultats inconnus nécessite une garantie d’idempotence ou une lecture du résultat par identifiant dans Inventory.

## Vérifications

```powershell
mvn -B -ntp package
docker compose config --services
kubectl kustomize infra/k8s
kubectl kustomize infra/k8s-mtls
```

Le build Maven et un test HTTP de Gateway avec un JWKS et des services simulés ont été exécutés. Le parcours complet requiert le moteur Docker, le cluster et les images d’équipe. PostgreSQL et les brokers sont configurés pour un environnement de TP à instance unique.
