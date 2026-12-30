# Guide technique de Shipping 2.0.0

[Présentation du service et démo locale](../README.md)

Service Java 21 et Spring Boot 4.1.2. Port HTTP 8086. Base PostgreSQL 16 privée. Les échanges suivent les sections 8, 15 et 16 du contrat MSOA v16. Le profil `lab` active RabbitMQ et Kafka. Le profil `dashboard` lance une application de lecture distincte.

[Exécutions GitHub Actions](https://github.com/hajarkobi280/shipping-service/actions)

## Démo autonome

Depuis le dossier `shipping/`, démarrer `docker compose -f compose.demo.yaml up -d --wait`. Le service utilise le profil `local`, une base PostgreSQL distincte et des réponses HTTP simulées. Les commandes `demo-001`, `demo-002` ou tout autre identifiant composé de `demo-` et de chiffres sont considérées comme payées. Le jeton fictif `Bearer demo` permet de tester la liste des colis uniquement dans ce mode.

Avec Python 3, lancer `python scripts/test-demo.py` pour vérifier la création, la répétition de la demande, le refus d’une transition invalide et la livraison. Le test crée une expédition de démonstration. Arrêter l’environnement avec `docker compose -f compose.demo.yaml down`.

## Intégration avec les autres microservices

Exécuter les commandes depuis `shipping/`. Le laboratoire fournit le réseau Docker `msoa-lab_default`, Orders sur `order:8084`, Auth sur `auth:8081`, Kafka sur `kafka:29092` et RabbitMQ sur `rabbitmq:5672`. La file durable `shipping_requests` et les sujets `orders` et `shipments` doivent exister. La passerelle de test écoute sur 8180.

1. À la première installation, copier `.env.example` dans `.env`. Conserver un éventuel fichier existant. Renseigner `LAB_DB_PASSWORD` pour la base Shipping et `LAB_RABBIT_PASSWORD` avec le mot de passe du compte RabbitMQ du laboratoire.
2. En mode `jwt`, fournir l’URL de l’émetteur `JWT_ISSUER`, l’URL des clés publiques `JWT_JWKS` et l’audience `JWT_AUDIENCE`. Utiliser HTTPS pour l’émetteur et les clés en environnement partagé.
3. Pour construire depuis les sources, utiliser les commandes suivantes.

```powershell
docker compose -f compose.yaml -f compose.build.yaml up -d --build
docker compose ps
Invoke-RestMethod http://localhost:8086/health/ready
```

Pour utiliser [l’image publiée sur Docker Hub](https://hub.docker.com/r/hajarkobi/project-of-microservice/tags?name=shipping-v2.0.0), exécuter `docker compose pull shipping` puis `docker compose up -d --no-build`.

**Compatibilité du laboratoire.** Le fichier Compose reprend le mode `legacy` quand `SHIPPING_SECURITY_MODE` est absent. Ce mode conserve le contrat historique de la passerelle. Seule la liste exige un jeton vérifié par Auth et la nouvelle route de compensation est interdite. Les autres routes historiques sont accessibles sans JWT. Limiter ce mode à un poste isolé et à un réseau Docker de confiance. L’exemple de configuration, le déploiement Kubernetes et le lancement Java par défaut utilisent JWT.

## API et autorisations JWT

| Requête | Résultat | Rôles |
|---|---|---|
| GET `/api/shipments` | Liste | ADMIN, SHIPPING |
| GET `/api/shipments/order/{orderId}` | Expédition ou 404 | ADMIN, SHIPPING, ORDERS ou CUSTOMER propriétaire |
| POST `/api/shipments` | 201 si commande payée et nouvelle, 200 si déjà traitée | Mêmes rôles que la consultation par commande |
| PATCH `/api/shipments/{id}/status` | Mise à jour ou 409 | ADMIN, SHIPPING et ORDERS pour l’annulation uniquement |
| POST `/api/shipments/order/{orderId}/cancel` | Annulation idempotente, y compris avant la création | ADMIN, ORDERS |
| GET `/health/live` et `/health/ready` | Processus et connexion SQL | Sondes sans jeton |

Exemple de création avec un identifiant de commande payée.

```json
{"orderId":"order-123","address":{"name":"Client test","address":"10 rue Test","city":"Casablanca"}}
```

Le PATCH attend par exemple `{"status":"SHIPPED"}`. Shipping synchronise les états SHIPPED et DELIVERED avec Orders. Une annulation après expédition exige une procédure de retour.

La validation locale vérifie la signature RS256, l’émetteur, l’audience, le sujet et la validité temporelle du jeton de 15 minutes maximum. Les rôles viennent de `realm_access.roles` ou de `roles`. L’identité `sub` du client doit correspondre au `userId` retourné par Orders.

Pour utiliser mTLS vers Orders, renseigner `SHIPPING_TLS_DIR` avec un dossier hors dépôt contenant `tls.crt`, `tls.key` et `ca.crt`. Définir `ORDERS_TLS_URL` avec le nom DNS présent dans le certificat du serveur. Lancer `docker compose -f compose.yaml -f compose.mtls.yaml up -d` après avoir configuré Orders pour exiger le certificat client.

## Données et événements

- RabbitMQ transmet `ShipmentRequested`. Shipping acquitte après validation de la transaction SQL. Un doublon de message ou de commande ne crée aucune seconde expédition. Les messages invalides sont rejetés et les erreurs transitoires remises en file.
- Les événements `ShipmentCreated` et `ShipmentStatusChanged` sont enregistrés avec l’expédition dans une table d’envoi. Le relais publie dans `shipments` avec la clé `orderId`. Une reprise peut republier un événement. Le consommateur utilise `eventId` et la version métier pour éviter le double comptage.
- La compensation s’effectue par la route dédiée ou par `OrderCancelled` sur `orders`. Un verrou par commande sérialise création et annulation.
- Le tableau de bord utilise une base séparée. Définir `DASHBOARD_DB_PASSWORD`, les paramètres JWT et éventuellement `DASHBOARD_AUDIENCE` (par défaut `dashboard`). Exécuter `docker compose -f compose.yaml -f compose.dashboard.yaml up -d dashboard-shipping`. Le GET `http://localhost:8087/api/dashboard/shipping` exige ADMIN ou DASHBOARD. Le compteur `pendingShipments` agrège PREPARING, SHIPPED et IN_TRANSIT. Il reflète les événements disponibles dans Kafka. Un historique expiré nécessite une restauration ou un réamorçage.

### Import facultatif vers PostgreSQL

Si des expéditions existent dans un fichier SQLite, la commande `python scripts/migrate.py --sqlite chemin/vers/shipments.sqlite` les importe hors ligne vers PostgreSQL. Préciser `--target` si le conteneur cible ne s’appelle pas `shipping-shipping-pg-1`. Suspendre les écritures pendant le transfert. Un conflit de contenu annule la transaction. Le service utilise PostgreSQL pour toutes les opérations courantes.

## Vérifications

```powershell
.\mvnw.cmd -B -ntp verify
.\scripts\test-postgres.ps1
.\scripts\test-lab.ps1 -TestRestart
.\scripts\test-dashboard.ps1
```

Le premier test utilise H2. Le deuxième démarre une base PostgreSQL éphémère sur le port 15436. Le troisième s’exécute en mode laboratoire historique et interrompt brièvement Shipping. Il conserve une expédition de test annulée et son historique Kafka. Le dernier rejoue le sujet dans une projection éphémère et cherche l’annulation d’une commande de test. Il utilise un émetteur fictif et ne publie aucun port.

## Kubernetes

Depuis Bash, choisir le contexte du cluster de laboratoire. Renseigner au préalable les variables du shell utilisées ci-dessous et fournir l’image aux nœuds. Pour Kind, exécuter `kind load docker-image hajarkobi/project-of-microservice:shipping-v2.0.0 --name NOM_DU_CLUSTER`. Le profil lab suppose les services DNS du laboratoire disponibles dans le namespace, ou leurs adresses complètes dans le ConfigMap.

```bash
set -eu
kubectl create namespace shipping
k() { kubectl -n shipping "$@"; }
k create secret generic shipping-secret \
  --from-literal=DB_PASSWORD="${LAB_DB_PASSWORD:?}" \
  --from-literal=SPRING_RABBITMQ_PASSWORD="${LAB_RABBIT_PASSWORD:?}"
k create configmap shipping-config \
  --from-literal=SHIPPING_SECURITY_ISSUER="${JWT_ISSUER:?}" \
  --from-literal=SHIPPING_SECURITY_JWKS="${JWT_JWKS:?}" \
  --from-literal=SPRING_KAFKA_BOOTSTRAP_SERVERS="${KAFKA_BOOTSTRAP_SERVERS:-kafka:29092}" \
  --from-literal=SPRING_RABBITMQ_HOST="${RABBITMQ_HOST:-rabbitmq}" \
  --from-literal=SERVICES_ORDERS_URL="${ORDERS_URL:-http://order:8084}"
k apply -f k8s/postgres.yaml
k rollout status deploy/shipping-pg
k apply -f k8s/service.yaml
sed 's/replicas: 3/replicas: 1/' k8s/deployment.yaml | k apply -f -
k rollout status deploy/shipping
k scale deploy/shipping --replicas=3
k rollout status deploy/shipping
bash k8s/refresh.sh
k apply -f k8s/hpa.yaml
bash k8s/refresh.sh --watch
```

Le premier pod initialise le schéma. Le script de surveillance actualise les IP prêtes et déclenche un déploiement progressif de NGINX à chaque changement. Le laisser actif pendant la démonstration. Le HPA nécessite Metrics Server. Dans un autre terminal, utiliser `kubectl -n shipping port-forward svc/shipping-nginx 8080:80`. Le script `k8s/smoke.sh` est réservé au cluster éphémère de GitHub Actions.
