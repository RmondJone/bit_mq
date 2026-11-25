import React from 'react';
import type { Metadata } from 'next';
import { OrderHistoryClient } from '@/components/order/OrderHistoryClient';

export const metadata: Metadata = {
  title: '历史订单明细总览 - BitQuant Brain',
  description: '全量分页查看历史开仓与平仓成交订单明细，支持交易对币种、时间范围、动作与持仓方向多维条件筛选。',
};

// 注释：历史订单明细全量分页独立页面 (Server Component Shell)
// 时间：2026/11/25
// 作者：郭翰林
export default function OrderHistoryPage() {
  return (
    <main className="min-h-screen bg-[#0b0e11] text-[#eaecef]">
      <div className="max-w-7xl mx-auto p-4 sm:p-6">
        <OrderHistoryClient />
      </div>
      <footer className="text-center py-6 text-xs text-gray-500 border-t border-crypto-border mt-8">
        BitQuant Brain © 2026 · 比特币合约智能量化交易系统 · 历史成交订单溯源终端
      </footer>
    </main>
  );
}
