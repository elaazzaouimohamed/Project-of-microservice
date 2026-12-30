# Analytics Service

[![Tests Java et Kafka](https://github.com/hajarkobi280/analytics-service/actions/workflows/verify.yml/badge.svg)](https://github.com/hajarkobi280/analytics-service/actions/workflows/verify.yml) · [Image Docker](https://hub.docker.com/r/hajarkobi/analytics-service/tags) · [API et événements](#api-rest)

**Analytics mesure l’activité d’une plateforme de commerce en ligne.** Il suit le nombre de commandes créées, payées ou annulées, additionne les paiements réussis et conserve les événements d’expédition. Le tableau de bord permet de consulter ces indicateurs, de rechercher une commande et de rejouer l’historique.

Le service fonctionne indépendamment des applications qui produisent les événements. Il écoute sur le port **8087** et utilise sa propre base PostgreSQL **analytics_db**. Il n’a besoin d’aucun accès aux bases d’Orders, Payments ou Shipping.

## Architecture et technologies

```mermaid
flowchart LR
    O[Orders] -->|orders| K[Apache Kafka]
    P[Payments] -->|payments| K
    S[Shipping] -->|shipments| K
    K -->|Lecture en continu| A[Analytics]
    K -.->|Relecture indépendante| A
    A <-->|Transactions SQL| DB[(PostgreSQL)]
    T[Tableau de bord] <-->|API REST| A
```

| Technologie | Rôle |
|---|---|
| Java 21 et Spring Boot | Exposer les routes HTTP et exécuter le traitement des événements. |
| Apache Kafka et Spring Kafka | Conserver les messages, reprendre après une interruption et relire les partitions. |
| PostgreSQL 16 et Spring JDBC | Enregistrer l’historique en JSONB, éliminer les doublons et calculer les indicateurs par jour UTC. |
| HTML, CSS et JavaScript | Afficher les résultats sur la page d’accueil, avec actualisation toutes les cinq secondes. |
| Docker Compose | Démarrer une démo autonome ou connecter le service au Kafka de l’équipe. |
| Maven, JUnit et GitHub Actions | Compiler l’application et vérifier la consommation, les erreurs et la relecture. |

## Démarrage

Installer Git et Docker avec Docker Compose. Depuis PowerShell, récupérer le dépôt et initialiser le mot de passe local une seule fois.

```powershell
git clone https://github.com/hajarkobi280/analytics-service.git
cd analytics-service
if (!(Test-Path .env)) { "DB_PASSWORD=$([guid]::NewGuid().ToString('N'))" | Set-Content -Encoding ascii .env }
docker pull hajarkobi/analytics-service:1.0.0
```

Depuis Bash, la commande équivalente pour initialiser le fichier est `test -f .env || echo "DB_PASSWORD=$(openssl rand -hex 24)" > .env`. Pour construire l’image à partir des sources, utiliser `docker build -t hajarkobi/analytics-service:1.0.0 .`.

### Démonstration autonome avec données d’exemple

Au premier lancement, avec Python 3 et une base de démonstration neuve, exécuter directement la commande suivante. Elle lance les conteneurs, publie les exemples, interrompt Analytics et le redémarre. Aucun paquet Python supplémentaire n’est requis.

```powershell
python scripts/check.py
```

Ouvrir le [tableau de bord](http://localhost:8087/) puis [le résumé JSON](http://localhost:8087/api/analytics/summary). Le filtre de commande accepte `demo-001`. Le jeu de test comporte trois commandes, deux paiements réussis et une annulation. Le chiffre d’affaires attendu est de **209,75**. Les 13 messages comprennent un doublon et un événement invalide, soit 11 événements uniques valides.

Le script refuse de réinitialiser une base déjà utilisée. Pour démarrer une démo vide ou reprendre la démo existante, exécuter `docker compose up -d --wait --wait-timeout 300`. Pour l’arrêter en conservant les volumes, utiliser `docker compose down`.

### Connexion au projet de l’équipe

Arrêter d’abord la démo si elle utilise le port 8087. Le réseau Docker `msoa-lab_default` doit fournir Kafka sur `kafka:29092` avec les trois sujets déjà créés. Les paramètres `LAB_NETWORK`, `KAFKA_BOOTSTRAP_SERVERS`, `ANALYTICS_GROUP` et `ANALYTICS_PORT` sont configurables dans `.env`.

```powershell
docker compose -f compose.team.yaml up -d --wait --wait-timeout 300
docker compose -f compose.team.yaml ps
Invoke-RestMethod http://localhost:8087/api/analytics/summary
```

Les projets Compose `analytics-demo` et `analytics-team` utilisent des volumes distincts. Seul Analytics rejoint le réseau de l’équipe. Le script d’exemple n’écrit jamais dans les sujets partagés. Si un autre tableau de bord occupe le port 8087, définir par exemple `ANALYTICS_PORT=18087` et adapter les URL.

## API REST

| Méthode et route | Fonction |
|---|---|
| GET `/api/analytics/summary` | Compteurs globaux, chiffre d’affaires et instant du plus récent événement valide. |
| GET `/api/analytics/events` | Événements complets par ordre chronologique décroissant. Filtres combinables `type` et `orderId`, pagination `offset` et `limit` de 1 à 500. |
| GET `/api/analytics/daily` | Les 30 derniers jours d’activité, en UTC. |
| POST `/api/analytics/replay` | Démarre une relecture asynchrone avec HTTP 202. Une relecture déjà active renvoie 409. |
| GET `/api/analytics/replay` | Avancement, nombre de messages parcourus et résultat de la dernière exécution du processus. |
| GET `/health/live` | Vérifie la disponibilité du processus. |
| GET `/health/ready` | Vérifie la base et l’attribution des partitions, et indique le nombre de messages rejetés. |

```powershell
$api = 'http://localhost:8087/api/analytics'
Invoke-RestMethod "$api/events?type=PaymentSucceeded&orderId=demo-001"
Invoke-RestMethod -Method Post "$api/replay"
Invoke-RestMethod "$api/replay"
```

### Contrat des événements

Le message Kafka utilise `orderId` comme clé. Le corps JSON contient `eventId`, `type`, `orderId`, `occurredAt` au format ISO 8601 et les champs métier ci-dessous.

| Sujet | Événement | Données |
|---|---|---|
| orders | OrderCreated | userId, total |
| orders | OrderPaid | total |
| orders | OrderCancelled | reason facultatif |
| payments | PaymentSucceeded | paymentId, amount, method parmi CARD ou CASH |
| payments | PaymentFailed | paymentId, reason |
| shipments | ShipmentCreated | shipmentId, trackingNumber |
| shipments | ShipmentStatusChanged | shipmentId, status parmi PREPARING, SHIPPED, IN_TRANSIT, DELIVERED ou CANCELLED |

Le montant est conservé dans l’unité du producteur. Seul `PaymentSucceeded` augmente le chiffre d’affaires. `OrderPaid` augmente le compteur de commandes payées. Les échecs et les expéditions restent consultables dans l’historique. Aucune conversion de devise ou déduction de remboursement n’est supposée.

## Conservation et relecture — LAB 4

Kafka conserve un journal partitionné. Chaque groupe maintient sa propre position. Analytics peut donc lire un événement après sa publication, y compris lorsque Shipping l’a déjà consommé. Un appel HTTP synchrone obligerait les producteurs à attendre le traitement. Une file de tâches consommées puis retirées ne permettrait pas, à elle seule, de reconstruire les indicateurs.

1. Le groupe `analytics` démarre à la première position disponible s’il n’a aucune position enregistrée. Après un arrêt, il reprend à partir de ses positions confirmées.
2. L’écriture dans `events` et la mise à jour de `kpi_daily` partagent une transaction. La clé primaire `event_id` rend les livraisons répétées sans effet. Un message invalide est repéré dans `rejected_events` par son sujet, sa partition et sa position.
3. La relecture utilise un autre lecteur et mémorise les positions de fin au démarrage. Elle parcourt les messages encore disponibles puis recalcule les indicateurs depuis l’historique SQL dans une transaction. Les positions du groupe actif restent inchangées.
4. La démo utilise une partition par sujet, un courtier et une rétention de 30 jours. Un événement déjà archivé dans PostgreSQL reste compté après son expiration dans Kafka. Un message expiré avant sa première collecte ne peut pas être retrouvé par relecture.

## Tests et périmètre

- `./mvnw verify` ou `.\mvnw.cmd verify` avec Java 21 pour les tests unitaires.
- `python scripts/check.py` pour le scénario complet sur un environnement de démonstration neuf.
- [Workflow de vérification](.github/workflows/verify.yml) pour reproduire les deux contrôles dans GitHub Actions.

Ce projet pédagogique est prévu pour une instance Analytics et un réseau de confiance. L’API et la relecture sont accessibles sans authentification. Compose publie le port HTTP sur la boucle locale uniquement. Avant une exposition publique, protéger ces routes, restreindre les droits Kafka et définir une durée de conservation des données métier.
