'use client';

import React from 'react';
import { TrendingUp, TrendingDown } from 'lucide-react';
import { TradeOrderItem } from '@/lib/modules/quant/models/response/orderHistory.response';
import { formatAdaptivePrice } from '@/lib/utils/format';

interface Props {
  item: TradeOrderItem;
  showFee?: boolean;
}

// 注释：移动端 App 风格历史成交订单卡片组件
// 时间：2026/11/28
// 作者：郭翰林
export function OrderMobileCard({ item, showFee = false }: Props) {
  const isClose = item.action === 'CLOSE';
  const isLong = item.positionSide === 'LONG';
  const effectivePnl = item.netRealizedPnl ?? item.realizedPnl ?? 0;
  const effectivePnlPct = item.netRealizedPnlPct ?? item.realizedPnlPct ?? 0;
  const isProfit = effectivePnl >= 0;
  const resolvedEntryPrice = item.entryPrice ?? (item.action === 'OPEN' ? item.price : null);

  return (
    <div className="rounded-xl bg-gray-900/65 border border-gray-800 p-3.5 space-y-2.5 text-xs font-mono">
      {/* 顶部：币种、动作方向与盈亏 */}
      <div className="flex items-center justify-between gap-2">
        <div className="flex items-center gap-1.5 flex-wrap min-w-0">
          <span className="text-sm font-bold text-white">{item.symbol}</span>
          <span
            className={`px-1.5 py-0.5 rounded text-[10px] font-bold font-sans ${
              item.action === 'OPEN' ? 'bg-blue-900/40 text-blue-300' : 'bg-purple-900/40 text-purple-300'
            }`}
          >
            {item.action === 'OPEN' ? '开仓' : '平仓'}
          </span>
          <span
            className={`inline-flex items-center gap-0.5 px-1.5 py-0.5 rounded text-[10px] font-bold ${
              isLong
                ? 'bg-crypto-green/15 text-crypto-green border border-crypto-green/30'
                : 'bg-crypto-red/15 text-crypto-red border border-crypto-red/30'
            }`}
          >
            {isLong ? <TrendingUp className="w-2.5 h-2.5" /> : <TrendingDown className="w-2.5 h-2.5" />}
            {item.positionSide}
          </span>
          <span className="px-1.5 py-0.5 rounded text-[10px] font-sans border bg-blue-900/25 text-blue-300 border-blue-700/40">
            {item.exchangeType || '实盘'}
          </span>
        </div>

        <div className="text-right shrink-0">
          {isClose ? (
            <div className={`font-bold text-xs ${isProfit ? 'text-crypto-green' : 'text-crypto-red'}`}>
              {isProfit ? '+' : ''}{effectivePnl.toFixed(2)} U
              <span className="block text-[10px]">
                ({isProfit ? '+' : ''}{(effectivePnlPct * 100).toFixed(2)}%)
              </span>
            </div>
          ) : (
            <span className="text-[11px] text-gray-500">建仓委托</span>
          )}
        </div>
      </div>

      {/* 中部：价格与数量网格 */}
      <div className={`grid ${showFee ? 'grid-cols-2 sm:grid-cols-4' : 'grid-cols-3'} gap-2 rounded-lg bg-[#0b0e11]/60 border border-gray-800/70 p-2.5`}>
        <div>
          <div className="text-[10px] text-gray-500 font-sans">开仓均价</div>
          <div className="text-amber-300 font-semibold mt-0.5 truncate">
            {formatAdaptivePrice(resolvedEntryPrice)}
          </div>
        </div>
        <div>
          <div className="text-[10px] text-gray-500 font-sans">成交均价</div>
          <div className="text-gray-200 font-semibold mt-0.5 truncate">
            {formatAdaptivePrice(item.price)}
          </div>
        </div>
        <div>
          <div className="text-[10px] text-gray-500 font-sans">成交数量</div>
          <div className="text-gray-200 font-semibold mt-0.5 truncate">{item.quantity}</div>
        </div>
        {showFee && (
          <div>
            <div className="text-[10px] text-gray-500 font-sans">手续费</div>
            <div className="text-gray-300 font-semibold mt-0.5 truncate">
              {item.fee !== undefined && item.fee !== null ? `${Number(item.fee).toFixed(4)} U` : '--'}
            </div>
          </div>
        )}
      </div>

      {/* 底部：时间与触发原因 */}
      <div className="flex items-center justify-between gap-2 pt-0.5 text-[10px]">
        <span className="text-gray-500 truncate">{item.createTime?.replace('T', ' ')}</span>
        <span className="px-2 py-0.5 rounded bg-gray-800 text-gray-400 border border-gray-700 truncate max-w-[55%] font-sans">
          {item.triggerReason}
        </span>
      </div>
    </div>
  );
}
