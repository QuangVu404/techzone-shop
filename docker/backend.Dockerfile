FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src/main src/main
COPY docker/HttpProbe.java /tmp/HttpProbe.java
RUN mkdir /health && javac -d /health /tmp/HttpProbe.java
RUN mvn -B -q -Pmain-runtime -Dmaven.test.skip=true package

FROM eclipse-temurin:21-jre-jammy
RUN groupadd --gid 10001 techzone && useradd --uid 10001 --gid techzone --create-home techzone && mkdir /data && chown techzone:techzone /data
WORKDIR /app
COPY --from=build /build/target/techzone-shop-0.1.0-SNAPSHOT.jar /app/techzone.jar
COPY --from=build /health /app/health
USER 10001:10001
ENV TZ=UTC JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=70 -Duser.timezone=UTC"
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=6s --start-period=90s --retries=20 CMD ["java","-cp","/app/health","HttpProbe","http://127.0.0.1:8080/api/storefront/config"]
ENTRYPOINT ["java","-jar","/app/techzone.jar"]
