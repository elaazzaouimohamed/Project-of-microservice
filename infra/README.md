# Environnement Docker du Lab 4

Depuis la racine Tp1, dans PowerShell avec Docker Desktop en mode Linux :

```powershell
docker compose up -d --build
docker compose ps -a
./infra/test-lab.ps1
docker compose down
```

Le navigateur utilise exclusivement Gateway. Le registre Eureka fournit les instances disponibles et Spring Cloud LoadBalancer r�partit les appels REST entre elles en round-robin. Gateway rafra�chit sa copie du registre toutes les cinq secondes. Orders est le service Java du projet avec une base MySQL Docker dédiée. Les données MySQL, Kafka et RabbitMQ survivent à un arrêt normal. Les ports publiés sont limités à localhost.

| Composant | Depuis Windows | Depuis le réseau Compose |
|---|---|---|
| Gateway REST | localhost:8180 | gateway:8080 |
| Registre Eureka | localhost:8761 | http://eureka:8761/eureka/ |
| Orders REST | via localhost:8180/api/orders | order:8084 |
| Kafka | localhost:19092 | kafka:29092 |
| RabbitMQ AMQP / gestion | localhost:5672 / localhost:15672 | rabbitmq:5672 |
| MySQL Orders | accès via Orders | mysql:3306/orders_db |

Les routes Gateway utilisent les identifiants Eureka auth, catalog, inventory, order, payments, shipping et analytics. Les chemins sont ceux du contrat v9, dont /products pour Catalog. Dans ce dépôt, Orders s’enregistre réellement. Les autres équipes pourront enregistrer leurs propres applications. Une route sans instance disponible renvoie 503.

Avec le profil Spring `lab`, Orders interroge Inventory.CheckAvailability avec un délai de 3 s, puis réserve le panier en REST. Les créations, paiements et annulations écrivent leur événement dans order_event_outbox avec la modification métier. Le relais envoie le JSON sur le topic orders avec la clé orderId et attend la confirmation Kafka. Les consommateurs dédupliquent par eventId en cas de redélivrance. Les topics orders, payments et shipments sont initialisés avec sept jours de rétention. Le profil Spring par défaut permet toujours de lancer le TP REST.

RabbitMQ utilise le compte de test lab et le mot de passe local-rabbit-test. LAB_RABBIT_PASSWORD et LAB_DB_PASSWORD permettent de choisir les mots de passe lors de la première initialisation des volumes. Le producteur Payments doit envoyer un message persistant ShipmentRequested sur l’échange par défaut avec la clé shipping_requests. Shipping acquitte après enregistrement et déduplique les livraisons. Le script vérifie la vraie file et utilise une file isolée pour simuler ce transport. Le paiement et Shipping métier sont représentés par des appels de test.

Pour rejoindre le r�seau Compose, connecter les services m�tier au r�seau msoa-lab_default. Chaque application Spring utilise le client Eureka, son identifiant de route comme spring.application.name et eureka.client.service-url.defaultZone=http://eureka:8761/eureka/. Elle doit annoncer un h�te et un port joignables depuis Gateway. Pour une application sur Windows, utiliser localhost:8761 pour joindre Eureka et annoncer host.docker.internal avec le port du service. Pour React, configurer les bases REST dans backend.js sur http://localhost:8180.

Le test par d�faut v�rifie le registre et la lecture d'une commande persist�e via Gateway. Pour ex�cuter le sc�nario complet avec les services m�tier disponibles, lancer ./infra/test-lab.ps1 -Full. Les appels sortants d�Orders utilisent les noms r�seau catalog, inventory et shipping. CATALOG_URL, INVENTORY_URL, INVENTORY_GRPC_TARGET et SHIPPING_URL permettent de les adapter. Le contrat inventory.proto fixe le format du contr�le de stock.

La commande `docker compose logs order gateway eureka` aide à diagnostiquer une route indisponible. Les tâches kafka-init et rabbit-init doivent terminer avec le code 0. Une réplication Kafka de 1 convient à ce banc d’essai local.

Les variables GATEWAY_PORT et KAFKA_PORT permettent de choisir les ports publi�s sur Windows.
