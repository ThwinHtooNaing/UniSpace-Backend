# This build context contains only the verified app.jar and the two staging helpers.
ARG JAVA_BUILD_IMAGE=eclipse-temurin:21-jdk-jammy
ARG JAVA_RUNTIME_IMAGE=eclipse-temurin:21-jre-jammy
FROM ${JAVA_BUILD_IMAGE} AS tools
WORKDIR /build
COPY app.jar OciHealth.java OciFlyway.java ./
RUN jar xf app.jar BOOT-INF/lib BOOT-INF/classes/db/migration \
    && mkdir classes \
    && javac --release 21 -cp 'BOOT-INF/lib/*' -d classes OciHealth.java OciFlyway.java

FROM ${JAVA_RUNTIME_IMAGE}
WORKDIR /app
COPY --from=tools /build/app.jar /app/app.jar
COPY --from=tools /build/classes /opt/staging/classes
COPY --from=tools /build/BOOT-INF/lib /opt/staging/lib
COPY --from=tools /build/BOOT-INF/classes/db/migration /opt/staging/migrations
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
