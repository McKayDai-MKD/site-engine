# site-engine — 统一官网引擎（Micronaut Java 17）
# 多阶段构建：maven 编译出 fat jar → temurin JRE 运行
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build
# 先只拷 pom 下载依赖，利用镜像层缓存
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
RUN mvn -q -B -DskipTests package

# 运行时：JRE 17
FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /build/target/site-engine-0.1.0.jar app.jar
# 静态文件根 + 图片源缓存目录（可被 volume 覆盖）
COPY wwwroot /app/wwwroot
RUN mkdir -p /app/wwwroot/uploads /app/wwwroot/.img-cache
EXPOSE 18080
ENTRYPOINT ["java", "-jar", "app.jar"]