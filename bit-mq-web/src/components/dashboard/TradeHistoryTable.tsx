'use client';

import React, { useState, useEffect } from 'react';
import Link from 'next/link';
import { History, RefreshCw, X, ExternalLink } from 'lucide-react';
import { TradeOrderItem } from '@/lib/modules/quant/models/response/orderHistory.response';
import { NetWorkController } from '@/lib/axios/NetWorkController';
import { formatAdaptivePrice } from '@/lib/utils/format';
import { SymbolSearchFilter } from './SymbolSearchFilter';
import { OrderMobileCard } from '@/components/order/OrderMobileCard';

// 注释：历史开仓与平仓成交订单表格
// 时间：2026/11/25
// 作者：BitQuant
export function TradeHistoryTable() {
  const [orders, setOrders] = useState<TradeOrderItem[]>([]);
  const [loading, setLoading] = useState(false);
  const [filterSymbol, setFilterSymbol] = useState('');
  const [totalCount, setTotalCount] = useState(0);

  // 注释：根据币种筛选参数拉取最近 20 条历史订单
  // 时间：2026/11/25
  // 作者：BitQuant
  async function fetchOrders() {
    setLoading(true);
    try {
      const res = await NetWorkController.getOrderHistory({
        symbol: filterSymbol || undefined,
        pageNo: 1,
        pageSize: 20,
      });
      if (res?.data?.list) {
        setOrders(res.data.list);
        setTotalCount(res.data.total ?? res.data.list.length);
      }
    } catch (e) {
      console.warn('获取历史订单失败:', e);
    } finally {
      setLoading(false);
    }
  }

  useEffect(function loadOrdersOnFilterChange() {
    fetchOrders();
  }, [filterSymbol]);

  // 注释：处理币种过滤变更
  function handleFilterSymbolChange(symbol: string) {
    setFilterSymbol(symbol);
  }

  // 注释：清除当前币种筛选
  function handleClearFilter() {
    setFilterSymbol('');
  }

  // 注释：渲染表头与过滤栏
  function renderHeaderBar() {
    return (
      <div className="flex flex-col sm:flex-row sm:items-center justify-between pb-3 border-b border-crypto-border gap-3">
        <div className="flex flex-wrap items-center gap-2">
          <History className="w-4 h-4 text-blue-400" />
          <span className="text-sm font-bold text-gray-200">历史订单明细</span>
          <span className="text-[11px] text-gray-400 font-mono">
            (最近 {orders.length} 条 / 共 {totalCount} 条)
          </span>

          {filterSymbol && (
            <span className="flex items-center gap-1 text-[11px] px-2 py-0.5 rounded bg-blue-900/30 text-blue-300 border border-blue-700/50">
              过滤: {filterSymbol}
              <button
                type="button"
                onClick={handleClearFilter}
                className="hover:text-white ml-0.5"
                title="清空筛选"
              >
                <X className="w-3 h-3" />
              </button>
            </span>
          )}
        </div>

        <div className="flex items-center gap-2 sm:gap-3 w-full sm:w-auto">
          <div className="flex-1 sm:flex-initial min-w-0">
            <SymbolSearchFilter
              value={filterSymbol}
              onChange={handleFilterSymbolChange}
              fullWidth
            />
          </div>

          <button
            type="button"
            onClick={fetchOrders}
            disabled={loading}
            className="p-1.5 sm:p-1 rounded-lg sm:rounded bg-gray-800/70 sm:bg-transparent text-gray-400 hover:text-white transition-all shrink-0 border border-gray-700 sm:border-0"
            title="刷新数据"
          >
            <RefreshCw className={`w-4 h-4 ${loading ? 'animate-spin' : ''}`} />
          </button>

          <Link
            href="/order-history"
            className="flex items-center gap-1 px-2.5 py-1.5 sm:py-1 rounded-lg sm:rounded bg-blue-950/60 hover:bg-blue-900/60 text-blue-300 hover:text-blue-200 border border-blue-800/70 text-xs font-semibold transition-colors group shrink-0 whitespace-nowrap"
          >
            <span>查看更多</span>
            <ExternalLink className="w-3 h-3 group-hover:translate-x-0.5 transition-transform" />
          </Link>
        </div>
      </div>
    );
  }

  // 注释：渲染单行订单记录
  function renderOrderRow(item: TradeOrderItem) {
    const effectivePnl = item.netRealizedPnl ?? item.realizedPnl ?? 0;
    const effectivePnlPct = item.netRealizedPnlPct ?? item.realizedPnlPct ?? 0;
    const isProfit = effectivePnl >= 0;
    const hasPnl = item.action === 'CLOSE';
    const resolvedEntryPrice = item.entryPrice ?? (item.action === 'OPEN' ? item.price : null);

    return (
      <tr key={item.id} className="hover:bg-gray-800/30">
        <td className="py-2.5 text-gray-400 whitespace-nowrap">{item.createTime?.replace('T', ' ')}</td>
        <td className="py-2.5 font-bold text-white whitespace-nowrap">{item.symbol}</td>
        <td className="py-2.5 whitespace-nowrap">
          <span className="px-1.5 py-0.5 rounded text-[10px] font-bold border bg-blue-900/30 text-blue-300 border-blue-700/50">
            {item.exchangeType || '实盘'}
          </span>
        </td>
        <td className="py-2.5 whitespace-nowrap">
          <span
            className={`px-1.5 py-0.5 rounded text-[10px] font-bold ${
              item.action === 'OPEN' ? 'bg-blue-900/40 text-blue-300' : 'bg-purple-900/40 text-purple-300'
            }`}
          >
            {item.action === 'OPEN' ? '开仓' : '平仓'} {item.positionSide}
          </span>
        </td>
        <td className="py-2.5 text-amber-300 font-semibold whitespace-nowrap">
          {formatAdaptivePrice(resolvedEntryPrice)}
        </td>
        <td className="py-2.5 text-gray-200 whitespace-nowrap">{formatAdaptivePrice(item.price)}</td>
        <td className="py-2.5 text-gray-300 whitespace-nowrap">{item.quantity}</td>
        <td className="py-2.5 font-bold whitespace-nowrap">
          {hasPnl ? (
            <span className={isProfit ? 'text-crypto-green' : 'text-crypto-red'}>
              {isProfit ? '+' : ''}{effectivePnl.toFixed(2)} USDT ({isProfit ? '+' : ''}
              {(effectivePnlPct * 100).toFixed(2)}%)
            </span>
          ) : (
            <span className="text-gray-400">--</span>
          )}
        </td>
        <td className="py-2.5">
          <span className="px-2 py-0.5 rounded bg-gray-800 text-gray-400 text-[10px] border border-gray-700">
            {item.triggerReason}
          </span>
        </td>
      </tr>
    );
  }

  // 注释：渲染订单数据表格（移动端 App 卡片列表 + 桌面端完整表格）
  function renderOrderList() {
    if (orders.length === 0) {
      return (
        <div className="text-xs text-gray-400 text-center py-8">
          {filterSymbol ? `未检索到 ${filterSymbol} 的历史交易流水` : '暂无历史交易流水'}
        </div>
      );
    }

    return (
      <>
        {/* 移动端 App 卡片列表 */}
        <div className="md:hidden space-y-2.5 mt-3">
          {orders.map((item) => (
            <OrderMobileCard key={item.id} item={item} />
          ))}
        </div>

        {/* 桌面端数据表格 */}
        <div className="hidden md:block overflow-x-auto mt-3">
          <table className="w-full text-left text-xs font-mono">
            <thead className="text-[11px] text-gray-400 border-b border-gray-800">
              <tr>
                <th className="pb-2 pr-3">时间</th>
                <th className="pb-2 pr-3">交易对</th>
                <th className="pb-2 pr-3">交易所</th>
                <th className="pb-2 pr-3">动作/方向</th>
                <th className="pb-2 pr-3">开仓均价</th>
                <th className="pb-2 pr-3">成交均价</th>
                <th className="pb-2 pr-3">成交数量</th>
                <th className="pb-2 pr-3">实现盈亏</th>
                <th className="pb-2">触发原因</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-gray-800/60 text-gray-300">
              {orders.map(renderOrderRow)}
            </tbody>
          </table>
        </div>
      </>
    );
  }

  return (
    <div className="bg-crypto-card border border-crypto-border rounded-2xl md:rounded-xl p-4 md:p-5 shadow-lg">
      {renderHeaderBar()}
      {renderOrderList()}
    </div>
  );
}
