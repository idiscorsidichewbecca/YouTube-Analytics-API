FROM node:22-bookworm-slim AS ui-build
WORKDIR /ui
COPY growth-hub-ui/package.json ./
RUN npm install --no-audit --no-fund
COPY growth-hub-ui/ ./
RUN npm run build

FROM maven:3.9-eclipse-temurin-21 AS build

WORKDIR /app

COPY pom.xml .

# Resolve project dependencies without fetching unrelated reporting plugins.
RUN mvn -B -ntp dependency:resolve

COPY src ./src
COPY --from=ui-build /ui/dist/ ./src/main/resources/static/hub/
COPY build-tools/GenerateHubIcons.java ./build-tools/GenerateHubIcons.java
RUN java -Djava.awt.headless=true build-tools/GenerateHubIcons.java src/main/resources/instagram/quiz-template.png src/main/resources/static/hub

# Gate deploys on the persistent caption cache and client regression tests.
RUN mvn -B -ntp clean package -Dtest=ReportBatchTest,StudioPersistenceTest,InstagramReelScheduleTest,CaptionExcerptCacheTest,YouTubeThumbnailClientTest,OpenAiFileDownloadServiceTest,InstagramQuizManualTest,QuizSlotsTest,ChannelGrowthTest,GrowthHubApiBudgetTest,GrowthHubCoordinatorTest,GrowthHubMemoryGuardTest,YoutubeCatalogServiceTest,YouTubeReportingClientStreamTest,GrowthHubTaskFeedbackTest,GrowthHubLoginControllerTest,ThumbnailStyleReferencesTest,ThumbnailAdviceTest


FROM eclipse-temurin:21-jre-jammy

RUN apt-get update \
    && apt-get install -y --no-install-recommends ffmpeg fonts-dejavu-core \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app

COPY --from=build /app/target/*.jar app.jar

EXPOSE 10000

# Small Render instance. Limit glibc arenas and return idle native pages.
ENV MALLOC_ARENA_MAX=2
# Favor startup and memory over peak JIT throughput. Keep heap headroom for media.
ENTRYPOINT ["java", "-XX:TieredStopAtLevel=1", "-XX:ReservedCodeCacheSize=64m", \
    "-XX:MinHeapFreeRatio=20", "-XX:MaxHeapFreeRatio=35", "-XX:-ShrinkHeapInSteps", \
    "-XX:TrimNativeHeapInterval=60000", "-Xms32m", "-Xmx160m", "-Xss512k", "-XX:+UseSerialGC", "-Djava.awt.headless=true", "-XX:+ExitOnOutOfMemoryError", "-jar", "/app/app.jar"]