import React from 'react';
import type { Metadata } from 'next';
import { ShadowHistoryClient } from '@/components/shadow/ShadowHistoryClient';

export const metadata: Metadata = {
  title: 'LLM 影子评估历史 - BitQuant Brain',
  description: '全量分页查看大模型影子决策历史，支持币种、方向、门禁放行状态与时间范围筛选，并回看 1h/4h/24h 方向收益。',
};

// 注释：LLM 影子评估历史全量分页独立页面 (Server Component Shell)
// 时间：2026/12/9
// 作者：郭翰林
export default function ShadowHistoryPage() {
  return (
    <main className="min-h-screen bg-[#0b0e11] text-[#eaecef]">
      <div className="max-w-7xl mx-auto p-4 sm:p-6">
        <ShadowHistoryClient />
      </div>
      <footer className="text-center py-6 text-xs text-gray-500 border-t border-crypto-border mt-8">
        BitQuant Brain © 2026 · 比特币合约智能量化交易系统 · LLM 影子评估历史
      </footer>
    </main>
  );
}
