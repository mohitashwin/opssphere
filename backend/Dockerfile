# syntax=docker/dockerfile:1
# OpsSphere backend image — multi-stage: Maven build → slim JRE runtime.
FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY mvnw pom.xml ./
COPY .mvn/ .mvn/
RUN chmod +x mvnw
COPY src src
# BuildKit cache mount keeps the local Maven repo between builds;
# tests run in CI / locally, not inside the image build.
RUN --mount=type=cache,target=/root/.m2 \
    ./mvnw -q -B -DskipTests package

FROM eclipse-temurin:21-jre-jammy
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --system app \
    && useradd --system --gid app --home-dir /app --shell /usr/sbin/nologin app
WORKDIR /app
COPY --from=build /build/target/*.jar app.jar
RUN chown -R app:app /app
USER app
EXPOSE 8080
# /actuator/health is permitAll by design so container healthchecks
# never need credentials.
HEALTHCHECK --interval=10s --timeout=3s --start-period=90s --retries=10 \
    CMD curl -fsS http://localhost:8080/actuator/health || exit 1
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75.0", "-jar", "/app/app.jar"]
