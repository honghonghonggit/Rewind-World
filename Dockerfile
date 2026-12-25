FROM node:22-slim AS web
WORKDIR /app/web
COPY web/package*.json ./
RUN npm ci
COPY web ./
RUN npm run build

FROM maven:3-eclipse-temurin-21 AS server
WORKDIR /app/server
COPY server ./
COPY --from=web /app/server/src/main/resources/web src/main/resources/web
RUN mvn -q -DskipTests package

FROM eclipse-temurin:21-jre
COPY --from=server /app/server/target/rewind-world.jar /app.jar
EXPOSE 8080
CMD ["java", "-jar", "/app.jar", "dir=/data"]
