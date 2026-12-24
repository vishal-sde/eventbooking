# ---------- Build stage ----------
FROM eclipse-temurin:21-jdk AS build
WORKDIR /build

COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
COPY src ./src
# Maven's download folder is a BuildKit cache mount: it survives rebuilds, even
# `docker compose build --no-cache`, so libraries are downloaded once, not on
# every build. Downloads that fail are retried, since one timeout used to fail
# the whole build.
RUN --mount=type=cache,target=/root/.m2 \
    chmod +x mvnw && ./mvnw -B clean package -DskipTests \
      -Daether.connector.http.retryHandler.count=6 \
      -Daether.connector.requestTimeout=60000

# ---------- Runtime stage ----------
FROM eclipse-temurin:21-jre AS runtime
WORKDIR /app

# Run as non-root
RUN addgroup --system app && adduser --system --ingroup app app

# HEALTHCHECK below needs wget — don't assume the base image has it
RUN apt-get update \
    && apt-get install -y --no-install-recommends wget \
    && rm -rf /var/lib/apt/lists/*

COPY --from=build /build/target/*.jar app.jar
RUN chown app:app app.jar
USER app

ENV SPRING_PROFILES_ACTIVE=prod
EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=40s --retries=3 \
  CMD wget -qO- http://localhost:8080/actuator/health | grep -q '"status":"UP"' || exit 1

ENTRYPOINT ["java", "-jar", "app.jar"]