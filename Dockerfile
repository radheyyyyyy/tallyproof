# Tallyproof web checker. Render (or any Docker host) builds this on every push.
FROM maven:3.10.2-eclipse-temurin-27 AS build
WORKDIR /src
COPY pom.xml .
COPY engine engine
COPY web web
RUN mvn -B -q -DskipTests package -pl web -am

FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 tallyproof
WORKDIR /app
COPY --from=build /src/web/target/tallyproof-web.jar app.jar
USER tallyproof
# tuned for a 512 MB free instance; temporary files only, everything lasting is in the database
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=55 -XX:+UseSerialGC -XX:TieredStopAtLevel=1 -Xss512k -XX:+ExitOnOutOfMemoryError" \
    TALLYPROOF_DATA_DIR=/tmp/tallyproof-data \
    TALLYPROOF_WORKERS=1 \
    SPRING_PROFILES_ACTIVE=postgres
EXPOSE 8080
CMD ["java", "-jar", "app.jar"]
