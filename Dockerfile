FROM eclipse-temurin:17-jdk-jammy AS build
WORKDIR /app
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN sh mvnw -B -ntp dependency:go-offline
COPY src/ src/
RUN sh mvnw -B -ntp -DskipTests package \
    && cp target/*.jar /app/iam.jar

FROM eclipse-temurin:17-jre-jammy
WORKDIR /app
COPY --from=build /app/iam.jar /app/iam.jar
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/iam.jar"]
