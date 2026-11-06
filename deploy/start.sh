#!/bin/bash
set -e

# ==============================================================================
# BitQuant Brain - 比特币合约智能量化交易系统 一键 Docker 启动脚本
# ==============================================================================

echo "=================================================================="
echo "🚀 正在启动 BitQuant 比特币合约智能量化交易系统 (全容器编排)..."
echo "=================================================================="

# 检查 Docker 命令
if ! command -v docker &> /dev/null; then
    echo "❌ 错误: 未检测到 Docker，请先安装 Docker Desktop 或 Docker Engine！"
    exit 1
fi

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(dirname "$SCRIPT_DIR")"

cd "$SCRIPT_DIR"

# 检查 .env 文件是否存在
if [ ! -f .env ]; then
    echo "📋 未发现 .env 文件，正在从 .env.example 生成默认环境变量配置..."
    cp .env.example .env
fi

echo "📦 正在拉取基础设施镜像并构建前后端容器 (请耐心等待初次构建)..."
docker compose up -d --build

echo ""
echo "=================================================================="
echo "🎉 BitQuant 量化交易系统一键启动成功！"
echo "=================================================================="
echo "🌐 网页端控制面板大屏: http://localhost:3300"
echo "🔌 后端 REST / WebSocket 接口: http://localhost:3301"
echo "📖 OpenAPI 接口文档 (Swagger): http://localhost:3301/swagger-ui.html"
echo "🐰 RabbitMQ 核心服务端口: 3357 | 可视化管理控制台: http://localhost:3358 (guest/guest)"
echo ""
echo "💡 提示: 您可以直接在网页端控制面板右上角【系统设置】中，在线配置币安、欧易、Bybit 密钥以及 DeepSeek/OpenAI/Claude/Gemini 大模型 API Key！"
echo "=================================================================="
