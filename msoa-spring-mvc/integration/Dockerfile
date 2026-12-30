FROM moonlight2322/inventory-service:3.0 AS inventory
FROM ayoubafraoui/auth-service:v1.0.0 AS auth
FROM maroua2026/payments-microservice:16.0.1 AS payments
FROM redlerty/catalog-service:1.2 AS catalog
FROM hajarkobi/project-of-microservice:shipping-v2.0.0 AS shipping
FROM hajarkobi/analytics-service:1.0.0 AS analytics
FROM mohamedelaazzaoui00/project-of-microservice:frontend-v1.0.0 AS frontend
FROM mohamedelaazzaoui00/project-of-microservice:combined-v1.0.0 AS mvc
FROM apache/kafka:3.9.1 AS kafka
FROM quay.io/keycloak/keycloak:26.2.5 AS keycloak
FROM mongo:8.0 AS mongo

FROM maven:3.9-eclipse-temurin-21 AS mvc_source
WORKDIR /project
COPY pom.xml .
COPY common common
COPY gateway gateway
COPY orders orders
RUN --mount=type=cache,id=msoa-maven,target=/root/.m2 mvn -B -ntp package -DskipTests

FROM maven:3.9-eclipse-temurin-21 AS auth_source
WORKDIR /project
COPY team-services/auth/pom.xml .
COPY team-services/auth/src src
RUN --mount=type=cache,id=msoa-maven,target=/root/.m2 mvn -B -ntp package -DskipTests

FROM maven:3.9-eclipse-temurin-21 AS shipping_source
WORKDIR /project
COPY team-services/shipping/pom.xml .
COPY team-services/shipping/src src
RUN --mount=type=cache,id=msoa-maven,target=/root/.m2 mvn -B -ntp package -DskipTests

FROM maven:3.9-eclipse-temurin-21 AS analytics_source
WORKDIR /project
COPY team-services/analytics/pom.xml .
COPY team-services/analytics/src src
RUN --mount=type=cache,id=msoa-maven,target=/root/.m2 mvn -B -ntp package -DskipTests

FROM node:22-trixie-slim AS frontend_source
WORKDIR /project
COPY team-services/frontend/package*.json ./
RUN npm ci --no-audit --no-fund
COPY team-services/frontend .
ENV VITE_GATEWAY_URL=/backend
RUN npm run build

FROM python:3.12-slim-trixie
RUN apt-get update && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends \
      ca-certificates curl openssl postgresql rabbitmq-server nginx libcurl4t64 libssl3t64 libldap2 \
      libgssapi-krb5-2 liblzma5 libsnappy1v5 libatomic1 && rm -rf /var/lib/apt/lists/*
COPY --from=auth /opt/java/openjdk /opt/java
COPY --from=catalog /usr/local/bin/node /usr/local/bin/node
COPY --from=mongo /usr/bin/mongod /usr/local/bin/mongod
COPY --from=kafka /opt/kafka /opt/kafka
COPY --from=keycloak /opt/keycloak /opt/keycloak
COPY --from=inventory /usr/local/lib/python3.12/site-packages /opt/python/inventory
COPY --from=payments /usr/local/lib/python3.12/site-packages /opt/python/payments
RUN pip install --no-cache-dir --target /opt/python/inventory "cryptography>=42,<50"
COPY team-services/inventory /srv/inventory/inventory-backend
RUN PYTHONPATH=/opt/python/inventory python -m grpc_tools.protoc \
    -I/srv/inventory/inventory-backend --python_out=/srv/inventory/inventory-backend \
    --grpc_python_out=/srv/inventory/inventory-backend /srv/inventory/inventory-backend/inventory.proto
COPY team-services/payments /srv/payments
COPY --from=catalog /app/node_modules /srv/catalog/node_modules
COPY team-services/catalog/src /srv/catalog/src
COPY team-services/catalog/package.json /srv/catalog/package.json
COPY --from=auth_source /project/target/*.jar /srv/auth.jar
COPY --from=shipping_source /project/target/*.jar /srv/shipping.jar
COPY --from=analytics_source /project/target/analytics-1.0.0.jar /srv/analytics/analytics-1.0.0.jar
COPY --from=mvc_source /project/orders/target/orders-1.0.0.jar /app/orders.jar
COPY --from=mvc_source /project/gateway/target/gateway-1.0.0.jar /app/gateway.jar
COPY --from=frontend_source /project/dist /srv/frontend
COPY integration/ /opt/msoa/
ENV PATH="/opt/java/bin:${PATH}" JAVA_HOME=/opt/java PYTHONUNBUFFERED=1
RUN ! ldd /usr/local/bin/mongod | grep 'not found' && node --version && java -version
EXPOSE 5173 8080 8181
CMD ["bash", "/opt/msoa/start.sh"]
