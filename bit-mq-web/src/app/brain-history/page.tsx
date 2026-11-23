import React from 'react';
import type { Metadata } from 'next';
import { BrainHistoryClient } from '@/components/brain/BrainHistoryClient';

export const metadata: Metadata = {
  title: 'LLM 量化决策推演历史 - BitQuant Brain',
  description: '全量分页查看大模型量化决策推演历史，支持币种、时间范围、决策结果多维条件查询与思维链溯源',
};

// 注释：LLM 量化决策历史全量分页独立页面 (Server Component Shell)
// 时间：2026/11/23
// 作者：郭翰林
export default function BrainHistoryPage() {
  return (
    <main className="min-h-screen bg-[#0b0e11] text-[#eaecef]">
      <div className="max-w-7xl mx-auto p-4 sm:p-6">
        <BrainHistoryClient />
      </div>
      <footer className="text-center py-6 text-xs text-gray-500 border-t border-crypto-border mt-8">
        BitQuant Brain © 2026 · 比特币合约智能量化交易系统 · LLM 决策思维链溯源终端
      </footer>
    </main>
  );
}
