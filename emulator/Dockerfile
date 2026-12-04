FROM eclipse-temurin:23-jdk AS build
WORKDIR /src
COPY . .
RUN ./gradlew --no-daemon bootJar

FROM eclipse-temurin:23-jre
WORKDIR /app
COPY --from=build /src/build/libs/emulator.jar emulator.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "emulator.jar"]
