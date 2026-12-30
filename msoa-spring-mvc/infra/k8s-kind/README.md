# Répliques Kubernetes dans kind

Le laboratoire reprend les images Docker Hub individuelles, avec une image et un Deployment par application. Le cluster lance Auth, Catalog, Inventory, Orders, Gateway, Payments, Shipping, Analytics et le frontend dans des pods séparés. PostgreSQL, MongoDB, RabbitMQ, Kafka et Keycloak ont chacun leur propre Deployment à une instance.

Le cluster local utilise deux répliques fixes par application après le démarrage initial. Il sert à vérifier le routage et l’intégration sur un nœud kind. Les manifestes Ingress, HPA et mTLS du déploiement cible restent dans `infra/k8s` et `infra/k8s-mtls`.

## Démarrer et mettre les applications à deux répliques

Depuis `msoa-spring-mvc`, avec Docker, kind, kubectl, Python et PyYAML. Les images individuelles doivent être disponibles dans le registre du projet.

```powershell
$k = ".integration-work/msoa-replicas.kubeconfig"
kind create cluster --name msoa-replicas --kubeconfig $k --wait 90s
python infra/k8s-kind/render.py .integration-work/kind-lab
kubectl --kubeconfig $k apply -f .integration-work/kind-lab/infrastructure.yaml
kubectl --kubeconfig $k -n msoa wait --for=condition=complete job/init-kafka job/init-rabbitmq --timeout=240s
kubectl --kubeconfig $k apply -f .integration-work/kind-lab/applications.yaml
$apps = "auth","catalog","inventory","order","gateway","payments","shipping","dashboard","frontend"
foreach ($app in $apps) {
    kubectl --kubeconfig $k -n msoa rollout status deployment/$app --timeout=180s
    if ($LASTEXITCODE) { throw "Démarrage incomplet : $app" }
}
kubectl --kubeconfig $k -n msoa scale deployment $apps --replicas=2
foreach ($app in $apps) {
    kubectl --kubeconfig $k -n msoa rollout status deployment/$app --timeout=180s
    if ($LASTEXITCODE) { throw "Mise à deux répliques incomplète : $app" }
}
kubectl --kubeconfig $k -n msoa get deployments,pods
```

Sur une machine avec peu de mémoire, le Compose Docker peut être arrêté le temps du test pour laisser la place aux pods. Le cluster récupère les images de service depuis Docker Hub.

## Tester le parcours entre les pods

```powershell
kubectl --kubeconfig $k apply -f .integration-work/kind-lab/test.yaml
kubectl --kubeconfig $k -n msoa wait --for=condition=complete job/integration-check --timeout=180s
kubectl --kubeconfig $k -n msoa logs job/integration-check
```

Pour accéder au frontend, lancer dans deux terminaux séparés les redirections vers frontend et Keycloak. Le fichier Compose Docker reste `infra/compose.yaml`.

```powershell
kubectl --kubeconfig $k -n msoa port-forward svc/frontend 25173:80
kubectl --kubeconfig $k -n msoa port-forward svc/keycloak 28181:8080
```
