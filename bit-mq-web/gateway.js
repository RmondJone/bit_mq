/**
 * BitQuant Web 容器统一反向代理与进程管理网关
 * 
 * 职责：
 * 1. 管理并守护内部 Next.js Standalone 进程 (127.0.0.1:3000)
 * 2. 统一对外监听 3300 端口（前端控制面板唯一对外暴露端口）
 * 3. 动态反向代理：
 *    - 静态页面、Next.js 路由资源 -> 内部 Next.js (127.0.0.1:3000)
 *    - REST API (/api/*) -> 后端微服务 (backend:3301)
 *    - WebSocket (/ws/*) 遥测全双工透传 -> 后端微服务 (backend:3301)
 * 4. 安全拦截：禁止外部访问 OpenAPI / Swagger 文档相关路径
 */

const http = require('http');
const net = require('net');
const { spawn } = require('child_process');

const PORT = parseInt(process.env.PORT || '3300', 10);
const INTERNAL_NEXT_PORT = 3000;
const BACKEND_HOST = process.env.BACKEND_HOST || 'backend';
const BACKEND_PORT = parseInt(process.env.BACKEND_PORT || '3301', 10);

console.log('[BitQuant Gateway] 正在启动内部 Next.js Standalone 渲染引擎...');

const nextEnv = {
  ...process.env,
  PORT: String(INTERNAL_NEXT_PORT),
  HOSTNAME: '127.0.0.1',
};

const nextProc = spawn('node', ['server.js'], {
  env: nextEnv,
  stdio: 'inherit',
});

nextProc.on('exit', (code, signal) => {
  console.log(`[BitQuant Gateway] Next.js 子进程已退出 (code: ${code}, signal: ${signal})`);
  process.exit(code || 0);
});

function handleShutdown(signal) {
  console.log(`[BitQuant Gateway] 收到 ${signal} 信号，正在平滑关闭系统...`);
  try {
    nextProc.kill(signal);
  } catch (e) {
    // ignore
  }
  process.exit(0);
}

process.on('SIGTERM', () => handleShutdown('SIGTERM'));
process.on('SIGINT', () => handleShutdown('SIGINT'));

const BLOCKED_OPENAPI_PREFIXES = [
  '/swagger-ui',
  '/v3/api-docs',
  '/swagger-resources',
  '/webjars',
  '/api/swagger-ui',
  '/api/v3/api-docs',
  '/api/swagger-resources',
];

function normalizePathname(rawUrl) {
  if (!rawUrl) return '';
  const pathOnly = rawUrl.split('?')[0].split('#')[0];
  try {
    return decodeURIComponent(pathOnly).toLowerCase();
  } catch (e) {
    return pathOnly.toLowerCase();
  }
}

function isBlockedOpenApiRoute(url) {
  const pathname = normalizePathname(url);
  if (!pathname) return false;
  return BLOCKED_OPENAPI_PREFIXES.some(
    (prefix) => pathname === prefix || pathname.startsWith(`${prefix}/`) || pathname.startsWith(`${prefix}.`)
  );
}

function isBackendHttpRoute(url) {
  if (!url) return false;
  return (
    url.startsWith('/api/') ||
    url.startsWith('/actuator')
  );
}

const server = http.createServer((req, res) => {
  if (isBlockedOpenApiRoute(req.url)) {
    res.writeHead(403, { 'Content-Type': 'application/json; charset=utf-8' });
    res.end(JSON.stringify({
      code: 403,
      message: '禁止访问: OpenAPI 接口文档已关闭对外访问',
      data: null,
    }));
    return;
  }

  const isBackend = isBackendHttpRoute(req.url);
  const targetHost = isBackend ? BACKEND_HOST : '127.0.0.1';
  const targetPort = isBackend ? BACKEND_PORT : INTERNAL_NEXT_PORT;

  const headers = { ...req.headers };
  // 维护真实的 X-Forwarded 链路标头
  headers['x-forwarded-for'] = (req.headers['x-forwarded-for'] ? req.headers['x-forwarded-for'] + ', ' : '') + (req.socket.remoteAddress || '');
  headers['x-forwarded-proto'] = headers['x-forwarded-proto'] || 'http';
  headers['x-forwarded-host'] = headers['x-forwarded-host'] || req.headers.host || '';

  const proxyReq = http.request(
    {
      hostname: targetHost,
      port: targetPort,
      path: req.url,
      method: req.method,
      headers: headers,
    },
    (proxyRes) => {
      const respHeaders = { ...proxyRes.headers };
      // 若后端重定向携带内部地址或端口，自动重写为相对路径
      if (respHeaders.location) {
        respHeaders.location = respHeaders.location.replace(/^https?:\/\/[^\/]+/, '');
      }
      res.writeHead(proxyRes.statusCode || 500, respHeaders);
      proxyRes.pipe(res, { end: true });
    }
  );

  proxyReq.on('error', (err) => {
    console.error(`[Gateway Proxy Error] ${req.method} ${req.url} -> ${targetHost}:${targetPort} 失败: ${err.message}`);
    if (!res.headersSent) {
      res.writeHead(502, { 'Content-Type': 'application/json; charset=utf-8' });
      res.end(JSON.stringify({
        code: 502,
        message: `网关代理异常: 无法连接目标服务 (${targetHost}:${targetPort})`,
        data: null,
      }));
    }
  });

  req.pipe(proxyReq, { end: true });
});

// 处理 WebSocket 与 HTTP 升级请求
server.on('upgrade', (req, clientSocket, head) => {
  if (isBlockedOpenApiRoute(req.url)) {
    clientSocket.write('HTTP/1.1 403 Forbidden\r\nConnection: close\r\n\r\n');
    clientSocket.destroy();
    return;
  }

  const isBackend = (req.url && req.url.startsWith('/ws')) || isBackendHttpRoute(req.url);
  const targetHost = isBackend ? BACKEND_HOST : '127.0.0.1';
  const targetPort = isBackend ? BACKEND_PORT : INTERNAL_NEXT_PORT;

  const backendSocket = net.connect(targetPort, targetHost, () => {
    let raw = `${req.method} ${req.url} HTTP/${req.httpVersion}\r\n`;
    for (const [key, val] of Object.entries(req.headers)) {
      if (Array.isArray(val)) {
        val.forEach((v) => (raw += `${key}: ${v}\r\n`));
      } else {
        raw += `${key}: ${val}\r\n`;
      }
    }
    raw += '\r\n';
    backendSocket.write(raw);
    if (head && head.length > 0) {
      backendSocket.write(head);
    }
    clientSocket.pipe(backendSocket);
    backendSocket.pipe(clientSocket);
  });

  backendSocket.on('error', (err) => {
    console.error(`[Gateway WS Error] 无法建立 WebSocket 连接到 ${targetHost}:${targetPort}: ${err.message}`);
    clientSocket.destroy();
  });

  clientSocket.on('error', () => {
    backendSocket.destroy();
  });
});

server.listen(PORT, '0.0.0.0', () => {
  console.log(`==================================================================`);
  console.log(`🚀 BitQuant Web 统一前端面板网关已启动，监听外部端口: 0.0.0.0:${PORT}`);
  console.log(`   - 网页大屏: 转发至内部 Next.js 引擎 (127.0.0.1:${INTERNAL_NEXT_PORT})`);
  console.log(`   - 后端 API & WS: 转发至内部服务集群 (${BACKEND_HOST}:${BACKEND_PORT})`);
  console.log(`==================================================================`);
});
