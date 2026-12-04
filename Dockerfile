FROM maven:3.9-eclipse-temurin-21 AS builder
WORKDIR /app
COPY pom.xml .
RUN mvn dependency:go-offline -B -DskipTests
COPY src ./src
RUN mvn clean package -DskipTests -B

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
ENV JAVA_OPTS="-Xms256m -Xmx512m"
COPY --from=builder /app/target/checkdata-agent-1.0.0-SNAPSHOT.jar app.jar
EXPOSE 8889
ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar app.jar"]