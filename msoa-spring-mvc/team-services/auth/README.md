# Auth Microservice (`com.msoa:auth`) — Port `8081`

Microservice d'authentification du TP MSOA E-commerce (responsable : **Ayoub Afraoui**).

## Endpoints REST

| Méthode | Chemin | Description | Auth |
|---|---|---|---|
| `POST` | `/api/auth/register` | Inscription (mode `local`, rôle `CUSTOMER`, outbox Kafka `USER_CREATED`) | Public |
| `POST` | `/api/auth/login` | Connexion (mode `local`, retourne `{ user, token }` JWT 15 min) | Public |
| `GET` | `/api/auth/me` | Utilisateur courant (local HS256 ou Keycloak RS256) | Bearer |
| `POST` | `/api/auth/logout` | Déconnexion + révocation persistante SHA-256 (`revoked_tokens`) | Bearer |
| `GET` | `/api/auth/profile` | Profil métier (`user_profiles`, lié à `(issuer, subject)`) | Bearer |
| `PUT` | `/api/auth/profile` | Mise à jour adresse, ville, téléphone, langue | Bearer |
| `GET` | `/actuator/health/readiness` | Probe Kubernetes readiness (Lab 7 / Lab 9) | Public |
| `GET` | `/actuator/health/liveness` | Probe Kubernetes liveness (Lab 7 / Lab 9) | Public |

Compte de démo initialisé automatiquement : `demo@msoa.shop` / `demo123` (`id = "user-1"`).

## Modes / Profils Spring

| Profil | Base de données | Sécurité | Kafka Outbox | Usage |
|---|---|---|---|---|
| `local` *(défaut)* | SQLite (`auth.db`) | JWT HS256 local (15 min) + table `revoked_tokens` | Désactivé | Dev standalone |
| `lab` | PostgreSQL (`auth_db`) | JWT HS256 local (15 min) + table `revoked_tokens` | Activé (topic `users`) | Lab 8 |
| `keycloak` | PostgreSQL (`auth_db`) | Keycloak **OAuth 2.0 / RS256 + JWKS** (`iss`, `aud`, `exp`, `nbf`) | Configurable | Lab 9 |

## Lancement et tests locaux

```powershell
.\mvnw.cmd test
.\mvnw.cmd spring-boot:run
```

Suites de tests incluses :
- `AuthApplicationTests` — flux complet `local` (`register`, `login`, email normalization, `user-1`, outbox `USER_CREATED`, `409`, `/me`, `/profile`, `logout` + révocation SHA-256, `400`/`401`)
- `KeycloakSecurityTests` — validation RS256 avec serveur JWKS local (`200`, `401` expiré / mauvais `iss` / mauvais `aud`, profil `(iss, sub)`, rejet des routes locales en mode `keycloak`)
- `JwtServiceTests` — TTL 15 min, claims `iss`/`aud`/`nbf`/`exp`, rejet des jetons invalides
- `OutboxRelayTests` — publication Kafka et reprise après panne broker

## Docker Compose

Copier `.env.example` vers `.env` et remplacer les mots de passe/secrets si nécessaire.

1. **Mode standalone / Lab 4** (rejoint le réseau `msoa-lab_default` utilisé par Gateway sur `localhost:8180`) :
   ```powershell
   docker compose up -d --build
   ```
2. **Lab 8 (avec PostgreSQL `auth_db`)** :
   ```powershell
   $env:SPRING_PROFILES_ACTIVE="lab"
   docker compose --profile lab up -d --build
   ```
3. **Lab 9 (avec Keycloak + PostgreSQL `keycloak_db` + realm `msoa-shop` auto-importé)** :
   ```powershell
   $env:SPRING_PROFILES_ACTIVE="keycloak"
   docker compose --profile keycloak up -d --build
   ```
   - Interface Keycloak : `http://localhost:8090` (realm `msoa-shop` auto-importé depuis `keycloak/realm-msoa-shop.json`)
   - Clients configurés : `msoa-frontend` (PKCE), `msoa-accountant` (PKCE, `payments.read`), `msoa-supplier` (PKCE, `products.read`/`products.write`), `msoa-wms` (Client Credentials, `inventory.read`/`inventory.write`)
   - Comptes Keycloak de test : `demo@msoa.shop` / `demo123` (`CUSTOMER`), `admin@msoa.shop` / `admin123` (`ADMIN`)

## Publication Docker Hub (Lab 6 / Lab 7)

```powershell
docker build -t <votre-compte-dockerhub>/auth-service:v1.0.0 .
docker push <votre-compte-dockerhub>/auth-service:v1.0.0
```

## Kubernetes & mTLS (Lab 7 / Lab 9)

```powershell
kubectl apply -f k8s/namespace.yaml
kubectl apply -f k8s/configmap.yaml
# Copier k8s/secret.example.yaml -> k8s/secret.yaml avec vos vrais secrets (ne jamais committer)
kubectl apply -f k8s/secret.yaml
kubectl apply -f k8s/postgres-auth.yaml
kubectl apply -f k8s/auth-deployment.yaml
kubectl apply -f k8s/auth-service.yaml
kubectl apply -f k8s/auth-hpa.yaml
kubectl apply -f k8s/auth-networkpolicy.yaml

# Optionnel (Lab 9 mTLS avec OpenSSL) :
./k8s/generate-mtls-certs.ps1
# Créer le secret auth-mtls affiché par le script, puis appliquer k8s/auth-mtls-patch.example.yaml
```
