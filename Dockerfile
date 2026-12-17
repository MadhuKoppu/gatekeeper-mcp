# syntax=docker/dockerfile:1.7
# Multi-arch: docker buildx build --platform linux/amd64,linux/arm64 .
# The Java build runs once on the build machine's own architecture (the jar is portable); only the runtime
# stage is per-architecture, so arm64 images build without slow QEMU-emulated Maven runs.

FROM --platform=$BUILDPLATFORM eclipse-temurin:21-jdk-noble AS build
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q dependency:go-offline
COPY src src
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q package -DskipTests \
 && cp target/gatekeeper-mcp-*.jar application.jar \
 && java -Djarmode=tools -jar application.jar extract --layers --destination /extracted

FROM eclipse-temurin:21-jre-noble
ARG TARGETARCH
ARG TERRAFORM_VERSION=1.17.3

# Terraform CLI, checksum-verified against HashiCorp's published SHA256SUMS.
RUN apt-get update && apt-get install -y --no-install-recommends curl unzip ca-certificates \
 && cd /tmp \
 && curl -fsSLO https://releases.hashicorp.com/terraform/${TERRAFORM_VERSION}/terraform_${TERRAFORM_VERSION}_linux_${TARGETARCH}.zip \
 && curl -fsSLO https://releases.hashicorp.com/terraform/${TERRAFORM_VERSION}/terraform_${TERRAFORM_VERSION}_SHA256SUMS \
 && grep "linux_${TARGETARCH}.zip" terraform_${TERRAFORM_VERSION}_SHA256SUMS | sha256sum -c - \
 && unzip terraform_${TERRAFORM_VERSION}_linux_${TARGETARCH}.zip -d /usr/local/bin \
 && rm -f /tmp/terraform_* \
 && apt-get purge -y unzip && apt-get autoremove -y && rm -rf /var/lib/apt/lists/*

RUN useradd --system --uid 10001 --home /opt/gatekeeper gatekeeper \
 && mkdir -p /opt/gatekeeper/workload /var/lib/gatekeeper \
 && chown -R gatekeeper /opt/gatekeeper /var/lib/gatekeeper

COPY --chown=gatekeeper infra/workload/ /opt/gatekeeper/workload/
WORKDIR /opt/gatekeeper/app
COPY --from=build /extracted/dependencies/ ./
COPY --from=build /extracted/spring-boot-loader/ ./
COPY --from=build /extracted/snapshot-dependencies/ ./
COPY --from=build /extracted/application/ ./

USER gatekeeper
ENV TERRAFORM_WORKDIR=/opt/gatekeeper/workload \
    TF_PLUGIN_CACHE_DIR=/var/lib/gatekeeper/plugin-cache
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --start-period=60s CMD curl -fs http://localhost:8080/actuator/health || exit 1
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/opt/gatekeeper/app/application.jar"]
