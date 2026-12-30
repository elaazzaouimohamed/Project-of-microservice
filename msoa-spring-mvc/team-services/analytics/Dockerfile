FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /project
COPY pom.xml .
COPY src/main src/main
RUN --mount=type=cache,target=/root/.m2,sharing=shared mvn -B -ntp -Dmaven.test.skip=true package && java -Djarmode=tools -jar target/analytics-1.0.0.jar extract --layers --destination layers

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /project/layers/dependencies/ ./
COPY --from=build /project/layers/spring-boot-loader/ ./
COPY --from=build /project/layers/snapshot-dependencies/ ./
COPY --from=build /project/layers/application/ ./
USER 10001
EXPOSE 8087
ENTRYPOINT ["java","-XX:MaxRAMPercentage=65","-jar","analytics-1.0.0.jar"]
