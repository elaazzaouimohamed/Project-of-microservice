# Project-of-microservice
Project of microservice

## Frontend React

Depuis le dossier `frontend`, lancer `npm ci` puis `npm run dev`. Les six clients REST utilisent la passerelle sur http://localhost:8180. Pour une autre adresse, définir VITE_GATEWAY_URL dans frontend/.env.local puis redémarrer Vite. Les services métier doivent être disponibles dans Eureka pour leurs écrans respectifs.

Source du frontend : https://github.com/ZOUHEIRBN/MSOA-E-com-Demo


## Orders et API Gateway avec Spring MVC

[Projet et instructions de démarrage](msoa-spring-mvc/README.md). Docker Compose lance Orders et Gateway dans le même conteneur. Les manifestes Kubernetes couvrent les dépendances du projet.
