import React from 'react';
import type { Metadata } from 'next';
import { SetupAccountForm } from '@/components/auth/SetupAccountForm';

export const metadata: Metadata = {
  title: '首次安全初始化 - BitQuant Brain',
  description: '设置 BitQuant 量化交易终端管理员用户名与登录密码，开启本地安全防护。',
};

// 注释：首次进入强制初始化页面 (Server Component Shell)
// 时间：2026/11/26
// 作者：BitQuant
export default function SetupPage() {
  return (
    <main className="min-h-screen bg-[#0b0e11] text-[#eaecef] flex flex-col items-center justify-center p-4">
      <SetupAccountForm />
      <footer className="mt-6 text-center text-xs text-gray-500">
        BitQuant Brain © 2026 · 单管理员安全防护模式 · 初始化后自动锁定注册入口
      </footer>
    </main>
  );
}
