'use client';

import React, { useState, useEffect } from 'react';
import Link from 'next/link';
import {
  History,
  Search,
  RotateCcw,
  Calendar,
  ArrowLeft,
  TrendingUp,
  TrendingDown,
} from 'lucide-react';
import { TradeOrderItem } from '@/lib/modules/quant/models/response/orderHistory.response';
import { OrderHistoryRequest } from '@/lib/modules/quant/models/request/orderHistory.request';
import { NetWorkController } from '@/lib/axios/NetWorkController';
import { formatAdaptivePrice, formatLocalDateTime } from '@/lib/utils/format';
import { SymbolSearchFilter } from '@/components/dashboard/SymbolSearchFilter';
import { DateTimeRangePicker } from '@/components/common/DateTimeRangePicker';
import { Pagination } from '@/components/common/Pagination';
import { OrderMobileCard } from '@/components/order/OrderMobileCard';

type TimePresetKey = 'all' | 'today' | '3days' | '7days' | '30days';

const TIME_PRESET_OPTIONS: Array<{ key: TimePresetKey; label: string }> = [
  { key: 'all', label: '全部' },
  { key: 'today', label: '今天' },
  { key: '3days', label: '近 3 天' },
  { key: '7days', label: '近 7 天' },
  { key: '30days', label: '近 30 天' },
];

// 注释：历史订单全量分页与多维筛选客户端交互组件
// 时间：2026/11/25
// 作者：郭翰林
export function OrderHistoryClient() {
  const [symbol, setSymbol] = useState('');
  const [action, setAction] = useState('');
  const [positionSide, setPositionSide] = useState('');
  const [startTime, setStartTime] = useState('');
  const [endTime, setEndTime] = useState('');
  const [timePreset, setTimePreset] = useState<TimePresetKey>('all');
  const [pageNo, setPageNo] = useState(1);
  const [pageSize, setPageSize] = useState(20);

  const [loading, setLoading] = useState(false);
  const [list, setList] = useState<TradeOrderItem[]>([]);
  const [total, setTotal] = useState(0);

  useEffect(function initLoad() {
    fetchData(1, 20);
  }, []);

  // 注释：加载历史订单分页数据，支持覆盖即时筛选条件
  async function fetchData(
    targetPage: number = pageNo,
    targetSize: number = pageSize,
    overrides?: {
      symbol?: string;
      action?: string;
      positionSide?: string;
      startTime?: string;
      endTime?: string;
    }
  ) {
    setLoading(true);
    try {
      const curSymbol = overrides && 'symbol' in overrides ? overrides.symbol : symbol;
      const curAction = overrides && 'action' in overrides ? overrides.action : action;
      const curPositionSide = overrides && 'positionSide' in overrides ? overrides.positionSide : positionSide;
      const curStartTime = overrides && 'startTime' in overrides ? overrides.startTime : startTime;
      const curEndTime = overrides && 'endTime' in overrides ? overrides.endTime : endTime;

      const req: OrderHistoryRequest = {
        symbol: curSymbol?.trim() || undefined,
        action: curAction?.trim() || undefined,
        positionSide: curPositionSide?.trim() || undefined,
        startTime: curStartTime?.trim() || undefined,
        endTime: curEndTime?.trim() || undefined,
        pageNo: targetPage,
        pageSize: targetSize,
      };
      const res = await NetWorkController.getOrderHistory(req);
      if (res?.data) {
        setList(res.data.list || []);
        setTotal(res.data.total || 0);
        setPageNo(res.data.pageNo || targetPage);
      }
    } catch (e) {
      console.error('获取历史订单分页列表失败:', e);
    } finally {
      setLoading(false);
    }
  }

  // 注释：处理快捷时间范围切换
  function handleTimePresetChange(preset: TimePresetKey) {
    setTimePreset(preset);
    const now = new Date();
    let startStr = '';
    let endStr = '';

    if (preset === 'today') {
      const todayStart = new Date(now.getFullYear(), now.getMonth(), now.getDate(), 0, 0, 0);
      startStr = formatLocalDateTime(todayStart);
      endStr = formatLocalDateTime(now);
    } else if (preset === '3days') {
      startStr = formatLocalDateTime(new Date(now.getTime() - 3 * 24 * 60 * 60 * 1000));
      endStr = formatLocalDateTime(now);
    } else if (preset === '7days') {
      startStr = formatLocalDateTime(new Date(now.getTime() - 7 * 24 * 60 * 60 * 1000));
      endStr = formatLocalDateTime(now);
    } else if (preset === '30days') {
      startStr = formatLocalDateTime(new Date(now.getTime() - 30 * 24 * 60 * 60 * 1000));
      endStr = formatLocalDateTime(now);
    }

    setStartTime(startStr);
    setEndTime(endStr);
    setPageNo(1);
    fetchData(1, pageSize, { startTime: startStr, endTime: endStr });
  }

  // 注释：处理币种筛选变更
  function handleSymbolChange(newSymbol: string) {
    setSymbol(newSymbol);
    setPageNo(1);
    fetchData(1, pageSize, { symbol: newSymbol });
  }

  // 注释：处理交易动作变更
  function handleActionChange(newAction: string) {
    setAction(newAction);
    setPageNo(1);
    fetchData(1, pageSize, { action: newAction });
  }

  // 注释：处理持仓方向变更
  function handlePositionSideChange(newSide: string) {
    setPositionSide(newSide);
    setPageNo(1);
    fetchData(1, pageSize, { positionSide: newSide });
  }

  // 注释：处理时间范围变更
  function handleTimeRangeChange(newStart: string, newEnd: string) {
    setStartTime(newStart);
    setEndTime(newEnd);
    setTimePreset('all');
    setPageNo(1);
    fetchData(1, pageSize, { startTime: newStart, endTime: newEnd });
  }

  // 注释：处理表单提交检索
  function handleSearch(e?: React.FormEvent) {
    if (e) e.preventDefault();
    setPageNo(1);
    fetchData(1, pageSize);
  }

  // 注释：重置所有筛选条件并重新加载
  function handleReset() {
    setSymbol('');
    setAction('');
    setPositionSide('');
    setStartTime('');
    setEndTime('');
    setTimePreset('all');
    setPageNo(1);
    setPageSize(20);
    fetchData(1, 20, { symbol: '', action: '', positionSide: '', startTime: '', endTime: '' });
  }

  // 注释：处理页码翻页
  function handlePageChange(newPage: number) {
    if (newPage < 1 || loading) return;
    setPageNo(newPage);
    fetchData(newPage, pageSize);
    if (typeof window !== 'undefined') {
      window.scrollTo({ top: 0, behavior: 'smooth' });
    }
  }

  // 注释：处理每页条数切换
  function handlePageSizeChange(newSize: number) {
    setPageSize(newSize);
    setPageNo(1);
    fetchData(1, newSize);
  }

  // 注释：渲染页面顶栏与返回入口
  function renderHeaderBar() {
    return (
      <div className="flex flex-col sm:flex-row sm:items-center justify-between pb-4 border-b border-crypto-border gap-3">
        <div className="flex items-center gap-3 flex-wrap">
          <Link
            href="/"
            className="flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-gray-800 hover:bg-gray-700 text-gray-300 hover:text-white text-xs border border-gray-700 transition-colors"
          >
            <ArrowLeft className="w-3.5 h-3.5" />
            <span>返回量化主控台</span>
          </Link>
          <div className="flex items-center gap-2">
            <History className="w-5 h-5 text-blue-400" />
            <h1 className="text-base sm:text-lg font-bold text-white">历史开仓与平仓订单明细</h1>
          </div>
        </div>

        <div className="flex items-center gap-2 text-xs text-gray-400 font-mono">
          <span>共记录订单:</span>
          <span className="font-bold text-blue-300 bg-blue-950/60 px-2 py-0.5 rounded border border-blue-800/80">
            {total} 条
          </span>
        </div>
      </div>
    );
  }

  // 注释：渲染多维条件筛选栏
  function renderFilterBar() {
    return (
      <form onSubmit={handleSearch} className="bg-crypto-card border border-crypto-border rounded-xl p-4 space-y-3">
        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-5 gap-3">
          <div>
            <label className="block text-xs text-gray-400 mb-1 font-mono">交易对币种</label>
            <SymbolSearchFilter
              value={symbol}
              onChange={handleSymbolChange}
              placeholder="全部币种流水 (ALL)"
              fullWidth
            />
          </div>

          <div>
            <label className="block text-xs text-gray-400 mb-1 font-mono">交易动作</label>
            <select
              value={action}
              onChange={(e) => handleActionChange(e.target.value)}
              className="w-full bg-[#131722] border border-crypto-border rounded px-3 py-1.5 text-xs text-white focus:outline-none focus:border-blue-500 font-mono h-[34px]"
            >
              <option value="">全部动作 (ALL)</option>
              <option value="OPEN">开仓 (OPEN)</option>
              <option value="CLOSE">平仓 (CLOSE)</option>
            </select>
          </div>

          <div>
            <label className="block text-xs text-gray-400 mb-1 font-mono">持仓方向</label>
            <select
              value={positionSide}
              onChange={(e) => handlePositionSideChange(e.target.value)}
              className="w-full bg-[#131722] border border-crypto-border rounded px-3 py-1.5 text-xs text-white focus:outline-none focus:border-blue-500 font-mono h-[34px]"
            >
              <option value="">全部方向 (ALL)</option>
              <option value="LONG">做多 (LONG)</option>
              <option value="SHORT">做空 (SHORT)</option>
            </select>
          </div>

          <div className="sm:col-span-2">
            <label className="block text-xs text-gray-400 mb-1 font-mono">成交时间范围</label>
            <DateTimeRangePicker
              startTime={startTime}
              endTime={endTime}
              onChange={handleTimeRangeChange}
              placeholder="选择起止时间范围 (全部流水)"
            />
          </div>
        </div>

        {renderFilterActions()}
      </form>
    );
  }

  // 注释：渲染快捷时间预设与筛选操作按钮
  function renderFilterActions() {
    return (
      <div className="flex flex-wrap items-center justify-between gap-3 pt-2 border-t border-gray-800">
        <div className="flex items-center gap-1.5 flex-wrap">
          <span className="text-[11px] text-gray-400 font-mono flex items-center gap-1">
            <Calendar className="w-3 h-3 text-gray-500" />
            快捷时间:
          </span>
          {TIME_PRESET_OPTIONS.map((item) => (
            <button
              key={item.key}
              type="button"
              onClick={() => handleTimePresetChange(item.key)}
              className={`px-2.5 py-1 rounded text-xs font-mono transition-colors ${
                timePreset === item.key
                  ? 'bg-blue-900/60 text-blue-200 border border-blue-500 font-bold'
                  : 'bg-gray-800 text-gray-400 hover:text-gray-200 border border-gray-700'
              }`}
            >
              {item.label}
            </button>
          ))}
        </div>

        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={handleReset}
            className="flex items-center gap-1 px-3 py-1.5 rounded bg-gray-800 hover:bg-gray-700 text-gray-300 text-xs font-medium border border-gray-700 transition-colors"
          >
            <RotateCcw className="w-3.5 h-3.5" />
            <span>重置条件</span>
          </button>
          <button
            type="submit"
            disabled={loading}
            className="flex items-center gap-1 px-4 py-1.5 rounded bg-blue-600 hover:bg-blue-500 text-white text-xs font-bold transition-colors shadow-sm disabled:opacity-50"
          >
            <Search className="w-3.5 h-3.5" />
            <span>{loading ? '检索中...' : '筛选查询'}</span>
          </button>
        </div>
      </div>
    );
  }

  // 注释：渲染单条订单表格行
  function renderOrderRow(item: TradeOrderItem) {
    const effectivePnl = item.netRealizedPnl ?? item.realizedPnl ?? 0;
    const effectivePnlPct = item.netRealizedPnlPct ?? item.realizedPnlPct ?? 0;
    const isProfit = effectivePnl >= 0;
    const isClose = item.action === 'CLOSE';
    const isLong = item.positionSide === 'LONG';
    const resolvedEntryPrice = item.entryPrice ?? (item.action === 'OPEN' ? item.price : null);

    return (
      <tr key={item.id} className="hover:bg-gray-800/35 transition-colors">
        <td className="py-3 px-3 text-gray-400 whitespace-nowrap">{item.createTime?.replace('T', ' ')}</td>
        <td className="py-3 px-3 font-bold text-white whitespace-nowrap">{item.symbol}</td>
        <td className="py-3 px-3 whitespace-nowrap">
          <span className="px-1.5 py-0.5 rounded text-[10px] font-bold border bg-blue-900/30 text-blue-300 border-blue-700/50">
            {item.exchangeType || '实盘'}
          </span>
        </td>
        <td className="py-3 px-3 whitespace-nowrap">
          <div className="inline-flex items-center gap-1.5">
            <span
              className={`px-1.5 py-0.5 rounded text-[10px] font-bold ${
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
          </div>
        </td>
        <td className="py-3 px-3 text-amber-300 font-semibold whitespace-nowrap">
          {formatAdaptivePrice(resolvedEntryPrice)}
        </td>
        <td className="py-3 px-3 text-gray-200 whitespace-nowrap">{formatAdaptivePrice(item.price)}</td>
        <td className="py-3 px-3 text-gray-300 whitespace-nowrap">{item.quantity}</td>
        <td className="py-3 px-3 text-gray-400 whitespace-nowrap">
          {item.fee !== undefined && item.fee !== null ? `${Number(item.fee).toFixed(4)} U` : '--'}
        </td>
        <td className="py-3 px-3 font-bold whitespace-nowrap">
          {isClose ? (
            <span className={isProfit ? 'text-crypto-green' : 'text-crypto-red'}>
              {isProfit ? '+' : ''}{effectivePnl.toFixed(2)} USDT ({isProfit ? '+' : ''}
              {(effectivePnlPct * 100).toFixed(2)}%)
            </span>
          ) : (
            <span className="text-gray-500">--</span>
          )}
        </td>
        <td className="py-3 px-3">
          <span className="px-2 py-0.5 rounded bg-gray-800 text-gray-400 text-[10px] border border-gray-700 whitespace-nowrap">
            {item.triggerReason}
          </span>
        </td>
      </tr>
    );
  }

  // 注释：渲染订单分页表格主体
  function renderTableContent() {
    if (loading && list.length === 0) {
      return (
        <div className="bg-crypto-card border border-crypto-border rounded-xl text-center py-16 text-gray-400 text-xs font-mono">
          <div className="animate-spin w-6 h-6 border-2 border-blue-500 border-t-transparent rounded-full mx-auto mb-3" />
          正在检索历史成交订单流水...
        </div>
      );
    }

    if (list.length === 0) {
      return (
        <div className="bg-crypto-card border border-crypto-border rounded-xl p-12 text-center text-gray-400 text-xs font-mono">
          <History className="w-10 h-10 text-gray-600 mx-auto mb-3" />
          <p>暂无符合当前筛选条件的历史订单流水</p>
          <button
            type="button"
            onClick={handleReset}
            className="mt-3 px-3 py-1 bg-gray-800 hover:bg-gray-700 text-blue-300 rounded text-xs transition-colors"
          >
            清空条件重新查看
          </button>
        </div>
      );
    }

    return (
      <div className="relative bg-crypto-card border border-crypto-border rounded-xl overflow-hidden shadow-lg">
        {loading && (
          <div className="absolute inset-0 bg-[#0b0e11]/60 backdrop-blur-[2px] flex items-center justify-center z-10">
            <div className="flex items-center gap-2 bg-[#131722]/95 border border-blue-800 px-4 py-2 rounded-lg shadow-xl text-blue-300 text-xs font-mono">
              <div className="animate-spin w-4 h-4 border-2 border-blue-400 border-t-transparent rounded-full" />
              <span>数据快速检索中...</span>
            </div>
          </div>
        )}

        {/* 移动端 App 卡片列表 */}
        <div className="md:hidden p-3 space-y-2.5">
          {list.map((item) => (
            <OrderMobileCard key={item.id} item={item} showFee />
          ))}
        </div>

        {/* 桌面端分页数据表格 */}
        <div className="hidden md:block overflow-x-auto">
          <table className="w-full text-left text-xs font-mono">
            <thead className="text-[11px] text-gray-400 bg-gray-900/70 border-b border-gray-800">
              <tr>
                <th className="py-3 px-3">时间</th>
                <th className="py-3 px-3">交易对</th>
                <th className="py-3 px-3">交易所</th>
                <th className="py-3 px-3">动作/方向</th>
                <th className="py-3 px-3">开仓均价</th>
                <th className="py-3 px-3">成交均价</th>
                <th className="py-3 px-3">成交数量</th>
                <th className="py-3 px-3">手续费</th>
                <th className="py-3 px-3">实现盈亏</th>
                <th className="py-3 px-3">触发原因</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-gray-800/60 text-gray-300">
              {list.map(renderOrderRow)}
            </tbody>
          </table>
        </div>
      </div>
    );
  }

  // 注释：渲染分页控制栏
  function renderPagination() {
    if (total === 0) return null;

    return (
      <Pagination
        pageNo={pageNo}
        pageSize={pageSize}
        total={total}
        pageSizeOptions={[10, 20, 50, 100]}
        onPageChange={handlePageChange}
        onPageSizeChange={handlePageSizeChange}
        disabled={loading}
      />
    );
  }

  return (
    <div className="space-y-5">
      {renderHeaderBar()}
      {renderFilterBar()}
      {renderTableContent()}
      {renderPagination()}
    </div>
  );
}
