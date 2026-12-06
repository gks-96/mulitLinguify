FROM eclipse-temurin:17-jdk AS build
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
COPY src src
RUN chmod +x mvnw && ./mvnw -B -DskipTests package

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /src/target/mulitLinguify-0.0.1-SNAPSHOT.jar /app/app.jar
# ONNX Runtime allocates outside the Java heap, so the heap cannot take the whole container.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=60 -Djava.awt.headless=true"
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
