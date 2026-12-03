'use client';

import React from 'react';
import { ShieldAlert, Settings, Wallet, LogOut, User } from 'lucide-react';
import { StrategyStatusResponse } from '@/lib/modules/quant/models/response/strategyStatus.response';
import { NetWorkController } from '@/lib/axios/NetWorkController';
import { useModal } from '@/components/common/ModalContext';
import { useAuth } from '@/components/auth/AuthProvider';

interface Props {
  status: StrategyStatusResponse | null;
  isConnected: boolean;
  onUpdateStatus?: (updater: (prev: StrategyStatusResponse | null) => StrategyStatusResponse | null) => void;
  onOpenSettings: () => void;
  onRefresh: () => void | Promise<void>;
  onKillSwitch?: () => void | Promise<void>;
  isKilling?: boolean;
}

// 注释：顶部导航与核心账户资产概览
// 时间：2026/11/6
// 作者：BitQuant
export function OverviewHeader({
  status,
  isConnected,
  onUpdateStatus,
  onOpenSettings,
  onRefresh,
  onKillSwitch,
  isKilling = false,
}: Props) {
  const modal = useModal();
  const { username, logout } = useAuth();

  // 注释：处理安全退出登录
  async function handleLogoutClick() {
    const confirmed = await modal.confirm({
      title: '退出登录确认',
      content: '确定要退出当前管理员账号吗？退出后将清除浏览器缓存 Token，下次访问需重新认证。',
      type: 'warning',
      confirmText: '确认退出',
      cancelText: '取消',
    });
    if (!confirmed) {
      return;
    }
    await logout(false);
  }

  // 注释：处理一键紧急急停与全平
  // 时间：2026/11/23
  // 作者：郭翰林
  async function handleKillSwitch() {
    if (onKillSwitch) {
      await onKillSwitch();
      return;
    }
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
    if (onUpdateStatus) {
      onUpdateStatus((prev) =>
        prev
          ? {
              ...prev,
              strategyStatus: 'STOPPED',
              currentState: 'EMERGENCY_CLOSING',
              stateDescription: '紧急急停一键平仓中',
            }
          : null
      );
    }
    try {
      await NetWorkController.killSwitch();
      await modal.success('紧急急停指令已下发，持仓正在平仓清算！', '急停已执行');
      await onRefresh();
    } catch (e: any) {
      if (e?.isTimeout) {
        await modal.info('急停指令已下发，正在确认平仓结果，请稍后查看持仓状态。', '平仓处理中');
      } else {
        await modal.error('急停失败: ' + (e?.message || '未知错误'), '操作异常');
      }
      await onRefresh();
    }
  }

  // 注释：渲染资产与盈亏指标（桌面端）
  function renderMetrics() {
    const total = status?.totalBalance ?? 0.0;
    const available = status?.availableBalance ?? 0.0;
    const pnl = status?.todayPnl ?? 0.0;
    const pnlPct = (status?.todayPnlPct ?? 0.0) * 100;
    const isProfit = pnl >= 0;

    return (
      <div className="flex flex-wrap items-center gap-5 lg:gap-6">
        <div className="flex items-center gap-2">
          <Wallet className="w-5 h-5 text-gray-400" />
          <div>
            <div className="text-xs text-gray-400">总资产估值</div>
            <div className="text-lg font-bold text-white font-mono">${total.toFixed(2)} USDT</div>
          </div>
        </div>

        <div className="border-l border-crypto-border pl-5 lg:pl-6">
          <div className="text-xs text-gray-400">可用保证金</div>
          <div className="text-lg font-bold text-gray-200 font-mono">${available.toFixed(2)}</div>
        </div>

        <div className="border-l border-crypto-border pl-5 lg:pl-6">
          <div className="text-xs text-gray-400">今日累计收益</div>
          <div className={`text-lg font-bold font-mono ${isProfit ? 'text-crypto-green' : 'text-crypto-red'}`}>
            {isProfit ? '+' : ''}{pnl.toFixed(2)} USDT ({isProfit ? '+' : ''}{pnlPct.toFixed(2)}%)
          </div>
        </div>
      </div>
    );
  }

  // 注释：渲染右侧操作按钮与当前实盘交易所状态标识（桌面端）
  function renderActions() {
    return (
      <div className="flex flex-wrap items-center gap-2.5 lg:gap-3">
        <div className="flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-blue-600/20 text-blue-300 border border-blue-500/40 text-xs font-semibold">
          <span className="w-1.5 h-1.5 rounded-full bg-blue-400 animate-pulse" />
          {status?.activeExchange ? `交易所实盘 · ${status.activeExchange}` : '交易所实盘'}
        </div>

        <button
          onClick={handleKillSwitch}
          disabled={isKilling}
          className="flex items-center gap-1.5 px-3 py-1.5 bg-crypto-red hover:bg-red-600 disabled:bg-gray-700 disabled:cursor-not-allowed text-white text-xs font-bold rounded shadow transition-all"
        >
          <ShieldAlert className="w-4 h-4" />
          {isKilling ? '平仓中...' : '一键急停 (Kill Switch)'}
        </button>

        <button
          onClick={onOpenSettings}
          className="flex items-center gap-1.5 px-3 py-1.5 bg-crypto-card hover:bg-gray-700 text-gray-200 text-xs font-medium rounded border border-crypto-border transition-all"
        >
          <Settings className="w-4 h-4" />
          系统设置
        </button>

        <button
          onClick={handleLogoutClick}
          title={`当前登录: ${username || 'admin'}`}
          className="flex items-center gap-1.5 px-3 py-1.5 bg-gray-900 hover:bg-gray-800 text-gray-300 hover:text-white text-xs font-medium rounded border border-crypto-border transition-all"
        >
          <User className="w-3.5 h-3.5 text-yellow-400" />
          <span className="hidden sm:inline">{username || 'admin'}</span>
          <LogOut className="w-3.5 h-3.5 text-gray-400" />
        </button>
      </div>
    );
  }

  // 注释：渲染移动端 App 精简吸顶导航栏
  function renderMobileAppBar() {
    return (
      <div className="md:hidden sticky top-0 z-30 w-full bg-crypto-card/95 backdrop-blur-md border-b border-crypto-border px-4 py-2.5 flex items-center justify-between gap-2">
        <div className="flex items-center gap-2.5 min-w-0">
          <div className="w-8 h-8 rounded-xl bg-yellow-500/10 border border-yellow-500/30 flex items-center justify-center shrink-0">
            <span className="text-yellow-500 font-extrabold text-base">₿</span>
          </div>
          <div className="min-w-0">
            <div className="flex items-center gap-1.5">
              <h1 className="text-sm font-bold text-white tracking-wide truncate">BitQuant</h1>
              <span className="inline-flex items-center gap-1 px-1.5 py-0.5 rounded-full bg-gray-900 border border-gray-800 text-[10px] text-gray-300 shrink-0">
                <span className={`w-1.5 h-1.5 rounded-full ${isConnected ? 'bg-crypto-green animate-pulse' : 'bg-crypto-red'}`} />
                {isConnected ? '在线' : '重连'}
              </span>
            </div>
            <div className="flex items-center gap-1.5 text-[10px] text-blue-300 font-mono truncate">
              <span>{status?.activeExchange ? `${status.activeExchange} 实盘` : '实盘接入'}</span>
              <span className="text-gray-600">·</span>
              <span className="text-gray-400">{username || 'admin'}</span>
            </div>
          </div>
        </div>

        <div className="flex items-center gap-2 shrink-0">
          <button
            type="button"
            onClick={onOpenSettings}
            aria-label="系统设置"
            className="w-9 h-9 rounded-xl bg-gray-900/90 hover:bg-gray-800 active:scale-95 text-gray-200 border border-crypto-border flex items-center justify-center transition-all"
          >
            <Settings className="w-4 h-4" />
          </button>

          <button
            type="button"
            onClick={handleLogoutClick}
            aria-label="退出登录"
            title={`退出登录 (${username || 'admin'})`}
            className="w-9 h-9 rounded-xl bg-gray-900/90 hover:bg-gray-800 active:scale-95 text-gray-300 hover:text-white border border-crypto-border flex items-center justify-center transition-all"
          >
            <LogOut className="w-4 h-4" />
          </button>
        </div>
      </div>
    );
  }

  return (
    <>
      {renderMobileAppBar()}

      <header className="hidden md:flex w-full bg-crypto-card border-b border-crypto-border px-6 py-4 flex-col lg:flex-row lg:items-center justify-between gap-4">
        <div className="flex items-center gap-3">
          <div className="w-9 h-9 rounded-lg bg-yellow-500/10 border border-yellow-500/30 flex items-center justify-center shrink-0">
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
            <div className="text-xs text-gray-400">抗黑天鹅 · 高阶锁盈止盈 · 大模型决策中枢</div>
          </div>
        </div>

        <div className="flex flex-wrap items-center gap-5 lg:gap-6 justify-between lg:justify-end">
          {renderMetrics()}
          {renderActions()}
        </div>
      </header>
    </>
  );
}
