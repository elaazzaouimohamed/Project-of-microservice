# Orders service (port 8084)

Microservice « Orders » du TP MSOA E-commerce (Spring Boot 4, Java 21, **MySQL**).
Basé sur le contrat REST du dépôt [MSOA-E-com-Demo](https://github.com/ZOUHEIRBN/MSOA-E-com-Demo). Le contrat complet (paramètres, structures, exemples, erreurs) est dans `API_Contract_Microservices_v3.docx`.

## Endpoints

| Méthode | Endpoint | Rôle |
|---|---|---|
| GET | `/api/orders?userId={id}` | Commandes d'un utilisateur |
| GET | `/api/orders/{id}` | Détail (404 si inconnue) |
| POST | `/api/orders` | Crée une commande (201) |
| PATCH | `/api/orders/{id}/status` | Change le statut `{"status":"PAID"}` |
| POST | `/api/orders/{id}/cancel` | Annule + libère le stock |

Erreurs : toujours `{"message": "...", "status": n}` (400 requête invalide, 404 inconnue, 409 conflit métier, 502/503 service distant).

## Base de données MySQL

Base `orders_db`, créée automatiquement au démarrage (`createDatabaseIfNotExist=true`), avec deux tables :

- `orders` : id, user_id, customer_name, customer_address, customer_city, total, status, created_at
- `order_items` : id, order_id (clé étrangère vers orders), product_id, name, price, quantity

Le schéma est dans `src/main/resources/schema.sql` (`CREATE TABLE IF NOT EXISTS`) et la commande d'exemple `order-demo-001` dans `seed.sql` (rejouable sans doublon).

Connexion configurable par variables d'environnement (valeurs par défaut entre parenthèses) :

| Variable | Défaut |
|---|---|
| `DB_URL` | `jdbc:mysql://localhost:3306/orders_db?createDatabaseIfNotExist=true&...` |
| `DB_USER` | `root` |
| `DB_PASSWORD` | (vide) |

Pour partager une base avec d'autres services, il suffit de mettre la même `DB_URL` : les noms de tables (`orders`, `order_items`) ne rentrent pas en conflit avec ceux des autres services.

## Communications inter-services (REST)

| Appel | Service | Pourquoi |
|---|---|---|
| `GET /products/{id}` | Catalog 8082 | Nom et prix viennent du Catalog, jamais du client |
| `POST /api/inventory/reserve` | Inventory 8083 | Réservation atomique à la création |
| `POST /api/inventory/release` | Inventory 8083 | Restitution du stock à l'annulation (ou compensation si l'enregistrement échoue) |
| `GET /api/shipments/order/{id}` | Shipping 8086 | Refuse l'annulation si l'expédition a quitté `PREPARING` |
| `PATCH /api/shipments/{id}/status` | Shipping 8086 | Passe l'expédition `PREPARING` à `CANCELLED` quand la commande est annulée (best effort) |

## Règles métier

- Statuts : `PENDING_PAYMENT → PAID | CANCELLED`, `PAID → SHIPPED | CANCELLED`, `SHIPPED → DELIVERED` ; toute autre transition → 409.
- Annulation possible seulement depuis `PENDING_PAYMENT` ou `PAID`, et si l'expédition n'est pas partie.
- Changement de statut en compare-and-set : une double annulation ne libère jamais le stock deux fois.
- CORS autorisé pour `http://localhost:5173` (Vite).

## Lancer

Prérequis : JDK 21+ (`JAVA_HOME`) et un serveur MySQL 8 démarré.

```bash
# Windows PowerShell : $env:DB_USER="root"; $env:DB_PASSWORD="votre_mot_de_passe"
./mvnw spring-boot:run
```

Tests unitaires : `./mvnw test`.

## Exemple simple (sans les autres services)

`examples/stubs.mjs` simule Catalog, Inventory et Shipping avec les produits du frontend.

```bash
node examples/stubs.mjs        # terminal 1
./mvnw spring-boot:run         # terminal 2
bash examples/demo.sh          # terminal 3
```

Le script crée une commande, vérifie la réservation du stock, passe la commande à `PAID`, teste une transition invalide, un stock insuffisant, l'annulation (stock restauré) et les erreurs 404/409.

Pour simuler une commande expédiée : `curl -X POST http://localhost:8086/__shipment/{orderId}/SHIPPED`, puis `POST /api/orders/{orderId}/cancel` renvoie 409.

## Brancher le frontend

Dans `src/config/backend.js` du dépôt React : `ORDERS: "rest"` (Catalog, Inventory et Shipping doivent alors tourner aussi).
