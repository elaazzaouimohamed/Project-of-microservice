# Sources des services de l’équipe

Le dépôt rassemble les services dans un dossier par application. Les sources ont été reprises aux révisions ci-dessous. Les correctifs d’intégration se trouvent dans ce dépôt.

| Service | Révision d’origine |
|---|---|
| Auth | [ayoubafraoui7-ui/auth-service](https://github.com/ayoubafraoui7-ui/auth-service/tree/cffc4d982906ed1f215609980eb38d31c8186701) |
| Catalog | [MOHAMMED-ESSEDIK/MSOA-E-com-Demo-main](https://github.com/MOHAMMED-ESSEDIK/MSOA-E-com-Demo-main/tree/f37955f33efac92a476957911911b36d13dd1c9a/catalog-service) |
| Inventory | [maryamamaryame61-bot/inventory-microservices](https://github.com/maryamamaryame61-bot/inventory-microservices/tree/6d2c35085eed59614805d040693e63c138911e97/inventory-backend) |
| Payments | [Project-of-microservice, branche historique Payments](https://github.com/elaazzaouimohamed/Project-of-microservice/tree/55ce295a60c0a91898a71b16f5d5454412511246/payments) |
| Shipping | [hajarkobi280/shipping-service](https://github.com/hajarkobi280/shipping-service/tree/bf5799d378b35ca6388da5190df9d54bfb78bcc2/shipping) |
| Analytics | [hajarkobi280/analytics-service](https://github.com/hajarkobi280/analytics-service/tree/77c31ea99eaf8b0d44a3bf1f1539acc1e4a497ec) |
| Frontend | [Project-of-microservice, branche historique Frontend](https://github.com/elaazzaouimohamed/Project-of-microservice/tree/e35512c3f9cd42e6cac517e718bbd1b2b3623d7f/frontend) |

Le [fichier Compose](../infra/compose.yaml) lance les services corrigés dans le groupe Docker Desktop msoa, avec une image et un conteneur par application. Orders et Gateway se trouvent dans les dossiers voisins `orders` et `gateway`.
