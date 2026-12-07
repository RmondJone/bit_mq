'use client';

import React, { useState } from 'react';
import { useQuantTelemetry } from '@/hooks/useQuantTelemetry';
import { OverviewHeader } from '@/components/dashboard/OverviewHeader';
import { LivePositionCard } from '@/components/dashboard/LivePositionCard';
import { StrategyControlPanel } from '@/components/dashboard/StrategyControlPanel';
import { LlmBrainTerminal } from '@/components/dashboard/LlmBrainTerminal';
import { ShadowEvaluationPanel } from '@/components/dashboard/ShadowEvaluationPanel';
import { TradeHistoryTable } from '@/components/dashboard/TradeHistoryTable';
import { CostSummaryPanel } from '@/components/dashboard/CostSummaryPanel';
import { SystemSettingsModal } from '@/components/dashboard/SystemSettingsModal';
import { MobileBottomNav, DashboardMobileTab } from '@/components/dashboard/MobileBottomNav';
import { MobileOverviewSummary } from '@/components/dashboard/MobileOverviewSummary';
import { useKillSwitch } from '@/hooks/useKillSwitch';
import { useModal } from '@/components/common/ModalContext';

// 注释：量化控制面板主控制台页面
// 时间：2026/11/6
// 作者：BitQuant
export default function DashboardPage() {
  const telemetry = useQuantTelemetry();
  const modal = useModal();
  const killSwitch = useKillSwitch();
  const [settingsOpen, setSettingsOpen] = useState(false);
  const [refreshTrigger, setRefreshTrigger] = useState(0);
  const [mobileTab, setMobileTab] = useState<DashboardMobileTab>('overview');

  // 注释：手动刷新数据触发器（重新拉取最新遥测数据与历史订单）
  // 时间：2026/11/23
  // 作者：郭翰林
  async function handleManualRefresh() {
    setRefreshTrigger((prev) => prev + 1);
    await telemetry.refetch();
  }

  // 注释：处理一键紧急急停与全平（桌面顶部栏与移动端 App 总览共享）
  // 时间：2026/11/28
  // 作者：郭翰林
  async function handleKillSwitch() {
    if (killSwitch.isKilling) {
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
    telemetry.updateStatus((prev) =>
      prev
        ? {
            ...prev,
            strategyStatus: 'STOPPED',
            currentState: 'EMERGENCY_CLOSING',
            stateDescription: '紧急急停一键平仓中',
          }
        : null
    );

    const outcome = await killSwitch.execute();
    // 结果确认后立即触发一次刷新，但不阻塞结果弹窗展示
    void handleManualRefresh();

    if (outcome.type === 'closed') {
      if (outcome.failedCount > 0) {
        await modal.warning(
          outcome.message ||
            `平仓成功 ${outcome.successCount} 笔，失败 ${outcome.failedCount} 笔，请人工确认。`,
          '急停部分完成'
        );
        return;
      }
      await modal.success(outcome.message || '全部持仓已平仓，量化策略已停止。', '急停完成');
      return;
    }
    if (outcome.type === 'pending') {
      await modal.info(
        '急停指令已下发，平仓仍在处理中，请稍后在持仓列表确认最终结果。',
        '平仓处理中'
      );
      return;
    }
    await modal.error('急停失败: ' + outcome.message, '操作异常');
  }

  // 注释：切换移动端 App 底部导航标签并回到页面顶部
  function handleMobileTabChange(tab: DashboardMobileTab) {
    setMobileTab(tab);
    if (typeof window !== 'undefined') {
      window.scrollTo({ top: 0, behavior: 'smooth' });
    }
  }

  // 注释：打开配置弹窗
  function handleOpenSettings() {
    setSettingsOpen(true);
  }

  // 注释：关闭配置弹窗
  function handleCloseSettings() {
    setSettingsOpen(false);
  }

  const activePositionsCount =
    telemetry.positions.length > 0
      ? telemetry.positions.length
      : telemetry.position && telemetry.position.quantity > 0
      ? 1
      : 0;

  return (
    <div className="min-h-screen bg-[#0b0e11] text-[#eaecef] flex flex-col">
      {/* 顶部总览（移动端吸顶极简顶栏 + 桌面端完整顶栏） */}
      <OverviewHeader
        status={telemetry.status}
        isConnected={telemetry.isConnected}
        onUpdateStatus={telemetry.updateStatus}
        onOpenSettings={handleOpenSettings}
        onRefresh={handleManualRefresh}
        onKillSwitch={handleKillSwitch}
        isKilling={killSwitch.isKilling}
      />

      {/* 主工作区 */}
      <main className="flex-1 max-w-7xl w-full mx-auto px-3.5 py-4 md:p-6 space-y-4 md:space-y-6 pb-24 md:pb-6">
        {/* 移动端总览顶部：资产卡片 + 快捷策略状态条 */}
        {mobileTab === 'overview' && (
          <MobileOverviewSummary
            mode="header"
            status={telemetry.status}
            onUpdateStatus={telemetry.updateStatus}
            onRefresh={handleManualRefresh}
            onKillSwitch={handleKillSwitch}
            onSwitchTab={handleMobileTabChange}
            isKilling={killSwitch.isKilling}
          />
        )}

        {/* 实时持仓卡片 (重点展示高阶锁盈与跌破计数，支持多持仓切换) */}
        <div className={mobileTab === 'overview' ? 'block' : 'hidden md:block'}>
          <LivePositionCard
            position={telemetry.position}
            positions={telemetry.positions}
            maxPositions={telemetry.status?.maxActivePositions}
            strategyRunning={telemetry.status?.strategyStatus === 'RUNNING'}
            isLoading={!telemetry.isPositionsLoaded}
            onRefresh={handleManualRefresh}
          />
        </div>

        {/* 移动端总览底部：最新 AI 决策快照卡片 */}
        {mobileTab === 'overview' && (
          <MobileOverviewSummary
            mode="snapshot"
            status={telemetry.status}
            latestDecision={telemetry.latestLlmDecision}
            latestConfidence={telemetry.llmConfidence}
            latestReasoning={telemetry.latestLlmReasoning}
            latestTime={telemetry.latestLlmTime}
            onUpdateStatus={telemetry.updateStatus}
            onRefresh={handleManualRefresh}
            onKillSwitch={handleKillSwitch}
            onSwitchTab={handleMobileTabChange}
            isKilling={killSwitch.isKilling}
          />
        )}

        {/* 策略运行面板与大模型大脑终端并排 */}
        <div
          className={`${
            mobileTab === 'strategy' || mobileTab === 'brain' ? 'grid' : 'hidden md:grid'
          } grid-cols-1 lg:grid-cols-2 gap-4 md:gap-6`}
        >
          <div className={mobileTab === 'strategy' ? 'block' : 'hidden md:block'}>
            <StrategyControlPanel
              status={telemetry.status}
              onUpdateStatus={telemetry.updateStatus}
              onRefresh={handleManualRefresh}
            />
          </div>
          <div className={`${mobileTab === 'brain' ? 'block' : 'hidden md:block'} lg:relative min-h-0`}>
            <div className="lg:absolute lg:inset-0 flex flex-col">
              <LlmBrainTerminal
                strategyStatus={telemetry.status?.strategyStatus}
                currentProvider={telemetry.status?.llmProvider}
                klineTimeframes={telemetry.status?.klineTimeframes}
                latestDecision={telemetry.latestLlmDecision}
                latestConfidence={telemetry.llmConfidence}
                latestReasoning={telemetry.latestLlmReasoning}
                latestModelName={telemetry.latestLlmModelName}
                latestTime={telemetry.latestLlmTime}
                latestRiskWarning={telemetry.latestLlmRiskWarning}
                latestPassed={telemetry.latestLlmPassed}
                onRefresh={handleManualRefresh}
              />
            </div>
          </div>
        </div>

        {/* LLM 影子评估：真实决策的方向收益与新旧门禁对比（桌面端常驻，移动端在 AI 大脑标签下） */}
        <div className={mobileTab === 'brain' ? 'block' : 'hidden md:block'}>
          <ShadowEvaluationPanel refreshTrigger={refreshTrigger} />
        </div>

        {/* 成本与换手汇总 + 历史开仓交易记录 */}
        <div className={mobileTab === 'orders' ? 'block' : 'hidden md:block'}>
          <div className="space-y-4 md:space-y-6">
            <CostSummaryPanel refreshTrigger={refreshTrigger} />
            <TradeHistoryTable key={refreshTrigger} />
          </div>
        </div>
      </main>

      {/* 底部版权（桌面端展示，移动端留出底部导航安全区） */}
      <footer className="hidden md:block text-center py-4 text-xs text-gray-500 border-t border-crypto-border">
        BitQuant Brain © 2026 · 比特币合约智能量化交易系统 · 严格风控止盈止损 · 抗黑天鹅
      </footer>

      {/* 移动端 App 底部导航栏 */}
      <MobileBottomNav
        activeTab={mobileTab}
        onTabChange={handleMobileTabChange}
        activePositionsCount={activePositionsCount}
        isStrategyRunning={telemetry.status?.strategyStatus === 'RUNNING'}
      />

      {/* 环境变量与密钥配置弹窗 */}
      <SystemSettingsModal
        isOpen={settingsOpen}
        onClose={handleCloseSettings}
        onRefresh={handleManualRefresh}
      />
    </div>
  );
}
