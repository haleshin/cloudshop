# checkov:skip=CKV_DOCKER_2: Container Apps runs its own liveness/readiness probes on /health

# --- Stage 1: build the jar with the full JDK and the Maven wrapper ---
FROM eclipse-temurin:21-jdk-noble@sha256:43151467884a80872f6b3683c08969a8d07188ce3d0c357da52bb7e931c350c1 AS build
# Without unzip, mvnw fetches Maven's .tar.gz instead, and the pinned .zip checksum would not match.
RUN apt-get update \
    && apt-get install -y --no-install-recommends unzip \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /src
COPY mvnw pom.xml ./
COPY .mvn/ .mvn/
COPY src/ src/
RUN ./mvnw -B -ntp package -DskipTests \
    && mkdir /out && cp target/cloudshop-api-*.jar /out/app.jar

# --- Stage 2: run it on the smaller JRE, as a non-root user ---
FROM eclipse-temurin:21-jre-noble@sha256:d8c4be3c3bfbb003cf84ce7ad32dd73533cee8f21bd8a0a1f9a38eaddcdfd443
LABEL org.opencontainers.image.source="https://github.com/haleshin/cloudshop"
RUN groupadd --system --gid 10001 app \
    && useradd --system --uid 10001 --gid app --no-create-home --shell /usr/sbin/nologin app
WORKDIR /app
COPY --from=build --chown=app:app /out/app.jar app.jar
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
