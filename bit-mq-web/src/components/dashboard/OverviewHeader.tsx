'use client';

import React from 'react';
import { ShieldAlert, Settings, Activity, Power, Wallet } from 'lucide-react';
import { StrategyStatusResponse } from '@/lib/modules/quant/models/response/strategyStatus.response';
import { NetWorkController } from '@/lib/axios/NetWorkController';
import { useModal } from '@/components/common/ModalContext';

interface Props {
  status: StrategyStatusResponse | null;
  isConnected: boolean;
  onUpdateStatus?: (updater: (prev: StrategyStatusResponse | null) => StrategyStatusResponse | null) => void;
  onOpenSettings: () => void;
  onRefresh: () => void | Promise<void>;
}

// 注释：顶部导航与核心账户资产概览
// 时间：2026/11/6
// 作者：BitQuant
export function OverviewHeader({ status, isConnected, onUpdateStatus, onOpenSettings, onRefresh }: Props) {
  const [loading, setLoading] = React.useState(false);
  const modal = useModal();

  // 注释：处理一键紧急急停与全平
  // 时间：2026/11/23
  // 作者：郭翰林
  async function handleKillSwitch() {
    const confirmed = await modal.confirm({
      title: '⚠️ 紧急急停确认',
      content: '确定要执行【紧急急停 (Kill Switch)】吗？这将以市价平掉全部活动仓位并立即终止量化策略！',
      type: 'danger',
      confirmText: '立即急停平仓',
      cancelText: '取消',
    });
    if (!confirmed) {
      return;
    }
    // 乐观立即切换急停状态
    if (onUpdateStatus) {
      onUpdateStatus((prev) =>
        prev
          ? {
              ...prev,
              strategyStatus: 'STOPPED',
              currentState: 'EMERGENCY_CLOSING',
              stateDescription: '紧急急停一键平仓中',
              activePositionsCount: 0,
            }
          : null
      );
    }
    try {
      await NetWorkController.killSwitch();
      await modal.success('紧急急停指令已下发，持仓正在平仓清算！', '急停已执行');
      await onRefresh();
    } catch (e: any) {
      await modal.error('急停失败: ' + (e?.message || '未知错误'), '操作异常');
      await onRefresh();
    }
  }

  // 注释：处理切换实盘与模拟盘模式
  // 时间：2026/11/23
  // 作者：郭翰林
  async function handleSwitchMode(targetMode: number) {
    const isCurrentPaper = status?.isPaperMode === 1;
    if ((isCurrentPaper && targetMode === 1) || (!isCurrentPaper && targetMode === 0)) {
      return;
    }
    if (targetMode === 0) {
      const confirmed = await modal.confirm({
        title: '⚠️ 切换实盘模式警告',
        content: '您即将切换为【交易所实盘交易模式】！\n系统将连接您配置的真实交易所 API 密钥，使用真实资金执行策略与下单，请务必确认！',
        type: 'danger',
        confirmText: '确认切换实盘',
        cancelText: '取消',
      });
      if (!confirmed) {
        return;
      }
    }
    // 乐观立即切换模式高亮
    if (onUpdateStatus) {
      onUpdateStatus((prev) => (prev ? { ...prev, isPaperMode: targetMode } : null));
    }
    setLoading(true);
    try {
      await NetWorkController.updateStrategyConfig({ isPaperMode: targetMode });
      await modal.success(
        targetMode === 0 ? '已切换为交易所实盘交易模式' : '已切换为模拟撮合交易模式',
        '模式切换成功'
      );
      await onRefresh();
    } catch (e: any) {
      await modal.error('切换模式失败: ' + (e?.message || '未知错误'), '切换异常');
      await onRefresh();
    } finally {
      setLoading(false);
    }
  }

  // 注释：渲染资产与盈亏指标
  function renderMetrics() {
    const total = status?.totalBalance ?? 10000.0;
    const available = status?.availableBalance ?? 10000.0;
    const pnl = status?.todayPnl ?? 0.0;
    const pnlPct = (status?.todayPnlPct ?? 0.0) * 100;
    const isProfit = pnl >= 0;

    return (
      <div className="flex flex-wrap items-center gap-6">
        <div className="flex items-center gap-2">
          <Wallet className="w-5 h-5 text-gray-400" />
          <div>
            <div className="text-xs text-gray-400">总资产估值</div>
            <div className="text-lg font-bold text-white font-mono">${total.toFixed(2)} USDT</div>
          </div>
        </div>

        <div className="border-l border-crypto-border pl-6">
          <div className="text-xs text-gray-400">可用保证金</div>
          <div className="text-lg font-bold text-gray-200 font-mono">${available.toFixed(2)}</div>
        </div>

        <div className="border-l border-crypto-border pl-6">
          <div className="text-xs text-gray-400">今日累计收益</div>
          <div className={`text-lg font-bold font-mono ${isProfit ? 'text-crypto-green' : 'text-crypto-red'}`}>
            {isProfit ? '+' : ''}{pnl.toFixed(2)} USDT ({isProfit ? '+' : ''}{pnlPct.toFixed(2)}%)
          </div>
        </div>
      </div>
    );
  }

  // 注释：渲染右侧操作按钮与模式切换分段按钮
  function renderActions() {
    const isPaper = status?.isPaperMode === 1;

    return (
      <div className="flex items-center gap-3">
        {/* 顶部实盘 / 模拟仓切换分段器 */}
        <div className="flex items-center bg-[#131722] p-1 rounded-lg border border-crypto-border shadow-inner">
          <button
            type="button"
            onClick={() => handleSwitchMode(1)}
            disabled={loading}
            className={`flex items-center gap-1.5 px-3 py-1 rounded-md text-xs font-semibold transition-all ${
              isPaper
                ? 'bg-amber-500/25 text-yellow-300 border border-yellow-500/50 shadow-sm'
                : 'text-gray-400 hover:text-gray-200'
            }`}
            title="切换为高保真模拟仓"
          >
            <span className={`w-1.5 h-1.5 rounded-full ${isPaper ? 'bg-yellow-400 animate-pulse' : 'bg-gray-500'}`} />
            模拟仓
          </button>

          <button
            type="button"
            onClick={() => handleSwitchMode(0)}
            disabled={loading}
            className={`flex items-center gap-1.5 px-3 py-1 rounded-md text-xs font-semibold transition-all ${
              !isPaper
                ? 'bg-blue-600/35 text-blue-300 border border-blue-500/60 shadow-sm'
                : 'text-gray-400 hover:text-gray-200'
            }`}
            title="切换为交易所实盘"
          >
            <span className={`w-1.5 h-1.5 rounded-full ${!isPaper ? 'bg-blue-400 animate-pulse' : 'bg-gray-500'}`} />
            {status?.activeExchange ? `交易所实盘 · ${status.activeExchange}` : '交易所实盘'}
          </button>
        </div>

        <button
          onClick={handleKillSwitch}
          className="flex items-center gap-1.5 px-3 py-1.5 bg-crypto-red hover:bg-red-600 text-white text-xs font-bold rounded shadow transition-all"
        >
          <ShieldAlert className="w-4 h-4" />
          一键急停 (Kill Switch)
        </button>

        <button
          onClick={onOpenSettings}
          className="flex items-center gap-1.5 px-3 py-1.5 bg-crypto-card hover:bg-gray-700 text-gray-200 text-xs font-medium rounded border border-crypto-border transition-all"
        >
          <Settings className="w-4 h-4" />
          系统设置
        </button>
      </div>
    );
  }

  return (
    <header className="w-full bg-crypto-card border-b border-crypto-border px-6 py-4 flex flex-col md:flex-row md:items-center justify-between gap-4">
      <div className="flex items-center gap-3">
        <div className="w-9 h-9 rounded-lg bg-yellow-500/10 border border-yellow-500/30 flex items-center justify-center">
          <span className="text-yellow-500 font-extrabold text-lg">₿</span>
        </div>
        <div>
          <div className="flex items-center gap-2">
            <h1 className="text-base font-bold text-white tracking-wide">BitQuant Brain</h1>
            <span className="text-[10px] uppercase px-1.5 py-0.5 rounded bg-gray-800 text-gray-400 border border-gray-700">v2.0</span>
            <div className="flex items-center gap-1 text-[11px] ml-1">
              <span className={`w-2 h-2 rounded-full ${isConnected ? 'bg-crypto-green animate-pulse' : 'bg-crypto-red'}`} />
              <span className="text-gray-400">{isConnected ? '实时流在线' : '重连中'}</span>
            </div>
          </div>
          <div className="text-xs text-gray-400">抗黑天鹅 · 阶梯移动止盈 · 大模型决策中枢</div>
        </div>
      </div>

      <div className="flex flex-wrap items-center gap-6 justify-between md:justify-end">
        {renderMetrics()}
        {renderActions()}
      </div>
    </header>
  );
}
