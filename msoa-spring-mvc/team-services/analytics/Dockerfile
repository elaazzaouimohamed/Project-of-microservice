FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /project
COPY pom.xml .
COPY src/main src/main
RUN --mount=type=cache,id=msoa-maven,target=/root/.m2,sharing=shared mvn -B -ntp -Dmaven.test.skip=true package

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /project/target/analytics-1.0.0.jar /app/analytics.jar
USER 10001
EXPOSE 8087
ENTRYPOINT ["java", "-jar", "/app/analytics.jar"]
