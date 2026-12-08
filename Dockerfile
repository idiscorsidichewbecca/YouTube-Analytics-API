FROM maven:3.9-eclipse-temurin-21 AS build

WORKDIR /app

COPY pom.xml .

RUN mvn -B -DskipTests dependency:go-offline

COPY src ./src

# Gate deploys on the persistent caption cache and client regression tests.
RUN mvn -B clean package -Dtest=CaptionExcerptCacheTest,YouTubeThumbnailClientTest,OpenAiFileDownloadServiceTest,InstagramQuizManualTest,QuizSlotsTest,ChannelGrowthTest,GrowthHubCoordinatorTest,GrowthHubTaskFeedbackTest


FROM eclipse-temurin:21-jre-jammy

RUN apt-get update \
    && apt-get install -y --no-install-recommends ffmpeg fonts-dejavu-core \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app

COPY --from=build /app/target/*.jar app.jar

EXPOSE 10000

ENTRYPOINT ["java", "-XX:MaxRAMPercentage=40.0", "-XX:InitialRAMPercentage=10.0", "-XX:+ExitOnOutOfMemoryError", "-jar", "/app/app.jar"]