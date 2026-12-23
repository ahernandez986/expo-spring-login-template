FROM eclipse-temurin:25-jdk@sha256:a3004be8af9de358fb952d3535a3c3475d16d32430b9dff29f91a6fb8f9c8677 AS build
# The Maven wrapper needs unzip to check the download against its SHA-256.
RUN apt-get update && apt-get install -y --no-install-recommends unzip && rm -rf /var/lib/apt/lists/*
WORKDIR /build
COPY .mvn .mvn
COPY mvnw pom.xml ./
# Maven Central sometimes limits shared CI runners (HTTP 429), so the downloads are retried with a wait.
RUN for attempt in 1 2 3 4; do \
      ./mvnw -B -q dependency:go-offline && break; \
      [ "$attempt" = 4 ] && exit 1; \
      echo "Download failed, retrying in $((attempt * 20)) s" >&2; sleep $((attempt * 20)); \
    done
COPY src src
# Tests need Docker, so they run in their own CI job instead of here.
RUN ./mvnw -B -q package -DskipTests \
    && java -Djarmode=tools -jar target/app.jar extract --destination extracted

FROM eclipse-temurin:25-jre@sha256:daac5882d913911e9e6a8636545b89fa774963a97a2f18f57825d288246ff15a AS jre

# Starts the app once against a throwaway database to record a Java AOT cache.
# On Render's 0.1 CPU it cuts the startup roughly in half.
# Uses the same PostgreSQL image as docker-compose.yml; a test checks that they match.
FROM postgres:18@sha256:5bf055c7e002b432aea71501b03b09c53097f68e4456a87529efb48637fae579 AS train
COPY --from=jre /opt/java/openjdk /opt/java/openjdk
COPY --from=build /build/extracted /app
WORKDIR /app
RUN set -eu; \
    su postgres -c "initdb -D /tmp/pg -U starter --auth=trust" >/dev/null; \
    su postgres -c "pg_ctl -D /tmp/pg -o '-c listen_addresses=127.0.0.1' -w start" >/dev/null; \
    su postgres -c "createdb -U starter starter"; \
    DB_URL=jdbc:postgresql://127.0.0.1:5432/starter DB_USERNAME=starter AUTH_TEMPORARY_KEY_ALLOWED=true \
      /opt/java/openjdk/bin/java -XX:AOTCacheOutput=app.aot -Xmx256m -XX:+ExitOnOutOfMemoryError -XX:+UseSerialGC -XX:TieredStopAtLevel=1 \
      -Dspring.context.exit=onRefresh -jar app.jar >/tmp/training.log 2>&1 \
      || { cat /tmp/training.log; exit 1; }; \
    test -s app.aot; \
    su postgres -c "pg_ctl -D /tmp/pg -w stop" >/dev/null

FROM jre
WORKDIR /app
COPY --from=train /app /app
USER 10001
EXPOSE 8080
# Render's free plan has 512 MB and 0.1 CPU: a small heap, the serial collector and the
# quick C1 compiler start faster there. The cache must be used with the same options, and
# the heap is fixed, not a percentage: Render's JVM sees the host's memory, and a large heap
# turns off compressed pointers, which makes the cache unusable. DockerImagesTests checks it.
# Out of memory, the JVM exits so that Render restarts it instead of serving in a broken state.
ENTRYPOINT ["java", "-Xmx256m", "-XX:+ExitOnOutOfMemoryError", "-XX:+UseSerialGC", "-XX:TieredStopAtLevel=1", \
            "-XX:AOTCache=app.aot", "-jar", "app.jar"]
