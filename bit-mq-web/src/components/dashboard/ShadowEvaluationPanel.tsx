'use client';

import React from 'react';
import Link from 'next/link';
import {
  Activity,
  AlertTriangle,
  CheckCircle2,
  Database,
  Filter,
  RefreshCw,
  Target,
  XCircle,
} from 'lucide-react';
import { useShadowEvaluation } from '@/hooks/useShadowEvaluation';
import type { ShadowDecisionItem } from '@/lib/modules/shadow/models/response/shadowDecision.response';

interface Props {
  refreshTrigger?: number;
}

// 注释：格式化整数
// 时间：2026/12/9
// 作者：郭翰林
function formatCount(value?: number | null): string {
  return value == null ? '--' : Number(value).toLocaleString('zh-CN');
}

// 注释：格式化百分比数值（汇总接口已是百分比数值，如 1.23 表示 1.23%）
// 时间：2026/12/9
// 作者：郭翰林
function formatPctValue(value?: number | null, digits = 1): string {
  if (value == null || Number.isNaN(Number(value))) {
    return '--';
  }
  return `${Number(value).toFixed(digits)}%`;
}

// 注释：格式化方向收益比例（明细接口是比例，如 0.0123 表示 1.23%）
// 时间：2026/12/9
// 作者：郭翰林
function formatRatioPct(value?: number | null, digits = 2): string {
  if (value == null || Number.isNaN(Number(value))) {
    return '--';
  }
  const pct = Number(value) * 100;
  return `${pct >= 0 ? '+' : ''}${pct.toFixed(digits)}%`;
}

// 注释：格式化汇总接口的平均方向收益（已是百分比数值）
// 时间：2026/12/9
// 作者：郭翰林
function formatAvgPct(value?: number | null, digits = 2): string {
  if (value == null || Number.isNaN(Number(value))) {
    return '--';
  }
  const pct = Number(value);
  return `${pct >= 0 ? '+' : ''}${pct.toFixed(digits)}%`;
}

// 注释：根据收益正负返回颜色
// 时间：2026/12/9
// 作者：郭翰林
function resolveReturnClass(value?: number | null): string {
  if (value == null || Number(value) === 0) {
    return 'text-gray-400';
  }
  return Number(value) > 0 ? 'text-crypto-green' : 'text-crypto-red';
}

// 注释：根据方向准确率返回颜色（>=50% 为绿色）
// 时间：2026/12/9
// 作者：郭翰林
function resolveAccuracyClass(value?: number | null): string {
  if (value == null) {
    return 'text-gray-400';
  }
  return Number(value) >= 50 ? 'text-crypto-green' : 'text-crypto-red';
}

// 注释：格式化时间
// 时间：2026/12/9
// 作者：郭翰林
function formatTime(value?: string | null): string {
  if (!value) {
    return '--';
  }
  return value.replace('T', ' ').slice(5, 16);
}

// 注释：LLM 影子评估面板 - 是否放行 + 1h/4h/24h 方向准确率与最近明细
// 时间：2026/12/9
// 作者：郭翰林
export function ShadowEvaluationPanel({ refreshTrigger = 0 }: Props) {
  const { summary, decisions, isLoading, error, lastUpdated, handleRefresh } = useShadowEvaluation(refreshTrigger);
  const directionalCount = summary?.directionalCount ?? 0;
  const passRate =
    directionalCount > 0 && summary?.overallPassCount != null
      ? (Number(summary.overallPassCount) / directionalCount) * 100
      : null;

  // 注释：渲染顶部标题与刷新状态
  // 时间：2026/12/9
  // 作者：郭翰林
  function renderHeader() {
    return (
      <div className="flex flex-col gap-2 pb-3 border-b border-crypto-border">
        <div className="flex items-center justify-between gap-2">
          <div className="flex items-center gap-1.5 min-w-0">
            <Activity className="w-4 h-4 text-cyan-400 shrink-0" />
            <span className="text-sm font-bold text-gray-200 truncate">LLM 影子评估</span>
            <span className="hidden sm:inline text-[10px] text-crypto-muted font-mono">
              是否开单 · 1h/4h/24h 方向验证
            </span>
          </div>
          <div className="flex items-center gap-2 shrink-0">
            {directionalCount > 0 ? (
              <span className="rounded-full border border-green-800/60 bg-green-950/40 px-2 py-0.5 text-[10px] text-green-400 font-mono">
                方向性 {formatCount(directionalCount)} 条 · 已回填 24h {formatCount(summary?.evaluated24hCount)}
              </span>
            ) : (
              <span className="rounded-full border border-yellow-800/60 bg-yellow-950/30 px-2 py-0.5 text-[10px] text-yellow-400 font-mono">
                暂无方向性样本
              </span>
            )}
            <Link
              href="/shadow-history"
              className="flex items-center gap-1 rounded-md border border-crypto-border bg-[#0b0e11] px-2 py-1 text-[10px] text-gray-300 transition-colors hover:border-cyan-700 hover:text-cyan-300"
            >
              查看更多
            </Link>
            <button
              type="button"
              onClick={handleRefresh}
              disabled={isLoading}
              className="flex items-center gap-1 rounded-md border border-crypto-border bg-[#0b0e11] px-2 py-1 text-[10px] text-gray-300 transition-colors hover:border-cyan-700 hover:text-cyan-300 disabled:opacity-50"
            >
              <RefreshCw className={`w-3.5 h-3.5 ${isLoading ? 'animate-spin' : ''}`} />
              刷新
            </button>
          </div>
        </div>
        <div className="flex items-center gap-1.5 text-[10px] text-crypto-muted">
          <Filter className="w-3 h-3 shrink-0" />
          <span>只记录、不下单；收益为收盘价近似，不含止盈止损；方向准确性请同时看 1h/4h/24h</span>
          {lastUpdated ? <span className="ml-auto font-mono shrink-0">更新 {lastUpdated}</span> : null}
        </div>
      </div>
    );
  }

  // 注释：渲染单个指标卡片
  // 时间：2026/12/9
  // 作者：郭翰林
  function renderStatCard(
    label: string,
    value: React.ReactNode,
    subtitle: React.ReactNode,
    icon: React.ReactNode,
    valueClass = 'text-gray-100',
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

  // 注释：渲染 1h/4h/24h 方向准确率
  // 时间：2026/12/9
  // 作者：郭翰林
  function renderAccuracyTriplet() {
    return (
      <span className="flex flex-wrap items-baseline gap-x-2 text-sm">
        <span className={resolveAccuracyClass(summary?.accuracy1hPct)}>1h {formatPctValue(summary?.accuracy1hPct)}</span>
        <span className={resolveAccuracyClass(summary?.accuracy4hPct)}>4h {formatPctValue(summary?.accuracy4hPct)}</span>
        <span className={resolveAccuracyClass(summary?.accuracy24hPct)}>24h {formatPctValue(summary?.accuracy24hPct)}</span>
      </span>
    );
  }

  // 注释：渲染 1h/4h/24h 平均方向收益
  // 时间：2026/12/9
  // 作者：郭翰林
  function renderReturnTriplet() {
    const h1 = summary?.avgForward1hPct;
    const h4 = summary?.avgForward4hPct;
    const h24 = summary?.avgForward24hPct;
    return (
      <span className="flex flex-wrap items-baseline gap-x-2 text-sm">
        <span className={resolveReturnClass(h1)}>1h {formatAvgPct(h1)}</span>
        <span className={resolveReturnClass(h4)}>4h {formatAvgPct(h4)}</span>
        <span className={resolveReturnClass(h24)}>24h {formatAvgPct(h24)}</span>
      </span>
    );
  }

  // 注释：渲染顶部四个指标
  // 时间：2026/12/9
  // 作者：郭翰林
  function renderStatCards() {
    return (
      <div className="grid grid-cols-2 lg:grid-cols-4 gap-2.5">
        {renderStatCard(
          '方向性样本',
          `${formatCount(directionalCount)} 条`,
          `已回填 1h ${formatCount(summary?.evaluated1hCount)} · 4h ${formatCount(summary?.evaluated4hCount)} · 24h ${formatCount(summary?.evaluated24hCount)}`,
          <Database className="w-4 h-4 text-cyan-400" />,
        )}
        {renderStatCard(
          '综合放行',
          `${formatCount(summary?.overallPassCount)} 条`,
          `占方向性样本 ${formatPctValue(passRate)}`,
          <CheckCircle2 className="w-4 h-4 text-cyan-400" />,
        )}
        {renderStatCard(
          '方向准确率',
          renderAccuracyTriplet(),
          <span>
            做多 {formatPctValue(summary?.buyLongAccuracy24hPct)} · 做空 {formatPctValue(summary?.sellShortAccuracy24hPct)}（24h）
          </span>,
          <Target className="w-4 h-4 text-cyan-400" />,
        )}
        {renderStatCard(
          '平均方向收益',
          renderReturnTriplet(),
          '正=方向对，负=方向错（不含杠杆/止损）',
          <Activity className="w-4 h-4 text-cyan-400" />,
        )}
      </div>
    );
  }

  // 注释：渲染信号徽标
  // 时间：2026/12/9
  // 作者：郭翰林
  function renderSignalBadge(decision: string) {
    if (decision === 'BUY_LONG') {
      return (
        <span className="rounded border border-green-800/60 bg-green-950/40 px-1.5 py-0.5 text-[10px] font-bold text-green-400">
          做多
        </span>
      );
    }
    if (decision === 'SELL_SHORT') {
      return (
        <span className="rounded border border-red-800/60 bg-red-950/30 px-1.5 py-0.5 text-[10px] font-bold text-red-400">
          做空
        </span>
      );
    }
    return (
      <span className="rounded border border-gray-700 bg-gray-800/60 px-1.5 py-0.5 text-[10px] font-bold text-gray-400">
        观望
      </span>
    );
  }

  // 注释：渲染是否放行徽标
  // 时间：2026/12/9
  // 作者：郭翰林
  function renderPassBadge(value?: number | null, title?: string) {
    if (value === 1) {
      return (
        <span title={title} className="inline-flex items-center gap-1 text-[10px] text-crypto-green">
          <CheckCircle2 className="w-3.5 h-3.5" />
          放行
        </span>
      );
    }
    if (value === 0) {
      return (
        <span title={title} className="inline-flex items-center gap-1 text-[10px] text-crypto-red">
          <XCircle className="w-3.5 h-3.5" />
          拦截
        </span>
      );
    }
    return <span className="text-[10px] text-gray-500">--</span>;
  }

  // 注释：渲染 1h/4h/24h 方向一致性（正确数/已回填数）
  // 时间：2026/12/9
  // 作者：郭翰林
  function renderConsistencyBadge(item: ShadowDecisionItem) {
    const values = [item.correct1h, item.correct4h, item.correct24h].filter(function hasValue(v) {
      return v != null;
    });
    if (values.length === 0) {
      return <span className="text-[10px] text-gray-500">--</span>;
    }
    const correct = values.filter(function isCorrect(v) {
      return v === 1;
    }).length;
    const cls = correct === values.length ? 'text-crypto-green' : correct === 0 ? 'text-crypto-red' : 'text-yellow-400';
    return <span className={`font-mono text-[11px] ${cls}`}>{correct}/{values.length}</span>;
  }

  // 注释：渲染最近决策明细表
  // 时间：2026/12/9
  // 作者：郭翰林
  function renderDecisionTable() {
    if (decisions.length === 0) {
      return renderEmptyState();
    }
    const headers = ['时间', '币种', '信号', '置信度', '是否放行', '1h', '4h', '24h', '方向一致性', '拦截原因'];

    return (
      <div className="space-y-2">
        <div className="flex items-center justify-between">
          <span className="text-xs font-bold text-gray-300">最近决策明细</span>
          <span className="text-[10px] text-crypto-muted">
            显示最近 {decisions.length} 条 · 共 {formatCount(directionalCount)} 条方向性样本
          </span>
        </div>
        <div className="overflow-x-auto rounded-lg border border-crypto-border">
          <table className="w-full min-w-[860px] text-[11px]">
            <thead className="bg-[#0b0e11] text-crypto-muted">
              <tr>
                {headers.map(function renderHeaderCell(header) {
                  return (
                    <th key={header} className="whitespace-nowrap px-2.5 py-2 text-left font-medium">
                      {header}
                    </th>
                  );
                })}
              </tr>
            </thead>
            <tbody>
              {decisions.map(function renderDecisionRow(item: ShadowDecisionItem) {
                return (
                  <tr
                    key={item.id}
                    className={`border-t border-crypto-border/60 ${item.overallPass === 0 ? 'bg-red-950/10' : ''}`}
                  >
                    <td className="whitespace-nowrap px-2.5 py-2 font-mono text-gray-400">{formatTime(item.createTime)}</td>
                    <td className="whitespace-nowrap px-2.5 py-2 font-mono text-gray-200">{item.symbol}</td>
                    <td className="whitespace-nowrap px-2.5 py-2">{renderSignalBadge(item.decision)}</td>
                    <td className="whitespace-nowrap px-2.5 py-2 font-mono text-gray-300">{item.confidence}</td>
                    <td className="whitespace-nowrap px-2.5 py-2">
                      {renderPassBadge(item.overallPass, item.interceptReason || '')}
                    </td>
                    <td className={`whitespace-nowrap px-2.5 py-2 font-mono ${resolveReturnClass(item.forward1hPct)}`}>
                      {formatRatioPct(item.forward1hPct)}
                    </td>
                    <td className={`whitespace-nowrap px-2.5 py-2 font-mono ${resolveReturnClass(item.forward4hPct)}`}>
                      {formatRatioPct(item.forward4hPct)}
                    </td>
                    <td className={`whitespace-nowrap px-2.5 py-2 font-mono ${resolveReturnClass(item.forward24hPct)}`}>
                      {formatRatioPct(item.forward24hPct)}
                    </td>
                    <td className="whitespace-nowrap px-2.5 py-2 text-center">{renderConsistencyBadge(item)}</td>
                    <td className="max-w-[220px] truncate px-2.5 py-2 text-gray-400" title={item.interceptReason || ''}>
                      {item.interceptReason || '—'}
                    </td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      </div>
    );
  }

  // 注释：渲染空状态
  // 时间：2026/12/9
  // 作者：郭翰林
  function renderEmptyState() {
    return (
      <div className="flex flex-col items-center justify-center gap-2 rounded-lg border border-dashed border-crypto-border bg-[#0b0e11] py-8 text-center">
        <Database className="w-6 h-6 text-crypto-muted" />
        <p className="text-xs text-gray-300">影子样本积累中</p>
        <p className="max-w-md text-[11px] text-crypto-muted">
          策略运行后，每次真实 LLM 决策都会自动录制；1h/4h/24h 收益需等决策满对应时间后回填，满 24 小时的样本才算完成评估。准确率只统计 BUY/SELL 方向性决策，HOLD 不计入。
        </p>
      </div>
    );
  }

  // 注释：渲染加载状态
  // 时间：2026/12/9
  // 作者：郭翰林
  function renderLoading() {
    return (
      <div className="flex items-center gap-2 text-xs text-crypto-muted">
        <RefreshCw className="w-4 h-4 animate-spin" />
        加载影子评估数据...
      </div>
    );
  }

  // 注释：渲染错误状态
  // 时间：2026/12/9
  // 作者：郭翰林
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
      {summary ? renderStatCards() : null}
      {renderDecisionTable()}
    </section>
  );
}
