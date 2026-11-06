'use client';

import React, { useState, useEffect } from 'react';
import { History, RefreshCw, Filter } from 'lucide-react';
import { TradeOrderItem } from '@/lib/modules/quant/models/response/orderHistory.response';
import { NetWorkController } from '@/lib/axios/NetWorkController';

// 注释：历史开仓与平仓成交订单表格
// 时间：2026/11/6
// 作者：BitQuant
export function TradeHistoryTable() {
  const [orders, setOrders] = useState<TradeOrderItem[]>([]);
  const [loading, setLoading] = useState(false);
  const [filterSymbol, setFilterSymbol] = useState('');

  useEffect(() => {
    fetchOrders();
  }, [filterSymbol]);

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
      }
    } catch (e) {
      console.warn('获取历史订单失败:', e);
    } finally {
      setLoading(false);
    }
  }

  // 注释：渲染表头与过滤栏
  function renderHeaderBar() {
    return (
      <div className="flex items-center justify-between pb-3 border-b border-crypto-border">
        <div className="flex items-center gap-2">
          <History className="w-4 h-4 text-blue-400" />
          <span className="text-sm font-bold text-gray-200">历史开仓与平仓订单明细</span>
        </div>

        <div className="flex items-center gap-3">
          <div className="flex items-center gap-1.5 text-xs text-gray-400 bg-gray-900 px-2 py-1 rounded border border-gray-700">
            <Filter className="w-3.5 h-3.5" />
            <select
              value={filterSymbol}
              onChange={(e) => setFilterSymbol(e.target.value)}
              className="bg-transparent text-gray-200 focus:outline-none"
            >
              <option value="">全部币种</option>
              <option value="BTCUSDT">BTCUSDT</option>
              <option value="ETHUSDT">ETHUSDT</option>
              <option value="SOLUSDT">SOLUSDT</option>
            </select>
          </div>

          <button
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
  function renderOrderList() {
    if (orders.length === 0) {
      return <div className="text-xs text-gray-400 text-center py-8">暂无历史交易流水</div>;
    }

    return (
      <div className="overflow-x-auto mt-3">
        <table className="w-full text-left text-xs font-mono">
          <thead className="text-[11px] text-gray-400 border-b border-gray-800">
            <tr>
              <th className="pb-2">时间</th>
              <th className="pb-2">交易对</th>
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
              return (
                <tr key={item.id} className="hover:bg-gray-800/30">
                  <td className="py-2.5 text-gray-400">{item.createTime?.replace('T', ' ')}</td>
                  <td className="py-2.5 font-bold text-white">{item.symbol}</td>
                  <td className="py-2.5">
                    <span className={`px-1.5 py-0.5 rounded text-[10px] font-bold ${item.action === 'OPEN' ? 'bg-blue-900/40 text-blue-300' : 'bg-purple-900/40 text-purple-300'}`}>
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
