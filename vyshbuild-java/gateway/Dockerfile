FROM eclipse-temurin:21-jdk-jammy AS build
WORKDIR /source
COPY . .
RUN chmod +x ./build.sh && ./build.sh

FROM eclipse-temurin:21-jdk-jammy
WORKDIR /app
COPY --from=build /source/build/common.jar /app/common.jar
COPY --from=build /source/build/gateway.jar /app/gateway.jar
COPY --from=build /source/gateway/web /app/web
COPY --from=build /source/gateway/openapi.yaml /app/openapi.yaml
ENV PORT=8080 DATA_DIR=/data WEB_DIR=/app/web OPENAPI_PATH=/app/openapi.yaml \
    STORE_URL=http://file-store:8081 ANALYSIS_URL=http://file-analysis:8082 MAX_UPLOAD_MB=20
VOLUME ["/data"]
EXPOSE 8080
CMD ["java", "--add-modules", "jdk.httpserver,jdk.compiler", "-cp", "/app/common.jar:/app/gateway.jar", "ru.vyshbuild.gateway.GatewayApplication"]
