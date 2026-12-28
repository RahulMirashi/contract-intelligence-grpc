FROM node:24-bookworm-slim AS ui
WORKDIR /ui
COPY dashboard/package*.json ./
RUN npm ci
COPY dashboard/index.html dashboard/tsconfig.json ./
COPY dashboard/src ./src
RUN npm run build

FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /project
COPY pom.xml ./
COPY src ./src
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp verify \
    org.apache.maven.plugins:maven-dependency-plugin:3.8.1:copy-dependencies \
    -DincludeScope=runtime -DoutputDirectory=/project/lib

FROM eclipse-temurin:17-jre-jammy
WORKDIR /app
COPY --from=build /project/lib ./lib
COPY --from=build /project/target/classes ./classes
COPY --from=ui /ui/dist ./dashboard/dist
USER 10001:10001
ENV CONTRACTIQ_MODE=public-demo
EXPOSE 5180
ENTRYPOINT ["java", "-Ddashboard.container=true", "-cp", "classes:lib/*", "io.github.rahulmirashi.contracts.DashboardServer"]
