#!/bin/bash

# Redis 配置
REDIS_PORT=9056
REDIS_PASSWORD=tLHDMavg_Jl_z2Ks5T0iIPZ4

echo "========================================="
echo "  环境预检查"
echo "========================================="

# 检查 vm.overcommit_memory
OVERCOMMIT=$(cat /proc/sys/vm/overcommit_memory 2>/dev/null || echo "unknown")
if [ "$OVERCOMMIT" != "1" ]; then
  echo "警告: 宿主机 vm.overcommit_memory 未设置为 1。"
  echo "这可能导致 Redis 在低内存环境下持久化失败。"
  echo "请执行: sudo sysctl vm.overcommit_memory=1"
  echo "-----------------------------------------"
fi

echo "========================================="
echo "  一键启动 Redis"
echo "========================================="

# 停止并删除已有容器（如果存在）
echo "[1/2] 清理旧容器..."
docker stop redis 2>/dev/null
docker rm redis 2>/dev/null

# 启动 Redis
echo "[2/2] 启动 Redis..."
docker run -d \
  --name redis \
  -p ${REDIS_PORT}:6379 \
  -v bitmq_redis_data:/data \
  redis:latest \
  --appendonly yes \
  --appendfsync everysec \
  --requirepass ${REDIS_PASSWORD}

if [ $? -eq 0 ]; then
  echo "  Redis 启动成功 (端口: ${REDIS_PORT})"
else
  echo "  Redis 启动失败"
fi

echo ""
echo "========================================="
echo "  启动完成！"
echo "========================================="
echo ""
echo "服务状态:"
docker ps --filter name=redis --format "  {{.Names}}: {{.Status}}"
echo ""
echo "停止命令: docker stop redis && docker rm redis"
