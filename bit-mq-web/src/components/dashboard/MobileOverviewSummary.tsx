'use client';

import React, { useState } from 'react';
import {
  Wallet,
  ShieldAlert,
  Play,
  Pause,
  RefreshCw,
  ChevronRight,
  Cpu,
  Sliders,
} from 'lucide-react';
import { StrategyStatusResponse } from '@/lib/modules/quant/models/response/strategyStatus.response';
import { NetWorkController } from '@/lib/axios/NetWorkController';
import { useModal } from '@/components/common/ModalContext';
import { CopyButton } from '@/components/common/CopyButton';
import type { DashboardMobileTab } from './MobileBottomNav';

interface Props {
  status: StrategyStatusResponse | null;
  mode?: 'header' | 'snapshot' | 'all';
  latestDecision?: string;
  latestConfidence?: number;
  latestReasoning?: string;
  latestTime?: string;
  onUpdateStatus?: (updater: (prev: StrategyStatusResponse | null) => StrategyStatusResponse | null) => void;
  onRefresh: () => void | Promise<void>;
  onKillSwitch: () => void | Promise<void>;
  onSwitchTab: (tab: DashboardMobileTab) => void;
  isKilling?: boolean;
}

// 注释：移动端 App 总览专属资产卡片、快捷启停条与 AI 信号摘要组件
// 时间：2026/11/28
// 作者：郭翰林
export function MobileOverviewSummary({
  status,
  mode = 'all',
  latestDecision = 'HOLD',
  latestConfidence = 0,
  latestReasoning,
  latestTime,
  onUpdateStatus,
  onRefresh,
  onKillSwitch,
  onSwitchTab,
  isKilling = false,
}: Props) {
  const modal = useModal();
  const [togglingStrategy, setTogglingStrategy] = useState(false);

  const total = status?.totalBalance ?? 0.0;
  const available = status?.availableBalance ?? 0.0;
  const pnl = status?.todayPnl ?? 0.0;
  const pnlPct = (status?.todayPnlPct ?? 0.0) * 100;
  const isProfit = pnl >= 0;
  const isRunning = status?.strategyStatus === 'RUNNING';

  // 注释：停止策略前确认是否将现存仓位交还用户自主管理
  // 时间：2026/12/03
  // 作者：郭翰林
  async function confirmStopWithPositions(): Promise<boolean> {
    const activeCount = status?.activePositionsCount ?? 0;
    if (!isRunning || activeCount <= 0) {
      return true;
    }
    return modal.confirm({
      title: '停止量化策略',
      type: 'warning',
      content: `当前仍有 ${activeCount} 笔活动持仓。停止后系统将撤销交易所止盈止损条件单，并停止自动开仓、自动止盈与自动止损，现有仓位需您自行手动管理。`,
      confirmText: '停止并自主管理',
      cancelText: '继续运行',
    });
  }

  // 注释：处理移动端快捷启停策略切换
  async function handleQuickToggleStrategy() {
    const nextRunning = !isRunning;
    // 停止且仍有持仓时，必须让用户明确知晓自动托管将被关闭
    if (!(await confirmStopWithPositions())) {
      return;
    }
    const targetStatus = nextRunning ? 'RUNNING' : 'STOPPED';
    const targetState = nextRunning ? 'SCANNING' : 'STOPPED';
    const targetDesc = nextRunning ? '动量与大模型多币种巡检中' : '策略已暂停/停止';

    if (onUpdateStatus) {
      onUpdateStatus((prev) =>
        prev
          ? {
              ...prev,
              strategyStatus: targetStatus,
              currentState: targetState,
              stateDescription: targetDesc,
            }
          : null
      );
    }

    setTogglingStrategy(true);
    try {
      if (isRunning) {
        await NetWorkController.stopStrategy();
      } else {
        await NetWorkController.startStrategy();
      }
      await onRefresh();
    } catch (e: any) {
      await modal.error('操作失败: ' + (e?.message || '未知错误'), '策略状态切换异常');
      await onRefresh();
    } finally {
      setTogglingStrategy(false);
    }
  }

  // 注释：渲染 App 钱包总览英雄卡片
  function renderAssetHeroCard() {
    return (
      <section className="rounded-2xl bg-gradient-to-br from-[#1b2029] via-[#181a20] to-[#13161c] border border-crypto-border p-4 shadow-lg space-y-3.5">
        <div className="flex items-start justify-between gap-2">
          <div>
            <div className="flex items-center gap-1.5 text-xs text-gray-400">
              <Wallet className="w-3.5 h-3.5 text-yellow-400" />
              <span>总资产估值 (USDT)</span>
            </div>
            <div className="text-2xl font-extrabold text-white font-mono tracking-tight mt-1">
              ${total.toFixed(2)}
            </div>
          </div>

          <button
            type="button"
            onClick={onKillSwitch}
            disabled={isKilling}
            className="flex items-center gap-1.5 px-3 py-1.5 rounded-xl bg-crypto-red/15 hover:bg-crypto-red/25 disabled:opacity-50 disabled:cursor-not-allowed active:scale-95 text-crypto-red border border-crypto-red/40 text-xs font-bold transition-all shrink-0"
          >
            <ShieldAlert className="w-3.5 h-3.5" />
            <span>{isKilling ? '平仓中...' : '一键急停'}</span>
          </button>
        </div>

        <div className="grid grid-cols-2 gap-2.5">
          <div className="rounded-xl bg-[#0b0e11]/60 border border-gray-800/80 px-3 py-2.5">
            <div className="text-[11px] text-gray-400">可用保证金</div>
            <div className="text-sm font-bold text-gray-100 font-mono mt-0.5">
              ${available.toFixed(2)}
            </div>
          </div>

          <div className="rounded-xl bg-[#0b0e11]/60 border border-gray-800/80 px-3 py-2.5">
            <div className="text-[11px] text-gray-400">今日累计收益</div>
            <div className={`text-sm font-bold font-mono mt-0.5 ${isProfit ? 'text-crypto-green' : 'text-crypto-red'}`}>
              {isProfit ? '+' : ''}{pnl.toFixed(2)} ({isProfit ? '+' : ''}{pnlPct.toFixed(2)}%)
            </div>
          </div>
        </div>
      </section>
    );
  }

  // 注释：渲染移动端策略快捷状态条
  function renderQuickStrategyBar() {
    return (
      <section className="rounded-2xl bg-crypto-card border border-crypto-border p-3.5 shadow-md flex items-center justify-between gap-3">
        <div
          onClick={() => onSwitchTab('strategy')}
          className="flex items-center gap-2.5 min-w-0 flex-1 cursor-pointer"
        >
          <div
            className={`w-9 h-9 rounded-xl flex items-center justify-center shrink-0 border ${
              isRunning
                ? 'bg-crypto-green/15 border-crypto-green/40 text-crypto-green'
                : 'bg-gray-800/80 border-gray-700 text-gray-400'
            }`}
          >
            <Sliders className="w-4 h-4" />
          </div>
          <div className="min-w-0">
            <div className="flex items-center gap-1.5">
              <span className="text-xs font-bold text-white">量化策略</span>
              <span
                className={`text-[10px] px-1.5 py-0.5 rounded-full font-semibold ${
                  isRunning
                    ? 'bg-crypto-green/20 text-crypto-green'
                    : 'bg-gray-800 text-gray-400'
                }`}
              >
                {isRunning ? '运行中' : '已暂停'}
              </span>
              <span className="text-[10px] font-mono text-yellow-400 bg-yellow-500/10 px-1.5 py-0.5 rounded">
                {status?.leverage ?? 5}x
              </span>
            </div>
            <div className="text-[11px] text-gray-400 truncate mt-0.5">
              {status?.stateDescription || '点击进入风控参数设置'}
            </div>
          </div>
        </div>

        <button
          type="button"
          onClick={handleQuickToggleStrategy}
          disabled={togglingStrategy}
          className={`flex items-center gap-1.5 px-3.5 py-2 rounded-xl text-xs font-bold text-white shadow transition-all shrink-0 active:scale-95 ${
            isRunning ? 'bg-crypto-red hover:bg-red-600' : 'bg-crypto-green hover:bg-emerald-600'
          }`}
        >
          {togglingStrategy ? (
            <RefreshCw className="w-3.5 h-3.5 animate-spin" />
          ) : isRunning ? (
            <Pause className="w-3.5 h-3.5" />
          ) : (
            <Play className="w-3.5 h-3.5" />
          )}
          <span>{isRunning ? '暂停' : '启动'}</span>
        </button>
      </section>
    );
  }

  // 注释：渲染最新 AI 决策快照卡片（点击直达 AI 大脑标签）
  function renderLatestAiSnapshot() {
    const isBuy = latestDecision === 'BUY_LONG';
    const isSell = latestDecision === 'SELL_SHORT';
    const trimmedReasoning = latestReasoning?.trim() || '';

    return (
      <section
        onClick={() => onSwitchTab('brain')}
        className="rounded-2xl bg-crypto-card border border-purple-900/40 p-4 shadow-md active:bg-crypto-card-hover transition-colors cursor-pointer space-y-2.5"
      >
        <div className="flex items-center justify-between gap-2">
          <div className="flex items-center gap-2 min-w-0">
            <Cpu className="w-4 h-4 text-purple-400 shrink-0" />
            <span className="text-xs font-bold text-gray-200">AI 大脑最新研判</span>
            <span
              className={`px-2 py-0.5 rounded text-[10px] font-bold font-mono ${
                isBuy
                  ? 'bg-crypto-green/20 text-crypto-green border border-crypto-green/40'
                  : isSell
                  ? 'bg-crypto-red/20 text-crypto-red border border-crypto-red/40'
                  : 'bg-yellow-500/20 text-yellow-300 border border-yellow-500/40'
              }`}
            >
              {latestDecision}
            </span>
            {latestConfidence > 0 && (
              <span className="text-[11px] font-mono font-bold text-gray-300">
                {latestConfidence}%
              </span>
            )}
          </div>

          <div className="flex items-center gap-1.5 shrink-0">
            {trimmedReasoning && (
              <CopyButton
                text={trimmedReasoning}
                label="复制"
                stopPropagation={true}
                className="!px-2 !py-0.5 !min-h-[24px]"
              />
            )}
            <span className="flex items-center gap-0.5 text-[11px] text-purple-300 font-medium shrink-0">
              <span>详情</span>
              <ChevronRight className="w-3.5 h-3.5" />
            </span>
          </div>
        </div>

        <p
          style={{ WebkitUserSelect: 'text', WebkitTouchCallout: 'default' }}
          className="text-xs text-gray-300 font-mono leading-relaxed line-clamp-2 select-text bg-[#0b0e11]/60 rounded-xl p-2.5 border border-gray-800/70"
        >
          {trimmedReasoning || (isRunning ? '量化大脑正在持续扫描盘口与多周期指标...' : '策略休眠中，启动后将自动开启实时研判')}
        </p>

        <div className="flex items-center justify-between text-[10px] text-gray-500 font-mono">
          <span>驱动: {status?.llmProvider || 'DEEPSEEK'} · {(status?.klineTimeframes || '15m,1h,4h').replace(/,/g, '+')}</span>
          <span>{latestTime || '实时'}</span>
        </div>
      </section>
    );
  }

  return (
    <div className="md:hidden space-y-3.5">
      {(mode === 'header' || mode === 'all') && (
        <>
          {renderAssetHeroCard()}
          {renderQuickStrategyBar()}
        </>
      )}
      {(mode === 'snapshot' || mode === 'all') && renderLatestAiSnapshot()}
    </div>
  );
}
