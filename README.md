# Project-of-microservice

Orders et API Gateway utilisent Spring Boot MVC. Le dépôt inclut les sources d’Auth, Catalog, Inventory, Payments, Shipping, Analytics et du frontend.

Le fichier Compose unique crée le groupe `msoa` dans Docker Desktop. Chaque application et chaque dépendance tourne dans son propre conteneur. Les Deployments Kubernetes utilisent les mêmes images par application.

[Compose](msoa-spring-mvc/infra/compose.yaml) · [Guide de démarrage](msoa-spring-mvc/README.md) · [Docker Hub](https://hub.docker.com/r/mohamedelaazzaoui00/project-of-microservice/tags)
