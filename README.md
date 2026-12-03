# Infrastructure du projet microservices

Depuis cette branche, lancer `docker compose up -d`. Compose télécharge les images frontend, gateway et order en version v1.0.0 depuis Docker Hub. React est accessible sur http://localhost:5173 et Gateway sur http://localhost:8180. Les conteneurs communiquent par leur nom DNS Docker.

Pour vérifier une lecture de commande, lancer `./infra/test-lab.ps1`. Les sources d’Orders sont sur la branche orders-mohamed-elaazzaoui et celles du frontend sur frenend. Le contrat API_Contract_Microservices_v12.docx décrit le raccordement des services métier.
