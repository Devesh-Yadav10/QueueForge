FROM node:24-alpine AS console
WORKDIR /web
COPY web/package*.json ./
RUN npm ci
COPY web/ .
RUN npm run build

FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
COPY src/ src/
COPY --from=console /web/dist web/dist/
RUN mvn -B -ntp clean package -DskipTests

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
COPY --from=build /build/target/queueforge-1.0.0.jar app.jar
USER 10001
ENTRYPOINT ["java","-jar","app.jar"]
