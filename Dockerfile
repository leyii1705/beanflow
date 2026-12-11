# syntax=docker/dockerfile:1
# Build context = thu muc goc cua project (pom.xml nam trong backend/, nhung lay them index.html va public/ o thu muc goc).

# ---- Stage 1: build bang Maven (Java 17, Spring Boot 3.4.4) ----
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /src
COPY backend/pom.xml backend/pom.xml
RUN mvn -f backend/pom.xml -q -B dependency:go-offline
COPY backend/src backend/src
COPY index.html index.html
COPY public public
RUN mvn -f backend/pom.xml -q -B -Dmaven.test.skip=true clean package

# ---- Stage 2: chay bang JRE 17 ----
FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /src/backend/target/beanflow-next.jar /app/app.jar
RUN mkdir -p /app/uploads/products
# Anh san pham mau (khop duong dan /uploads/products/... trong DB)
COPY seed-images/products/ /app/uploads/products/

# Mac dinh cho moi truong deploy (Render). Co the ghi de bang bien moi truong tren Render.
ENV TZ=Asia/Ho_Chi_Minh \
    LOOPBACK_ONLY=false \
    FORWARD_HEADERS_STRATEGY=framework \
    INTERNAL_QR_ENABLED=true \
    SEED_DATA=false \
    PRODUCT_IMAGES_DIRECTORY=/app/uploads/products

EXPOSE 8080
# -Xmx300m de vua 512MB RAM cua Render free; Render cap PORT, Spring doc qua server.port=${PORT:8080}.
ENTRYPOINT ["java", "-Xmx300m", "-XX:+UseSerialGC", "-Duser.timezone=Asia/Ho_Chi_Minh", "-jar", "/app/app.jar"]
