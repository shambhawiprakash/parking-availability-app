FROM maven:3.9.11-eclipse-temurin-21 AS test
WORKDIR /app
COPY pom.xml ./
COPY src ./src
CMD ["mvn", "-B", "test"]

FROM test AS build
RUN mvn -B -DskipTests package

FROM eclipse-temurin:21-jre AS runtime
WORKDIR /app
COPY --from=build /app/target/parking-availability-app.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
