# Contrat d'API — Service Orders

- **Base URL** : `http://localhost:8084`
- **Format** : JSON (`Content-Type: application/json`), encodage UTF-8
- **CORS** : `http://localhost:5173` (Vite), méthodes `GET POST PATCH PUT DELETE OPTIONS`
- **En-tête optionnel** : `Authorization: Bearer <token>` (transmis tel quel aux services appelés)

---

## 1. Vue d'ensemble de l'architecture

```
                 ┌──────────────┐
  Frontend ────▶ │ Orders :8084 │ ───▶ Catalog   :8082   GET  /products/{id}
  (React 5173)   │  (SQLite)    │ ───▶ Inventory :8083   POST /api/inventory/reserve
                 └──────────────┘                        POST /api/inventory/release
                        ▲         ───▶ Shipping  :8086   GET  /api/shipments/order/{orderId}
                        │
        Payments :8085 ─┘ PATCH /api/orders/{id}/status  {"status":"PAID"}
        Shipping :8086 ─┘ PATCH /api/orders/{id}/status  {"status":"SHIPPED" | "DELIVERED"}
```

| Endpoint | Méthode | Succès | Rôle |
|---|---|---|---|
| `/api/orders?userId={id}` | GET | 200 | Liste des commandes d'un utilisateur |
| `/api/orders/{id}` | GET | 200 | Détail d'une commande |
| `/api/orders` | POST | **201** | Créer une commande |
| `/api/orders/{id}/status` | PATCH | 200 | Changer le statut |
| `/api/orders/{id}/cancel` | POST | 200 | Annuler (et libérer le stock) |

---

## 2. Modèles de données

### Order (réponse)

| Champ | Type | Description |
|---|---|---|
| `id` | string (UUID) | Identifiant de la commande |
| `userId` | string | Propriétaire de la commande |
| `customer` | Customer | Adresse de livraison |
| `items` | OrderItem[] | Lignes de la commande |
| `total` | number | Somme `price × quantity`, calculée côté serveur |
| `status` | string (enum) | Voir ci-dessous |
| `createdAt` | string (ISO-8601 UTC) | Ex. `2026-11-12T09:34:37.120Z` |

### Customer

| Champ | Type | Obligatoire |
|---|---|---|
| `name` | string | oui |
| `address` | string | oui |
| `city` | string | oui |

### OrderItem (réponse)

| Champ | Type | Description |
|---|---|---|
| `productId` | integer | Identifiant produit (Catalog) |
| `name` | string | Nom lu dans Catalog |
| `price` | number | Prix unitaire lu dans Catalog |
| `quantity` | integer (> 0) | Quantité commandée |

### Statuts et transitions

```
PENDING_PAYMENT ──▶ PAID ──▶ SHIPPED ──▶ DELIVERED
       │              │
       └──────────────┴──▶ CANCELLED
```

| Depuis | Vers autorisés |
|---|---|
| `PENDING_PAYMENT` | `PAID`, `CANCELLED` |
| `PAID` | `SHIPPED`, `CANCELLED` |
| `SHIPPED` | `DELIVERED` |
| `DELIVERED`, `CANCELLED` | aucun |

---

## 3. Endpoints

### 3.1 `GET /api/orders` — lister les commandes d'un utilisateur

| Paramètre | Où | Type | Obligatoire |
|---|---|---|---|
| `userId` | query | string | oui |

**200 OK** — tableau trié par `createdAt` décroissant (vide si aucune commande) :

```json
[
  {
    "id": "8285b099-ba50-4151-b548-ecd4109b9cc1",
    "userId": "user-1",
    "customer": { "name": "Demo Customer", "address": "123 Main Street", "city": "Casablanca" },
    "items": [
      { "productId": 1, "name": "Lenovo ThinkPad E14", "price": 8499.0, "quantity": 2 }
    ],
    "total": 16998.0,
    "status": "PENDING_PAYMENT",
    "createdAt": "2026-11-12T09:34:37.120Z"
  }
]
```

Erreurs : `400` si `userId` est absent ou vide.

---

### 3.2 `GET /api/orders/{id}` — détail d'une commande

| Paramètre | Où | Type | Obligatoire |
|---|---|---|---|
| `id` | path | string | oui |

**200 OK** — un objet `Order` (même structure que ci-dessus).
Erreurs : `404` si la commande n'existe pas.

---

### 3.3 `POST /api/orders` — créer une commande

**Corps de la requête**

| Champ | Type | Règle |
|---|---|---|
| `userId` | string | obligatoire, non vide |
| `customer.name` / `address` / `city` | string | obligatoires, non vides |
| `items` | array | au moins 1 ligne |
| `items[].productId` | integer | obligatoire, doit exister dans Catalog |
| `items[].quantity` | integer | obligatoire, > 0 |

> Le client n'envoie **ni prix ni nom** : ils sont lus dans Catalog. Les lignes qui répètent le même `productId` sont fusionnées.

```json
{
  "userId": "user-1",
  "customer": { "name": "Demo Customer", "address": "123 Main Street", "city": "Casablanca" },
  "items": [ { "productId": 1, "quantity": 2 } ]
}
```

**201 Created** — l'objet `Order` créé, avec `status = "PENDING_PAYMENT"`.

**Déroulement interne**

1. Validation du corps (400 sinon).
2. `GET Catalog /products/{id}` pour chaque produit → nom, prix (400 si inconnu).
3. `POST Inventory /api/inventory/reserve` → réservation atomique (409 si stock insuffisant).
4. Enregistrement en base. En cas d'échec : `POST Inventory /api/inventory/release` (compensation).

Erreurs : `400`, `409`, `503`.

---

### 3.4 `PATCH /api/orders/{id}/status` — changer le statut

| Paramètre | Où | Type | Obligatoire |
|---|---|---|---|
| `id` | path | string | oui |
| `status` | body | string (enum) | oui |

```json
{ "status": "PAID" }
```

**200 OK** — l'objet `Order` mis à jour.

Notes :
- Utilisé par **Payments** (`PAID`) et **Shipping** (`SHIPPED`, `DELIVERED`).
- `{"status":"CANCELLED"}` est traité comme `POST /cancel` : mêmes contrôles, stock libéré.

Erreurs : `400` (statut absent ou inconnu, JSON invalide), `404`, `409` (transition interdite), `502`, `503`.

---

### 3.5 `POST /api/orders/{id}/cancel` — annuler une commande

| Paramètre | Où | Type | Obligatoire |
|---|---|---|---|
| `id` | path | string | oui |

Pas de corps.

**200 OK** — l'objet `Order` avec `status = "CANCELLED"`.

Règles :
- Autorisé seulement depuis `PENDING_PAYMENT` ou `PAID`.
- Si `PAID` : l'expédition (Shipping) doit être absente, `PREPARING` ou `CANCELLED`, sinon 409.
- Le stock est restitué via `POST Inventory /api/inventory/release`. Si cette restitution échoue, la commande retrouve son statut précédent.

Erreurs : `404`, `409`, `502`, `503`.

---

## 4. Gestion des erreurs

### Format unique

```json
{ "message": "Texte lisible", "status": 409 }
```

Le frontend lit `message` (`apiClient.js`) et `status`.

### Codes retournés

| Code | Signification | Cas typiques |
|---|---|---|
| **400** Bad Request | Requête invalide | `userId` manquant · `customer` incomplet · `items` vide · `quantity` ≤ 0 · produit inconnu dans Catalog · statut inconnu · JSON mal formé |
| **404** Not Found | Ressource inexistante | Commande introuvable · route inconnue |
| **409** Conflict | Règle métier violée | Stock insuffisant · transition interdite · commande non annulable · commande déjà expédiée · statut modifié en parallèle |
| **502** Bad Gateway | Réponse invalide d'un service | Inventory refuse de libérer le stock |
| **503** Service Unavailable | Service distant injoignable ou trop lent (timeout 5 s) | Catalog, Inventory ou Shipping arrêté |
| **500** Internal Server Error | Erreur inattendue | `{"message":"Internal server error.","status":500}` |

### Catalogue des messages

| Code | `message` |
|---|---|
| 400 | `userId is required.` |
| 400 | `customer.name, customer.address and customer.city are required.` |
| 400 | `An order must contain at least one item.` |
| 400 | `Each item needs a productId.` |
| 400 | `Each item needs a quantity greater than 0.` |
| 400 | `Unknown product: {productId}` |
| 400 | `status is required.` |
| 400 | `Unknown status: {value}` |
| 400 | `Malformed JSON request body.` |
| 404 | `Order not found: {id}` |
| 409 | `Insufficient stock.` |
| 409 | `Invalid transition: PAID → DELIVERED` |
| 409 | `This order cannot be cancelled (status: CANCELLED).` |
| 409 | `Cannot cancel an order that has already been shipped.` |
| 409 | `The order status was changed concurrently, please retry.` |
| 502 | `Inventory could not release the stock.` |
| 503 | `Catalog service is unavailable.` / `Inventory service is unavailable.` / `Shipping service is unavailable.` |

---

## 5. Exemple simple (cycle de vie complet)

```bash
BASE=http://localhost:8084/api/orders
H='Content-Type: application/json'
```

**1. Créer la commande** → `201`

```bash
curl -X POST $BASE -H "$H" -d '{
  "userId": "user-1",
  "customer": { "name": "Demo Customer", "address": "123 Main Street", "city": "Casablanca" },
  "items": [ { "productId": 1, "quantity": 2 } ]
}'
```
```json
{ "id": "8285b099-…", "userId": "user-1",
  "customer": { "name": "Demo Customer", "address": "123 Main Street", "city": "Casablanca" },
  "items": [ { "productId": 1, "name": "Lenovo ThinkPad E14", "price": 8499.0, "quantity": 2 } ],
  "total": 16998.0, "status": "PENDING_PAYMENT", "createdAt": "2026-11-12T09:34:37.120Z" }
```

**2. Paiement réussi** → `200`

```bash
curl -X PATCH $BASE/8285b099-…/status -H "$H" -d '{"status":"PAID"}'
```
→ même objet avec `"status": "PAID"`.

**3. Erreur : transition interdite** → `409`

```bash
curl -X PATCH $BASE/8285b099-…/status -H "$H" -d '{"status":"DELIVERED"}'
```
```json
{ "message": "Invalid transition: PAID → DELIVERED", "status": 409 }
```

**4. Erreur : stock insuffisant** → `409` (rien n'est réservé)

```bash
curl -X POST $BASE -H "$H" -d '{"userId":"user-1","customer":{"name":"A","address":"B","city":"C"},"items":[{"productId":1,"quantity":999}]}'
```
```json
{ "message": "Insufficient stock.", "status": 409 }
```

**5. Erreur : validation** → `400`

```bash
curl -X POST $BASE -H "$H" -d '{"userId":"user-1","items":[]}'
```
```json
{ "message": "customer.name, customer.address and customer.city are required.", "status": 400 }
```

**6. Annuler** → `200`, stock restitué

```bash
curl -X POST $BASE/8285b099-…/cancel
```
→ même objet avec `"status": "CANCELLED"`.

**7. Annuler à nouveau** → `409`

```json
{ "message": "This order cannot be cancelled (status: CANCELLED).", "status": 409 }
```

**8. Commande inconnue** → `404`

```bash
curl $BASE/does-not-exist
```
```json
{ "message": "Order not found: does-not-exist", "status": 404 }
```

**9. Commande déjà expédiée** (Shipping renvoie `SHIPPED`) → `409`

```json
{ "message": "Cannot cancel an order that has already been shipped.", "status": 409 }
```

---

## 6. Contrats des services consommés

Appels émis par Orders (attendus des autres équipes) :

| Service | Requête | Réponse attendue | Interprétation par Orders |
|---|---|---|---|
| Catalog | `GET /products/{id}` | `200 {"id","name","price",…}` | 4xx → 400 « Unknown product » · injoignable → 503 |
| Inventory | `POST /api/inventory/reserve`  `{"items":[{"productId":1,"quantity":2}]}` | `200 {"success":true}` | 4xx ou `success:false` → 409 · 404 → 400 · injoignable → 503 |
| Inventory | `POST /api/inventory/release`  même corps | `200 {"success":true}` | échec → 502 · injoignable → 503 |
| Shipping | `GET /api/shipments/order/{orderId}` | `200 {"status":"PREPARING"…}` ou `404` | 404 = aucune expédition · injoignable → 503 |

Appels reçus par Orders : `PATCH /api/orders/{id}/status` envoyé par Payments (`PAID`) et Shipping (`SHIPPED`, `DELIVERED`).

---

## 7. Hors périmètre actuel

- Le jeton `Authorization` n'est pas validé (le service Auth n'existe pas encore) : `userId` est pris dans le corps / la query.
- Pas de pagination sur `GET /api/orders`.
