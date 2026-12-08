FROM node:24.19.0-alpine@sha256:d32cdf619f63fe0471182d08996dd516c6275bb5fd31ae06e55a570bd9e1ad43 AS frontend
WORKDIR /build/frontend
COPY frontend/package.json frontend/package-lock.json ./
ENV PUPPETEER_SKIP_DOWNLOAD=true
RUN npm ci --no-audit --no-fund
COPY frontend/index.html frontend/*.js frontend/*.ts frontend/*.json ./
COPY frontend/public ./public
COPY frontend/src ./src
RUN npm run build && test -f dist/audio-worklet-processor.js

FROM maven:3.9.12-eclipse-temurin-17@sha256:a0603aab698040d9c94259f379ec0487da1678560748d6c7508483034033c53d AS backend
WORKDIR /build/backend
COPY backend/pom.xml ./
COPY backend/src ./src
COPY --from=frontend /build/frontend/dist /build/frontend/dist
RUN mvn -B -ntp clean package -DskipTests

FROM eclipse-temurin:17-jre-jammy@sha256:fd8fcfc0a08450cb9989b780d5c2d4e62d10d94bb7a0624e41d5431dc09fbaf9
WORKDIR /app
RUN mkdir -p /var/lib/voiceai && chown 10001:10001 /var/lib/voiceai
COPY --from=backend /build/backend/target/contact-backend-1.0.0.jar /app/app.jar
USER 10001:10001
ENV SPRING_PROFILES_ACTIVE=render PORT=10000 \
    JAVA_TOOL_OPTIONS="-Xms64m -Xmx192m -XX:+UseSerialGC -XX:ActiveProcessorCount=1 -XX:ReservedCodeCacheSize=48m" \
    MALLOC_ARENA_MAX=2
EXPOSE 10000
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
