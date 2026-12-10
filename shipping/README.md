# Shipping service (port 8086)

Microservice « Shipping » du TP MSOA E-commerce (Spring Boot 4, Java 21, **MySQL**, **RabbitMQ**, **Kafka**).
Conforme au contrat `API_Contract_Microservices_v12.docx` (sections 8, 10.6, 15, 16 et 20).

## Endpoints REST

| Méthode | Endpoint | Rôle |
|---|---|---|
| GET | `/api/shipments` | Liste des expéditions |
| GET | `/api/shipments/order/{orderId}` | Expédition d'une commande (`404` si absente) |
| POST | `/api/shipments` | Crée une expédition `PREPARING` pour une commande `PAID` (`201` si créée, `200` si déjà existante — idempotent) |
| PATCH | `/api/shipments/{id}/status` | Fait avancer le suivi (`PREPARING -> SHIPPED \| CANCELLED`, `SHIPPED -> IN_TRANSIT`, `IN_TRANSIT -> DELIVERED`) et synchronise Orders sur `SHIPPED` / `DELIVERED` |

Erreurs : toujours `{"message": "...", "status": n}` (`400`, `404`, `409`, `502`, `503`).

## Messagerie Lab 4 (`SPRING_PROFILES_ACTIVE=lab`)

- **RabbitMQ** : consomme `shipping_requests` (file durable, acquittement manuel après persistance, déduplication par `messageId` et `orderId`).
- **Kafka** : publie `ShipmentCreated` et `ShipmentStatusChanged` sur le topic `shipments` (clé `orderId`) via la table transactionnelle `shipment_event_outbox`.

## Base de données MySQL (`shipping_db`)

Tables créées automatiquement au démarrage (`schema.sql` et `outbox.sql` en profil `lab`) :
- `shipments` (`id`, `order_id` unique, `recipient_name`, `address`, `city`, `tracking_number` unique, `status`, `created_at`, `updated_at`)
- `processed_messages` (`message_id`, `order_id`, `processed_at`)
- `shipment_event_outbox` (`seq`, `order_id`, `payload`)

## Lancer localement ou avec Docker Compose

```bash
mvn test
mvn spring-boot:run
```

Avec l'infrastructure Compose (`msoa-lab_default`) :

```bash
docker compose up -d --build
```
