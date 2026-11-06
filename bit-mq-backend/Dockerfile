# 构建阶段
FROM gradle:8.5-jdk17 AS builder

WORKDIR /build

# 先复制依赖文件，利用 Docker 缓存
COPY build.gradle settings.gradle ./
COPY gradle gradle

# 复制源代码
COPY src src

# 构建项目（跳过测试）
RUN gradle build -x test --no-daemon

# 运行阶段
FROM eclipse-temurin:17.0.14_7-jre-alpine

# 创建非root用户和日志目录
RUN addgroup -g 1001 -S appgroup && \
    adduser -S appuser -u 1001 -G appgroup && \
    mkdir -p /var/log/applications/bitmq && \
    chown -R appuser:appgroup /var/log/applications

WORKDIR /app

# 复制构建产物
COPY --from=builder /build/build/libs/bit-mq-backend-1.0.0-SNAPSHOT.jar app.jar

# 复制配置文件
COPY --from=builder /build/src/main/resources/ ./src/main/resources/

# 设置权限
RUN chown -R appuser:appgroup /app

USER appuser

# 暴露端口
EXPOSE 9066

# 健康检查
HEALTHCHECK --interval=30s --timeout=10s --start-period=30s --retries=3 \
    CMD wget --no-verbose --tries=1 --spider http://localhost:9066/api/actuator/health || exit 1

# 启动命令
ENTRYPOINT ["java", "-jar", "-Dspring.profiles.active=docker", "app.jar"]
