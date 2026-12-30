# Projet MSOA

Le [Compose principal](infra/compose.yaml) télécharge l’image complète et démarre le projet dans **un seul conteneur**. Orders et API Gateway utilisent Spring Boot MVC. Les [sources des applications d’équipe](team-services/README.md) sont organisées par service avec leurs révisions GitHub d’origine.

## Démarrage local

```powershell
docker compose -f infra/compose.yaml pull
docker compose -f infra/compose.yaml up -d
docker compose -f infra/compose.yaml ps
```

Le frontend est sur `http://localhost:15173`, Gateway sur `http://localhost:8180` et Keycloak sur `http://localhost:18181`. Le [guide de validation](integration/README.md) donne le compte de démonstration, le build depuis les sources et les commandes de test. Les ports exposés sont réservés à la boucle locale.

## Répliques Kubernetes dans kind

Le [laboratoire kind](infra/k8s-kind/README.md) déploie chaque application dans son propre pod et vérifie deux répliques par application. Les dépendances partagées ont une instance chacune.

## Déploiement Kubernetes complet

Le namespace est `msoa`. Les manifests créent Kafka KRaft avec les topics `orders`, `payments`, `shipments`, `auth`, `catalog`, `inventory` et `inventory-events`, RabbitMQ avec `shipping_requests`, PostgreSQL avec sept bases et sept rôles, MongoDB avec `catalog_db`, Keycloak, les workloads et les Services DNS. Les HPA des applications Spring et des services métier utilisent une cible CPU de 70 %, une requête de 200 mCPU et une plage de 1 à 6 réplicas.

Le cluster doit disposer d’une StorageClass par défaut, d’un contrôleur compatible avec la classe Ingress `nginx` et d’un Metrics Server compatible avec sa version. L’Ingress du TP retire le préfixe `/backend`. [Guide du contrôleur Ingress du TP](https://kubernetes.github.io/ingress-nginx/deploy/) · [Installation de Metrics Server](https://kubernetes-sigs.github.io/metrics-server/)

1. Les manifestes utilisent les images suivantes sur Docker Hub.

   | Service | Image |
   |---|---|
   | Orders | `mohamedelaazzaoui00/project-of-microservice:orders-spring-mvc-v1.0.0` |
   | API Gateway | `mohamedelaazzaoui00/project-of-microservice:gateway-spring-mvc-v1.0.0` |

   Le Dockerfile fournit les cibles `orders` et `gateway` pour reconstruire ces images.

2. Remplacer les références `example.invalid/msoa/*` par les images de l’équipe. Les substitutions peuvent être déclarées dans `infra/k8s/kustomization.yaml`.

   ```yaml
   images:
     - name: example.invalid/msoa/auth
       newName: registre-equipe/msoa/auth
       newTag: "1.0.0"
   ```

   Appliquer la même substitution à Catalog, Inventory, Payments, Shipping, Dashboard et Frontend. Ajuster leurs variables si leur contrat de configuration diffère. L’image frontend doit utiliser `/backend` comme base API. Avec Vite, définir cette valeur lors du build si elle est intégrée au bundle.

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

Le realm importé fournit le client public `msoa-frontend` en Authorization Code avec PKCE et le scope d’audience `msoa-api`. Configurer les utilisateurs et les clients confidentiels de l’équipe dans Keycloak. Affecter les rôles de realm `ADMIN`, `PAYMENTS` et `SHIPPING` aux identités concernées et inclure le scope `msoa-api` dans leurs jetons. Auth et les clients utilisent `sub` comme identifiant du propriétaire. Pour le cluster, `JWT_ISSUER` doit correspondre à `iss` du jeton et `JWT_JWKS` doit être joignable par les applications.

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
docker compose -f infra/compose.yaml config --services
kubectl kustomize infra/k8s
kubectl kustomize infra/k8s-mtls
```

Le parcours local est vérifié avec le script du laboratoire. La validation sur un cluster Kubernetes reste une étape distincte.
