# syntax=docker/dockerfile:1.7

# Stage 1: build the same-origin console bundle (Node 22).
FROM node:22-alpine AS console-build
WORKDIR /build/agentx-console
COPY agentx-console/package.json agentx-console/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY embed-sdk/agentx-embed.mjs embed-sdk/agentx-embed.d.mts /build/embed-sdk/
COPY agentx-console/ ./
RUN npm run build

# Stage 2: build the AgentX server fat JAR (Maven/JDK 17).
FROM maven:3.9.9-eclipse-temurin-17 AS server-build
WORKDIR /build
COPY pom.xml ./
COPY agentx-protocol/pom.xml agentx-protocol/pom.xml
COPY agentx-core/pom.xml agentx-core/pom.xml
COPY agentx-knowledge/pom.xml agentx-knowledge/pom.xml
COPY agentx-persistence-jdbc/pom.xml agentx-persistence-jdbc/pom.xml
COPY agentx-connector-http/pom.xml agentx-connector-http/pom.xml
COPY agentx-connector-mcp/pom.xml agentx-connector-mcp/pom.xml
COPY agentx-runtime-agentscope/pom.xml agentx-runtime-agentscope/pom.xml
COPY agentx-server/pom.xml agentx-server/pom.xml
COPY agentx-protocol/src agentx-protocol/src
COPY agentx-core/src agentx-core/src
COPY agentx-knowledge/src agentx-knowledge/src
COPY agentx-persistence-jdbc/src agentx-persistence-jdbc/src
COPY agentx-connector-http/src agentx-connector-http/src
COPY agentx-connector-mcp/src agentx-connector-mcp/src
COPY agentx-runtime-agentscope/src agentx-runtime-agentscope/src
COPY agentx-server/src agentx-server/src
RUN mvn -B -q -DskipTests package \
    && cp agentx-server/target/agentx-server-*.jar /build/agentx-server.jar

# Stage 3: minimal non-root JRE 17 runtime (no source, tests, node_modules or .git).
FROM eclipse-temurin:17-jre-jammy AS runtime

ARG APP_UID=10001
ARG APP_GID=10001

RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --system --gid "${APP_GID}" agentx \
    && useradd --system --uid "${APP_UID}" --gid agentx \
        --home-dir /app --no-create-home --shell /usr/sbin/nologin agentx \
    && mkdir -p /app/agentx-console \
    && chown -R agentx:agentx /app

WORKDIR /app

COPY --from=server-build --chown=agentx:agentx /build/agentx-server.jar /app/agentx-server.jar
COPY --from=console-build --chown=agentx:agentx /build/agentx-console/dist /app/agentx-console/dist

ENV AGENTX_PORT=8080 \
    AGENTX_CONSOLE_STATIC_DIR=/app/agentx-console/dist \
    HOME=/app \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"

EXPOSE 8080

USER 10001:10001

HEALTHCHECK --interval=15s --timeout=5s --start-period=45s --retries=10 \
    CMD curl -fsS "http://127.0.0.1:${AGENTX_PORT}/healthz" > /dev/null || exit 1

ENTRYPOINT ["java", "-jar", "/app/agentx-server.jar"]
