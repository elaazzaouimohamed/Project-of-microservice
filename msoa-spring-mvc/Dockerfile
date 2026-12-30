FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /workspace
COPY pom.xml ./
COPY common common
COPY orders orders
COPY gateway gateway
RUN mvn -B -ntp package

FROM eclipse-temurin:17-jre AS runtime
WORKDIR /app
USER 10001:10001

FROM runtime AS orders
COPY --from=build /workspace/orders/target/orders-1.0.0.jar /app/orders.jar
EXPOSE 8084
ENTRYPOINT ["java", "-jar", "/app/orders.jar"]

FROM runtime AS gateway
COPY --from=build /workspace/gateway/target/gateway-1.0.0.jar /app/gateway.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/gateway.jar"]

FROM runtime AS combined
COPY --from=build /workspace/orders/target/orders-1.0.0.jar /app/orders.jar
COPY --from=build /workspace/gateway/target/gateway-1.0.0.jar /app/gateway.jar
COPY --chmod=755 infra/start.sh /app/start.sh
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=5s --start-period=45s CMD ["bash", "/app/start.sh", "health"]
ENTRYPOINT ["bash", "/app/start.sh"]
