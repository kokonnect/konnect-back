# build stage
FROM gradle:8-jdk17 AS build
WORKDIR /app

COPY build.gradle settings.gradle gradle.properties ./
COPY gradle gradle
RUN gradle dependencies --no-daemon -Dorg.gradle.jvmargs="-Xms256m -Xmx1g -XX:MaxMetaspaceSize=384m" || true

COPY . .
RUN gradle bootJar -x test --no-daemon -Dorg.gradle.jvmargs="-Xms256m -Xmx1g -XX:MaxMetaspaceSize=384m"

# runtime stage
FROM eclipse-temurin:17-jre-jammy
RUN apt-get update && apt-get install -y --no-install-recommends \
    tesseract-ocr \
    tesseract-ocr-kor \
    && mkdir -p /usr/share/tesseract-ocr/5 \
    && ln -sfn /usr/share/tesseract-ocr/4.00/tessdata /usr/share/tesseract-ocr/5/tessdata \
    && rm -rf /var/lib/apt/lists/*
COPY --from=build /app/build/libs/*.jar /app.jar
ENTRYPOINT ["java", "-XX:TieredStopAtLevel=1", "-Xmx288m", "-Xss512k", "-XX:+UseSerialGC", "-XX:MaxDirectMemorySize=32m", "-XX:ReservedCodeCacheSize=48m", "-Djava.security.egd=file:/dev/urandom", "-jar", "/app.jar"]