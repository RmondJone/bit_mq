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

# 读取宿主机对外暴露端口 (默认为 3300)
WEB_PORT=$(grep -E '^WEB_PORT=' .env 2>/dev/null | cut -d '=' -f2 | tr -d ' ' || echo "3300")
WEB_PORT=${WEB_PORT:-3300}

echo ""
echo "=================================================================="
echo "🎉 BitQuant 量化交易系统一键启动成功！"
echo "=================================================================="
echo "🌐 网页端控制面板大屏: http://localhost:${WEB_PORT} (系统唯一对外暴露端口)"
echo "🔒 内部服务隔离状态: MySQL、Redis、RabbitMQ、后端 Spring Boot 已全部安全封入内部虚拟网络"
echo "🔌 后端通信链路: REST API 与 WebSocket 遥测均由前端网关统一同源反向代理"
echo "📖 OpenAPI 接口文档 (Swagger): http://localhost:${WEB_PORT}/swagger-ui.html"
echo ""
echo "💡 提示: 您可以直接在网页端控制面板右上角【系统设置】中，在线配置币安、欧易、Bybit 密钥以及 DeepSeek/OpenAI/Claude/Gemini 大模型 API Key！"
echo "🛑 如需停止运行量化交易系统，请在 deploy 目录下执行: ./stop.sh"
echo "=================================================================="
