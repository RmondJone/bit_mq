import React from 'react';
import type { Metadata } from 'next';
import { LoginForm } from '@/components/auth/LoginForm';

export const metadata: Metadata = {
  title: '系统登录 - BitQuant Brain',
  description: '登录 BitQuant 比特币合约智能量化交易控制终端，支持 TOTP 2FA 双重认证与自动续签。',
};

// 注释：系统登录独立页面 (Server Component Shell)
// 时间：2026/11/26
// 作者：BitQuant
export default function LoginPage() {
  return (
    <main className="min-h-screen bg-[#0b0e11] text-[#eaecef] flex flex-col items-center justify-center p-4">
      <LoginForm />
      <footer className="mt-6 text-center text-xs text-gray-500">
        BitQuant Brain © 2026 · 全链路 JWT + 2FA 鉴权保护 · 7 天滑动自动续签
      </footer>
    </main>
  );
}
