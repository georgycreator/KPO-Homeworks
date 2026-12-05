FROM eclipse-temurin:21-jdk-jammy AS build
WORKDIR /source
COPY . .
RUN chmod +x ./build.sh && ./build.sh

FROM eclipse-temurin:21-jdk-jammy
WORKDIR /app
COPY --from=build /source/build/common.jar /app/common.jar
COPY --from=build /source/build/file-store.jar /app/file-store.jar
ENV PORT=8081 DATA_DIR=/data MAX_FILE_MB=20
VOLUME ["/data"]
EXPOSE 8081
CMD ["java", "--add-modules", "jdk.httpserver,jdk.compiler", "-cp", "/app/common.jar:/app/file-store.jar", "ru.vyshbuild.store.FileStoreApplication"]
