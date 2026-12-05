FROM eclipse-temurin:21-jdk-jammy AS build
WORKDIR /source
COPY . .
RUN chmod +x ./build.sh && ./build.sh

FROM eclipse-temurin:21-jdk-jammy
WORKDIR /app
COPY --from=build /source/build/common.jar /app/common.jar
COPY --from=build /source/build/file-analysis.jar /app/file-analysis.jar
ENV PORT=8082 DATA_DIR=/data STORE_URL=http://file-store:8081 STORE_CONNECT_TIMEOUT=2 STORE_READ_TIMEOUT=10
VOLUME ["/data"]
EXPOSE 8082
CMD ["java", "--add-modules", "jdk.httpserver,jdk.compiler", "-cp", "/app/common.jar:/app/file-analysis.jar", "ru.vyshbuild.analysis.AnalysisApplication"]
