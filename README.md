# Infrastructure du projet microservices

Depuis cette branche, lancer `docker compose up -d --build`. Gateway écoute sur localhost:8180, Eureka sur localhost:8761, Kafka sur localhost:19092 et RabbitMQ sur localhost:5672 (interface web sur localhost:15672).

Vérifier les conteneurs avec `docker compose ps -a`. Les tâches d’initialisation créent les topics orders, payments et shipments et la file durable shipping_requests. Les services métier s’enregistrent dans Eureka pour recevoir les requêtes de Gateway.

Le profil facultatif `orders` démarre Orders et sa base MySQL lorsque son code est intégré dans le dossier order/order. Dans ce cas, utiliser `docker compose --profile orders up -d --build` avant de lancer le test Orders décrit dans infra/README.md.
