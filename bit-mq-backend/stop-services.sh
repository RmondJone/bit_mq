#!/bin/bash

echo "========================================="
echo "  停止并移除 Redis"
echo "========================================="

# 停止容器
echo "[1/2] 停止容器..."
docker stop redis 2>/dev/null

if [ $? -eq 0 ]; then
  echo "  容器停止成功"
else
  echo "  无运行中的容器"
fi

# 移除容器
echo "[2/2] 移除容器..."
docker rm redis 2>/dev/null

if [ $? -eq 0 ]; then
  echo "  容器移除成功"
else
  echo "  无需移除的容器"
fi

echo ""
echo "========================================="
echo "  清理完成！"
echo "========================================="
echo ""
echo "服务状态:"
docker ps -a --filter name=redis --format "  {{.Names}}: {{.Status}}" 2>/dev/null || echo "  已无相关容器"
