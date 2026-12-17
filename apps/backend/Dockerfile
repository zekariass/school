# syntax=docker/dockerfile:1
# Build context: apps/backend
#   docker build -t school-backend:local apps/backend

# ---- build: compile the jar and split it into Spring Boot layers ----
# Official Maven image (Maven preinstalled) instead of the Maven wrapper: the wrapper
# downloads Maven from repo.maven.apache.org on every uncached build, which GitHub
# runners hit rate limits on (HTTP 429). The 3.10 tag is multi-arch (amd64 + arm64 for
# Apple Silicon); keep its minor line in sync with
# .mvn/wrapper/maven-wrapper.properties.
FROM maven:3.10-eclipse-temurin-25 AS build
WORKDIR /workspace

# The pom selects JDK 25 through maven-toolchains-plugin; register this image's JDK.
RUN mkdir -p /root/.m2 && printf '%s\n' \
    '<toolchains>' \
    '  <toolchain>' \
    '    <type>jdk</type>' \
    '    <provides><version>25</version></provides>' \
    "    <configuration><jdkHome>${JAVA_HOME}</jdkHome></configuration>" \
    '  </toolchain>' \
    '</toolchains>' > /root/.m2/toolchains.xml

# Resolve dependencies first so this layer is reused until the pom changes.
COPY pom.xml ./
RUN mvn -B -ntp dependency:go-offline

COPY src src
RUN mvn -B -ntp -o -DskipTests package \
    && java -Djarmode=tools -jar target/school-backend-*.jar extract \
        --layers --launcher --destination /workspace/layers

# ---- runtime: JRE only, non-root ----
FROM eclipse-temurin:25-jre AS runtime
# Security fixes of Ubuntu packages (glibc, ...) reach the distribution before a new Temurin image does, so the runtime takes
# them at build time (image-scan.yml fails on a HIGH or CRITICAL finding with a fix).
RUN apt-get update \
    && apt-get upgrade -y --no-install-recommends \
    && rm -rf /var/lib/apt/lists/*
RUN groupadd --system --gid 10001 app \
    && useradd --system --uid 10001 --gid app --no-create-home --shell /usr/sbin/nologin app
WORKDIR /app

COPY --from=build --chown=app:app /workspace/layers/dependencies/ ./
COPY --from=build --chown=app:app /workspace/layers/spring-boot-loader/ ./
COPY --from=build --chown=app:app /workspace/layers/snapshot-dependencies/ ./
COPY --from=build --chown=app:app /workspace/layers/application/ ./

# The commit this image was built from (GET /actuator/info -> app.commit), passed by images.yml.
ARG GIT_SHA=unknown
ENV SCHOOL_BUILD_COMMIT=${GIT_SHA}

USER app
EXPOSE 8080
# Modes: no argument starts the API; `--migrate` runs the database migrations and exits (0 ok, 1 failed,
# 2 bad configuration) without starting a web server. See docs/ops/Runbook.md.
# Container-aware heap sizing; extra flags can still be added via JAVA_TOOL_OPTIONS.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-XX:+ExitOnOutOfMemoryError", "org.springframework.boot.loader.launch.JarLauncher"]
