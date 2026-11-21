/** @type {import('next').NextConfig} */
const nextConfig = {
  output: 'standalone',
  reactStrictMode: true,
  async rewrites() {
    // 本地开发环境 (npm run dev) 下自动反向代理到本地 Spring Boot 后端
    const backendUrl = process.env.BACKEND_INTERNAL_URL || 'http://127.0.0.1:3301';
    return [
      {
        source: '/api/:path*',
        destination: `${backendUrl}/api/:path*`,
      },
    ];
  },
};

module.exports = nextConfig;
