# Multi-stage build: the full Maven + JDK toolchain only exists in the
# build stage, so the final image carries nothing needed to compile the
# app, only a JRE and the built jar - smaller image, smaller attack
# surface.
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build

# Dependencies are resolved in their own layer, keyed only on pom.xml, so
# an ordinary source-code change doesn't re-download the whole dependency
# tree on every image build.
COPY pom.xml .
RUN mvn -B dependency:go-offline

COPY src ./src
RUN mvn -B clean package -DskipTests

FROM eclipse-temurin:17-jre-jammy AS runtime
WORKDIR /app

# Runs as a dedicated non-root user rather than the image default (root) -
# a compromised JVM process then can't write outside its own working
# directory or touch anything else on the host/container filesystem.
RUN groupadd --system app && useradd --system --gid app --no-create-home app
COPY --from=build /build/target/*.jar app.jar
RUN chown app:app app.jar
USER app

EXPOSE 8080

# No profile is hardcoded here - which profile runs (dev/postgres/test) is
# controlled entirely by SPRING_PROFILES_ACTIVE at `docker run`/compose
# time, so the same image serves any environment.
ENTRYPOINT ["java", "-jar", "app.jar"]
