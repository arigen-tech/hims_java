# syntax=docker/dockerfile:1
FROM --platform=$BUILDPLATFORM eclipse-temurin:17.0.21.1_2-jdk-noble AS build
WORKDIR /workspace
COPY pom.xml mvnw ./
COPY .mvn/wrapper/maven-wrapper.properties .mvn/wrapper/
RUN sed -i 's/\r$//' mvnw
RUN --mount=type=cache,id=hims-maven,target=/root/.m2,sharing=locked \
    sh ./mvnw -B -ntp dependency:go-offline
COPY src ./src
ARG MAVEN_SKIP_TESTS=false
# The context test requires an integration database and environment secrets.
RUN --mount=type=cache,id=hims-maven,target=/root/.m2,sharing=locked \
    sh ./mvnw -B -ntp "-DskipTests=${MAVEN_SKIP_TESTS}" '-Dtest=*,!HimsApplicationTests' package

FROM eclipse-temurin:17.0.21.1_2-jre-noble
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl fontconfig fonts-dejavu-core fonts-liberation \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --gid 10001 hims \
    && useradd --uid 10001 --gid 10001 --home-dir /var/lib/hims --no-create-home --shell /usr/sbin/nologin hims \
    && install -d -m 0750 -o hims -g hims /var/lib/hims /var/lib/hims/images /var/lib/hims/private
WORKDIR /opt/hims
COPY --from=build /workspace/target/hims.war ./hims.war
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=50 -XX:+UseSerialGC -Djava.awt.headless=true"
EXPOSE 8080
USER 10001:10001
ENTRYPOINT ["java", "-jar", "/opt/hims/hims.war"]
