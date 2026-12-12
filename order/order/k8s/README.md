# Orders — Lab 7
Depuis ce dossier, avec Docker en mode Linux et kubectl :
```powershell
kind create cluster --name orders-lab --config cluster.yaml
.\deploy.ps1
kubectl --context kind-orders-lab -n orders-lab get pods -o wide
kubectl --context kind-orders-lab -n orders-lab port-forward svc/order 18084:8084
```
Dans un second terminal :
```powershell
1..90 | ForEach-Object {
    $r = Invoke-WebRequest http://localhost:18084/api/orders/order-demo-001
    [string]$r.Headers['X-Orders-Upstream']
} | Group-Object | Select-Object Name,Count
```
Le port-forward se connecte à un réplica NGINX. Les réponses identifient le Pod applicatif choisi. Les trois workers simulent les capacités relatives 2, 3 et 4. Les requests (150m, 256Mi) sont un point de départ local ; ajuster les limites (1 CPU, 512Mi) après mesure.

Pour simuler une panne, supprimer un Pod applicatif, attendre que le Deployment retrouve trois Pods prêts puis exécuter `./deploy.ps1 -RefreshProxy`. Le script recalcule les upstreams prêts et recharge NGINX par rolling restart. Réouvrir le port-forward si le Pod NGINX qu’il utilisait a été remplacé. Répéter cette actualisation après une mise à jour des Pods Orders.

Le Gateway du même namespace cible http://order:8084. Depuis un autre namespace, utiliser http://order.orders-lab.svc.cluster.local:8084. Le test de lecture utilise la base MySQL du TP (PVC). Les opérations métier impliquant Catalog, Inventory, Shipping ou Kafka nécessitent leurs services ou des adresses correspondantes dans deployment.yaml. La création d’une commande appelle notamment Inventory sur inventory:50051.
