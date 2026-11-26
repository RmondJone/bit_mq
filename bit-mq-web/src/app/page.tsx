'use client';

import React, { useState } from 'react';
import { useQuantTelemetry } from '@/hooks/useQuantTelemetry';
import { OverviewHeader } from '@/components/dashboard/OverviewHeader';
import { LivePositionCard } from '@/components/dashboard/LivePositionCard';
import { StrategyControlPanel } from '@/components/dashboard/StrategyControlPanel';
import { LlmBrainTerminal } from '@/components/dashboard/LlmBrainTerminal';
import { TradeHistoryTable } from '@/components/dashboard/TradeHistoryTable';
import { SystemSettingsModal } from '@/components/dashboard/SystemSettingsModal';
import { NetWorkController } from '@/lib/axios/NetWorkController';

// 注释：量化控制面板主控制台页面
// 时间：2026/11/6
// 作者：BitQuant
export default function DashboardPage() {
  const telemetry = useQuantTelemetry();
  const [settingsOpen, setSettingsOpen] = useState(false);
  const [refreshTrigger, setRefreshTrigger] = useState(0);

  // 注释：手动刷新数据触发器（重新拉取最新遥测数据与历史订单）
  // 时间：2026/11/23
  // 作者：郭翰林
  async function handleManualRefresh() {
    setRefreshTrigger((prev) => prev + 1);
    await telemetry.refetch();
  }

  // 注释：打开配置弹窗
  function handleOpenSettings() {
    setSettingsOpen(true);
  }

  // 注释：关闭配置弹窗
  function handleCloseSettings() {
    setSettingsOpen(false);
  }

  return (
    <div className="min-h-screen bg-[#0b0e11] text-[#eaecef] flex flex-col">
      {/* 顶部总览 */}
      <OverviewHeader
        status={telemetry.status}
        isConnected={telemetry.isConnected}
        onUpdateStatus={telemetry.updateStatus}
        onOpenSettings={handleOpenSettings}
        onRefresh={handleManualRefresh}
      />

      {/* 主工作区 */}
      <main className="flex-1 max-w-7xl w-full mx-auto p-4 sm:p-6 space-y-6">
        {/* 实时持仓卡片 (重点展示阶梯保盈与跌破计数，支持多持仓切换) */}
        <LivePositionCard
          position={telemetry.position}
          positions={telemetry.positions}
          maxPositions={telemetry.status?.maxActivePositions}
          onRefresh={handleManualRefresh}
        />

        {/* 策略运行面板与大模型大脑终端并排 */}
        <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
          <StrategyControlPanel
            status={telemetry.status}
            onUpdateStatus={telemetry.updateStatus}
            onRefresh={handleManualRefresh}
          />
          <div className="lg:relative min-h-0">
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

        {/* 历史开仓交易记录表格 */}
        <TradeHistoryTable key={refreshTrigger} />
      </main>

      {/* 底部版权 */}
      <footer className="text-center py-4 text-xs text-gray-500 border-t border-crypto-border">
        BitQuant Brain © 2026 · 比特币合约智能量化交易系统 · 严格风控止盈止损 · 抗黑天鹅
      </footer>

      {/* 环境变量与密钥配置弹窗 */}
      <SystemSettingsModal
        isOpen={settingsOpen}
        onClose={handleCloseSettings}
        onRefresh={handleManualRefresh}
      />
    </div>
  );
}
