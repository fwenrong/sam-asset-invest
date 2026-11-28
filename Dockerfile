# SAM 后端镜像：多阶段构建（Maven 构建 → JRE 运行）
FROM eclipse-temurin:25-jdk AS build
WORKDIR /build
COPY pom.xml mvn-settings.xml ./
COPY sam-dependencies/pom.xml sam-dependencies/pom.xml
COPY sam-common/pom.xml sam-common/pom.xml
COPY sam-system/pom.xml sam-system/pom.xml
COPY sam-customer/pom.xml sam-customer/pom.xml
COPY sam-product/pom.xml sam-product/pom.xml
COPY sam-trade/pom.xml sam-trade/pom.xml
COPY sam-settlement/pom.xml sam-settlement/pom.xml
COPY sam-holding/pom.xml sam-holding/pom.xml
COPY sam-ta/pom.xml sam-ta/pom.xml
COPY sam-dividend/pom.xml sam-dividend/pom.xml
COPY sam-dashboard/pom.xml sam-dashboard/pom.xml
COPY sam-server/pom.xml sam-server/pom.xml
# 先解析依赖（利用 Docker 层缓存）
RUN mvn -s mvn-settings.xml -B -DskipTests dependency:go-offline || true
COPY sam-common/src sam-common/src
COPY sam-system/src sam-system/src
COPY sam-customer/src sam-customer/src
COPY sam-product/src sam-product/src
COPY sam-trade/src sam-trade/src
COPY sam-settlement/src sam-settlement/src
COPY sam-holding/src sam-holding/src
COPY sam-ta/src sam-ta/src
COPY sam-dividend/src sam-dividend/src
COPY sam-dashboard/src sam-dashboard/src
COPY sam-server/src sam-server/src
RUN mvn -s mvn-settings.xml -B -DskipTests package

FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --from=build /build/sam-server/target/sam-server.jar app.jar
EXPOSE 48080
ENTRYPOINT ["java", "-jar", "app.jar"]
