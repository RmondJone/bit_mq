#!/usr/bin/env bash

set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# 优先使用 .env.deploy，不存在则回退到 .env
if [[ -f "${ROOT_DIR}/.env.deploy" ]]; then
  ENV_FILE="${ROOT_DIR}/.env.deploy"
else
  ENV_FILE="${ROOT_DIR}/.env"
fi

if [[ ! -f "${ENV_FILE}" ]]; then
  echo "未找到配置文件 ${ENV_FILE}，请先创建部署配置。"
  exit 1
fi

set -a
source "${ENV_FILE}"
set +a

# 设置默认密钥文件路径
DEPLOY_SSH_KEY="${DEPLOY_SSH_KEY:-deploy-ssh-key.pem}"
SSH_KEY_PATH="${ROOT_DIR}/${DEPLOY_SSH_KEY}"

if [[ ! -f "${SSH_KEY_PATH}" ]]; then
  echo "未找到 SSH 密钥文件：${SSH_KEY_PATH}"
  exit 1
fi

# 确保密钥权限正确
chmod 600 "${SSH_KEY_PATH}"

required_vars=(
  DEPLOY_HOST
  DEPLOY_USER
  DEPLOY_IMAGE_DIR
)

for var_name in "${required_vars[@]}"; do
  if [[ -z "${!var_name:-}" ]]; then
    echo "环境变量 ${var_name} 未配置，请检查 ${ENV_FILE}。"
    exit 1
  fi
done

DEPLOY_PORT="${DEPLOY_PORT:-22}"
DEPLOY_COMPOSE_DIR="${DEPLOY_COMPOSE_DIR:-${DEPLOY_IMAGE_DIR}}"
DEPLOY_IMAGE_REPO="${DEPLOY_IMAGE_REPO:-bit-mq-app}"
DEPLOY_SERVICE_NAME="${DEPLOY_SERVICE_NAME:-app}"

timestamp="$(date +%Y%m%d%H%M%S)"
safe_image_name="${DEPLOY_IMAGE_REPO//\//_}"
image_ref="${DEPLOY_IMAGE_REPO}:${timestamp}"
latest_image_ref="${DEPLOY_IMAGE_REPO}:latest"
archive_name="${safe_image_name}-${timestamp}.tar.gz"
local_archive_dir="${ROOT_DIR}/.tmp"
local_archive="${local_archive_dir}/${archive_name}"
remote_archive="${DEPLOY_IMAGE_DIR%/}/${archive_name}"
remote_compose_file="${DEPLOY_COMPOSE_DIR%/}/docker-compose.yml"
remote_env_file="${DEPLOY_COMPOSE_DIR%/}/.env"
deploy_succeeded="false"

cleanup() {
  if [[ "${deploy_succeeded}" == "true" ]]; then
    echo "清理本地镜像包：${local_archive_dir}"
    rm -rf "${local_archive_dir}"
  else
    echo "发布未完成，保留本地镜像包：${local_archive}"
  fi
}

trap cleanup EXIT

function run_remote_ssh() {
  local remote_command="$1"
  ssh \
    -i "${SSH_KEY_PATH}" \
    -p "${DEPLOY_PORT}" \
    -o StrictHostKeyChecking=no \
    -o UserKnownHostsFile=/dev/null \
    "${DEPLOY_USER}@${DEPLOY_HOST}" \
    "${remote_command}"
}

function run_remote_scp() {
  local source_path="$1"
  local target_path="$2"
  scp \
    -i "${SSH_KEY_PATH}" \
    -P "${DEPLOY_PORT}" \
    -o StrictHostKeyChecking=no \
    -o UserKnownHostsFile=/dev/null \
    "${source_path}" \
    "${DEPLOY_USER}@${DEPLOY_HOST}:${target_path}"
}

echo "开始构建镜像 ${image_ref} ..."
# 使用 docker compose build 可以利用 docker-compose.yml 中的 build 配置
docker compose build "${DEPLOY_SERVICE_NAME}"
# 重新打上带时间戳的标签
docker tag "${DEPLOY_IMAGE_REPO}:latest" "${image_ref}"

mkdir -p "${local_archive_dir}"

echo "导出镜像并压缩到 ${local_archive} ..."
docker save "${image_ref}" | gzip > "${local_archive}"

echo "创建远端目录 ..."
run_remote_ssh "mkdir -p '${DEPLOY_IMAGE_DIR}' '${DEPLOY_COMPOSE_DIR}'"

echo "上传镜像包到 ${DEPLOY_HOST}:${remote_archive} ..."
run_remote_scp "${local_archive}" "${remote_archive}"

echo "同步 docker-compose.yml 到 ${DEPLOY_HOST}:${remote_compose_file} ..."
run_remote_scp "${ROOT_DIR}/docker-compose.yml" "${remote_compose_file}"

# 如果存在 .env 文件，也同步过去（docker-compose 需要它）
if [[ -f "${ROOT_DIR}/.env.release" ]]; then
  echo "同步 .env.release 到 ${DEPLOY_HOST}:${remote_env_file} ..."
  run_remote_scp "${ROOT_DIR}/.env.release" "${remote_env_file}"
fi

remote_script=$(cat <<EOF
set -euo pipefail
echo "加载镜像..."
gunzip -c '${remote_archive}' | docker load
cd '${DEPLOY_COMPOSE_DIR}'
echo "启动服务..."
BITMQ_APP_IMAGE='${image_ref}' docker compose up -d --no-build '${DEPLOY_SERVICE_NAME}'
echo "清理远端压缩包..."
rm -rf '${remote_archive}'
# 可选：清理旧镜像
# docker image prune -f
EOF
)

echo "远端加载镜像并重启容器 ..."
run_remote_ssh "bash -lc $(printf '%q' "${remote_script}")"

deploy_succeeded="true"
echo "发布完成，当前线上镜像：${image_ref}"
