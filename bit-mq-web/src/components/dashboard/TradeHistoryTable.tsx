'use client';

import React, { useState, useEffect } from 'react';
import { History, RefreshCw, X } from 'lucide-react';
import { TradeOrderItem } from '@/lib/modules/quant/models/response/orderHistory.response';
import { NetWorkController } from '@/lib/axios/NetWorkController';
import { SymbolSearchFilter } from './SymbolSearchFilter';

interface Props {
  isPaperMode?: number;
}

// 注释：历史开仓与平仓成交订单表格
// 时间：2026/11/23
// 作者：BitQuant
export function TradeHistoryTable({ isPaperMode }: Props) {
  const [orders, setOrders] = useState<TradeOrderItem[]>([]);
  const [loading, setLoading] = useState(false);
  const [filterSymbol, setFilterSymbol] = useState('');
  const [modeFilter, setModeFilter] = useState<number | undefined>(isPaperMode);
  const [totalCount, setTotalCount] = useState(0);

  // 注释：当外层全局模式变更时，同步更新表格的模式过滤
  useEffect(() => {
    setModeFilter(isPaperMode);
  }, [isPaperMode]);

  // 注释：根据币种筛选参数及模式拉取历史订单
  // 时间：2026/11/23
  // 作者：BitQuant
  async function fetchOrders() {
    setLoading(true);
    try {
      const res = await NetWorkController.getOrderHistory({
        symbol: filterSymbol || undefined,
        isPaper: modeFilter,
        pageNo: 1,
        pageSize: 50,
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

  useEffect(() => {
    fetchOrders();
  }, [filterSymbol, modeFilter]);

  // 注释：处理币种过滤变更
  // 时间：2026/11/23
  // 作者：BitQuant
  function handleFilterSymbolChange(symbol: string) {
    setFilterSymbol(symbol);
  }

  // 注释：清除当前币种筛选
  // 时间：2026/11/23
  // 作者：BitQuant
  function handleClearFilter() {
    setFilterSymbol('');
  }

  // 注释：渲染表头与过滤栏
  // 时间：2026/11/23
  // 作者：BitQuant
  function renderHeaderBar() {
    return (
      <div className="flex flex-col sm:flex-row sm:items-center justify-between pb-3 border-b border-crypto-border gap-3">
        <div className="flex flex-wrap items-center gap-2">
          <History className="w-4 h-4 text-blue-400" />
          <span className="text-sm font-bold text-gray-200">历史订单明细</span>
          <span className="text-[11px] text-gray-400 font-mono">({totalCount} 条记录)</span>

          {/* 模式快速切换过滤 */}
          <div className="flex items-center gap-0.5 bg-[#131722] p-0.5 rounded-lg border border-crypto-border text-[11px] ml-2">
            <button
              type="button"
              onClick={() => setModeFilter(1)}
              className={`px-2 py-0.5 rounded font-medium transition-all ${
                modeFilter === 1
                  ? 'bg-amber-500/25 text-yellow-300 border border-yellow-500/40 font-bold'
                  : 'text-gray-400 hover:text-gray-200'
              }`}
            >
              模拟仓
            </button>
            <button
              type="button"
              onClick={() => setModeFilter(0)}
              className={`px-2 py-0.5 rounded font-medium transition-all ${
                modeFilter === 0
                  ? 'bg-blue-600/30 text-blue-300 border border-blue-500/50 font-bold'
                  : 'text-gray-400 hover:text-gray-200'
              }`}
            >
              实盘
            </button>
            <button
              type="button"
              onClick={() => setModeFilter(undefined)}
              className={`px-2 py-0.5 rounded font-medium transition-all ${
                modeFilter === undefined
                  ? 'bg-gray-700 text-white font-bold'
                  : 'text-gray-400 hover:text-gray-200'
              }`}
            >
              全部
            </button>
          </div>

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

        <div className="flex items-center gap-3">
          {/* 支持全量币种接口获取与关键词搜索过滤 */}
          <SymbolSearchFilter
            value={filterSymbol}
            onChange={handleFilterSymbolChange}
          />

          <button
            type="button"
            onClick={fetchOrders}
            disabled={loading}
            className="p-1 text-gray-400 hover:text-white transition-all"
            title="刷新数据"
          >
            <RefreshCw className={`w-4 h-4 ${loading ? 'animate-spin' : ''}`} />
          </button>
        </div>
      </div>
    );
  }

  // 注释：渲染订单数据表格
  // 时间：2026/11/23
  // 作者：BitQuant
  function renderOrderList() {
    if (orders.length === 0) {
      return (
        <div className="text-xs text-gray-400 text-center py-8">
          {filterSymbol ? `未检索到 ${filterSymbol} 的历史交易流水` : '暂无历史交易流水'}
        </div>
      );
    }

    return (
      <div className="overflow-x-auto mt-3">
        <table className="w-full text-left text-xs font-mono">
          <thead className="text-[11px] text-gray-400 border-b border-gray-800">
            <tr>
              <th className="pb-2">时间</th>
              <th className="pb-2">交易对</th>
              <th className="pb-2">模式</th>
              <th className="pb-2">动作/方向</th>
              <th className="pb-2">成交均价</th>
              <th className="pb-2">成交数量</th>
              <th className="pb-2">实现盈亏</th>
              <th className="pb-2">触发原因</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-gray-800/60 text-gray-300">
            {orders.map((item) => {
              const isProfit = (item.realizedPnl ?? 0) >= 0;
              const hasPnl = item.action === 'CLOSE';
              const isItemPaper = item.isPaper === 1;
              return (
                <tr key={item.id} className="hover:bg-gray-800/30">
                  <td className="py-2.5 text-gray-400">{item.createTime?.replace('T', ' ')}</td>
                  <td className="py-2.5 font-bold text-white">{item.symbol}</td>
                  <td className="py-2.5">
                    <span className={`px-1.5 py-0.5 rounded text-[10px] font-bold border ${
                      isItemPaper
                        ? 'bg-amber-900/30 text-amber-300 border-amber-700/50'
                        : 'bg-blue-900/30 text-blue-300 border-blue-700/50'
                    }`}>
                      {isItemPaper ? '模拟' : '实盘'}
                    </span>
                  </td>
                  <td className="py-2.5">
                    <span className={`px-1.5 py-0.5 rounded text-[10px] font-bold ${
                      item.action === 'OPEN' ? 'bg-blue-900/40 text-blue-300' : 'bg-purple-900/40 text-purple-300'
                    }`}>
                      {item.action === 'OPEN' ? '开仓' : '平仓'} {item.positionSide}
                    </span>
                  </td>
                  <td className="py-2.5 text-gray-200">${item.price?.toFixed(2)}</td>
                  <td className="py-2.5 text-gray-300">{item.quantity}</td>
                  <td className="py-2.5 font-bold">
                    {hasPnl ? (
                      <span className={isProfit ? 'text-crypto-green' : 'text-crypto-red'}>
                        {isProfit ? '+' : ''}{item.realizedPnl?.toFixed(2)} USDT ({isProfit ? '+' : ''}{((item.realizedPnlPct ?? 0) * 100).toFixed(2)}%)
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
            })}
          </tbody>
        </table>
      </div>
    );
  }

  return (
    <div className="bg-crypto-card border border-crypto-border rounded-xl p-5 shadow-lg">
      {renderHeaderBar()}
      {renderOrderList()}
    </div>
  );
}
