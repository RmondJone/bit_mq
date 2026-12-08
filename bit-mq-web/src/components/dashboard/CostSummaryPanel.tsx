'use client';

import React from 'react';
import {
  Activity,
  AlertTriangle,
  Database,
  Percent,
  Receipt,
  RefreshCw,
  TrendingUp,
} from 'lucide-react';
import { useCostSummary } from '@/hooks/useCostSummary';
import type { CostSummaryResponse } from '@/lib/modules/quant/models/response/costSummary.response';

interface Props {
  refreshTrigger?: number;
}

// 注释：格式化 USDT 金额
// 时间：2026/12/07
// 作者：郭翰林
function formatUsdt(value?: number | null, digits = 2): string {
  if (value == null || Number.isNaN(Number(value))) {
    return '--';
  }
  return `${Number(value).toLocaleString('zh-CN', {
    minimumFractionDigits: digits,
    maximumFractionDigits: digits,
  })} U`;
}

// 注释：格式化带符号的 USDT 金额
// 时间：2026/12/07
// 作者：郭翰林
function formatSignedUsdt(value?: number | null, digits = 2): string {
  if (value == null || Number.isNaN(Number(value))) {
    return '--';
  }
  const num = Number(value);
  return `${num >= 0 ? '+' : ''}${num.toLocaleString('zh-CN', {
    minimumFractionDigits: digits,
    maximumFractionDigits: digits,
  })} U`;
}

// 注释：格式化百分比数值
// 时间：2026/12/07
// 作者：郭翰林
function formatPct(value?: number | null, digits = 1): string {
  if (value == null || Number.isNaN(Number(value))) {
    return '--';
  }
  return `${Number(value).toFixed(digits)}%`;
}

// 注释：盈亏颜色
// 时间：2026/12/07
// 作者：郭翰林
function resolvePnlClass(value?: number | null): string {
  if (value == null || Number(value) === 0) {
    return 'text-gray-400';
  }
  return Number(value) > 0 ? 'text-crypto-green' : 'text-crypto-red';
}

// 注释：成本颜色（正数支出红、负数收入绿）
// 时间：2026/12/07
// 作者：郭翰林
function resolveCostClass(value?: number | null): string {
  if (value == null || Number(value) === 0) {
    return 'text-gray-400';
  }
  return Number(value) > 0 ? 'text-crypto-red' : 'text-crypto-green';
}

// 注释：成本占毛盈亏比例的颜色
// 时间：2026/12/07
// 作者：郭翰林
function resolveCostRatioClass(value?: number | null): string {
  if (value == null) {
    return 'text-gray-400';
  }
  if (Number(value) >= 50) {
    return 'text-crypto-red';
  }
  if (Number(value) >= 20) {
    return 'text-yellow-400';
  }
  return 'text-crypto-green';
}

// 注释：成本与换手面板 - 手续费、资金费、净盈亏与成本占比
// 时间：2026/12/07
// 作者：郭翰林
export function CostSummaryPanel({ refreshTrigger = 0 }: Props) {
  const { summary, isLoading, error, lastUpdated, days, handleDaysChange, handleRefresh } =
    useCostSummary(refreshTrigger);
  const hasData = (summary?.totalClosedTrades ?? 0) > 0;
  const rangeOptions = [
    { days: 7, label: '7天' },
    { days: 30, label: '30天' },
    { days: 0, label: '全部' },
  ];

  // 注释：渲染顶部标题与刷新
  function renderHeader() {
    return (
      <div className="flex flex-col gap-2 pb-3 border-b border-crypto-border">
        <div className="flex items-center justify-between gap-2">
          <div className="flex items-center gap-1.5 min-w-0">
            <Receipt className="w-4 h-4 text-yellow-400 shrink-0" />
            <span className="text-sm font-bold text-gray-200 truncate">成本与换手</span>
            <span className="hidden sm:inline text-[10px] text-crypto-muted font-mono">
              只统计已平仓订单 · 手续费含开+平双边
            </span>
          </div>
          <div className="flex items-center gap-2 shrink-0">
            <div className="flex items-center gap-0.5 rounded-md border border-crypto-border bg-[#0b0e11] p-0.5">
              {rangeOptions.map(function renderRangeOption(option) {
                const active = days === option.days;
                return (
                  <button
                    key={option.days}
                    type="button"
                    onClick={() => handleDaysChange(option.days)}
                    className={`rounded px-1.5 py-0.5 text-[10px] font-mono transition-colors ${
                      active ? 'bg-yellow-500/15 text-yellow-400' : 'text-crypto-muted hover:text-gray-200'
                    }`}
                  >
                    {option.label}
                  </button>
                );
              })}
            </div>
            {hasData ? (
              <span className="rounded-full border border-yellow-800/60 bg-yellow-950/30 px-2 py-0.5 text-[10px] text-yellow-400 font-mono">
                平仓 {summary?.totalClosedTrades} 笔
              </span>
            ) : null}
            <button
              type="button"
              onClick={handleRefresh}
              disabled={isLoading}
              className="flex items-center gap-1 rounded-md border border-crypto-border bg-[#0b0e11] px-2 py-1 text-[10px] text-gray-300 transition-colors hover:border-yellow-700 hover:text-yellow-300 disabled:opacity-50"
            >
              <RefreshCw className={`w-3.5 h-3.5 ${isLoading ? 'animate-spin' : ''}`} />
              刷新
            </button>
          </div>
        </div>
        <div className="flex items-center gap-1.5 text-[10px] text-crypto-muted">
          <Activity className="w-3 h-3 shrink-0" />
          <span>
            {days > 0 ? `近 ${days} 天` : '全部历史'} · 净盈亏 = 毛盈亏 - 手续费 - 资金费；用于判断成本是否吃掉利润
          </span>
          {lastUpdated ? <span className="ml-auto font-mono shrink-0">更新 {lastUpdated}</span> : null}
        </div>
      </div>
    );
  }

  // 注释：渲染单个概览卡片
  function renderOverviewCard(
    label: string,
    value: string,
    subtitle: string,
    icon: React.ReactNode,
    valueClass: string,
  ) {
    return (
      <div className="rounded-lg border border-crypto-border bg-[#0b0e11] p-3">
        <div className="flex items-center justify-between text-[10px] text-crypto-muted">
          <span>{label}</span>
          {icon}
        </div>
        <div className={`mt-1 text-lg font-bold font-mono leading-tight ${valueClass}`}>{value}</div>
        <div className="mt-0.5 text-[10px] text-crypto-muted">{subtitle}</div>
      </div>
    );
  }

  // 注释：渲染顶部四个概览卡片
  function renderOverviewCards() {
    return (
      <div className="grid grid-cols-2 lg:grid-cols-4 gap-2.5">
        {renderOverviewCard(
          '净盈亏',
          formatSignedUsdt(summary?.totalNetPnl),
          '扣除手续费与资金费',
          <TrendingUp className="w-4 h-4 text-cyan-400" />,
          resolvePnlClass(summary?.totalNetPnl),
        )}
        {renderOverviewCard(
          '毛盈亏',
          formatSignedUsdt(summary?.totalGrossPnl),
          '价差盈亏，未扣成本',
          <Activity className="w-4 h-4 text-cyan-400" />,
          resolvePnlClass(summary?.totalGrossPnl),
        )}
        {renderOverviewCard(
          '手续费',
          formatUsdt(summary?.totalFee),
          '开+平双边',
          <Receipt className="w-4 h-4 text-crypto-red" />,
          'text-crypto-red',
        )}
        {renderOverviewCard(
          '资金费',
          formatSignedUsdt(summary?.totalFundingFee),
          '正=支出 / 负=收入',
          <Percent className="w-4 h-4 text-cyan-400" />,
          resolveCostClass(summary?.totalFundingFee),
        )}
      </div>
    );
  }

  // 注释：渲染成本占比与每笔指标
  function renderMetricGrid() {
    const metrics = [
      { label: '实际费率', value: formatPct(summary?.feeToNotionalPct, 3), className: 'text-gray-200', hint: '手续费 / 平仓成交额' },
      { label: '手续费/毛', value: formatPct(summary?.feeToGrossPct), className: resolveCostRatioClass(summary?.feeToGrossPct), hint: '分母为毛盈亏，毛利小时会失真' },
      { label: '资金费/毛', value: formatPct(summary?.fundingToGrossPct), className: resolveCostRatioClass(summary?.fundingToGrossPct), hint: '持仓越久越明显' },
      { label: '净/毛', value: formatPct(summary?.netToGrossPct), className: resolvePnlClass(summary?.netToGrossPct), hint: '负值表示整体亏损' },
      { label: '成交额', value: formatUsdt(summary?.totalNotional), className: 'text-gray-200', hint: '平仓成交额合计' },
      { label: '平均每笔手续费', value: formatUsdt(summary?.avgFeePerTrade), className: 'text-crypto-red', hint: '单笔往返成本' },
      { label: '平均每笔净盈亏', value: formatSignedUsdt(summary?.avgNetPnlPerTrade), className: resolvePnlClass(summary?.avgNetPnlPerTrade), hint: '成本调整后的期望' },
      { label: '胜率', value: formatPct(summary?.winRatePct), className: 'text-gray-200', hint: '已平仓订单' },
      { label: '盈亏因子', value: summary?.profitFactor == null ? '--' : `${Number(summary?.profitFactor).toFixed(2)}x`, className: 'text-gray-200', hint: '总盈利 / 总亏损' },
      { label: '平仓笔数', value: summary?.totalClosedTrades == null ? '--' : String(summary?.totalClosedTrades), className: 'text-gray-200', hint: '统计样本量' },
    ];

    return (
      <div className="grid grid-cols-2 sm:grid-cols-4 gap-2">
        {metrics.map(function renderMetric(metric) {
          return (
            <div key={metric.label} className="rounded-lg border border-crypto-border bg-[#0b0e11] px-3 py-2">
              <div className="text-[10px] text-crypto-muted">{metric.label}</div>
              <div className={`mt-0.5 text-sm font-bold font-mono ${metric.className}`}>{metric.value}</div>
              <div className="mt-0.5 text-[9px] text-crypto-muted">{metric.hint}</div>
            </div>
          );
        })}
      </div>
    );
  }

  // 注释：渲染空状态
  function renderEmptyState() {
    return (
      <div className="flex flex-col items-center justify-center gap-2 rounded-lg border border-dashed border-crypto-border bg-[#0b0e11] py-8 text-center">
        <Database className="w-6 h-6 text-crypto-muted" />
        <p className="text-xs text-gray-300">暂无已平仓订单</p>
        <p className="max-w-md text-[11px] text-crypto-muted">
          产生平仓流水后，这里会显示手续费、资金费、净盈亏和成本占比。
        </p>
      </div>
    );
  }

  // 注释：渲染加载状态
  function renderLoading() {
    return (
      <div className="flex items-center gap-2 text-xs text-crypto-muted">
        <RefreshCw className="w-4 h-4 animate-spin" />
        加载成本汇总...
      </div>
    );
  }

  // 注释：渲染错误状态
  function renderError() {
    return (
      <div className="flex items-center gap-2 rounded-lg border border-red-900/60 bg-red-950/20 px-3 py-2 text-[11px] text-red-300">
        <AlertTriangle className="w-4 h-4 shrink-0" />
        <span className="flex-1">{error}</span>
        <button
          type="button"
          onClick={handleRefresh}
          className="rounded border border-red-800/60 px-2 py-0.5 text-[10px] text-red-200 hover:bg-red-900/30"
        >
          重试
        </button>
      </div>
    );
  }

  return (
    <section className="rounded-xl border border-crypto-border bg-crypto-card p-4 md:p-5 space-y-4">
      {renderHeader()}
      {error ? renderError() : null}
      {isLoading && !summary ? renderLoading() : null}
      {summary && hasData ? (
        <>
          {renderOverviewCards()}
          {renderMetricGrid()}
        </>
      ) : null}
      {!isLoading && (!summary || !hasData) ? renderEmptyState() : null}
    </section>
  );
}
