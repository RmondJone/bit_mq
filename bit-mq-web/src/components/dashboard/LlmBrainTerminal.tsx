'use client';

import React, { useState, useEffect } from 'react';
import Link from 'next/link';
import { Cpu, AlertOctagon, Activity, Layers, ExternalLink } from 'lucide-react';
import { LlmDecisionLogItem } from '@/lib/modules/quant/models/response/llmDecision.response';
import { NetWorkController } from '@/lib/axios/NetWorkController';

interface Props {
  strategyStatus?: string;
  currentProvider?: string;
  klineTimeframes?: string;
  latestDecision?: string;
  latestConfidence?: number;
  latestReasoning?: string;
  latestModelName?: string;
  latestTime?: string;
  latestRiskWarning?: string;
  latestPassed?: number;
  onRefresh: () => void;
}

// 注释：大模型量化决策思维终端 - 实时展示决策原因与占用驱动模型
// 时间：2026/11/23
// 作者：郭翰林
export function LlmBrainTerminal({
  strategyStatus = 'STOPPED',
  currentProvider = 'DEEPSEEK',
  klineTimeframes = '15m,1h,4h',
  latestDecision = 'HOLD',
  latestConfidence = 75,
  latestReasoning,
  latestModelName,
  latestTime,
  latestRiskWarning,
  latestPassed = 1,
  onRefresh,
}: Props) {
  const isRunning = strategyStatus === 'RUNNING';
  const [logs, setLogs] = useState<LlmDecisionLogItem[]>([]);

  // 本地实时决策状态，支持 WebSocket 遥测与轮询自动回填
  const [activeDecision, setActiveDecision] = useState({
    decision: latestDecision,
    confidence: latestConfidence,
    reasoning:
      latestReasoning ||
      (isRunning
        ? '量化大脑自主感知市场行情中，正在对盘口进行连续推演...'
        : '策略未启动，大模型推演处于休眠防守状态。启动策略后将自动进行盘口实时研判。'),
    modelName: latestModelName || 'Autonomous-Quant-Engine',
    time: latestTime || '实时',
    riskWarning: latestRiskWarning || '',
    passed: latestPassed,
  });

  useEffect(() => {
    fetchHistory();
    if (!isRunning) {
      return;
    }
    // 仅在策略运行中启动 5 秒静默轮询，策略停止后立即关闭轮询
    const timer = setInterval(function silentPoll() {
      fetchHistory();
    }, 5000);
    return function cleanup() {
      clearInterval(timer);
    };
  }, [isRunning]);

  useEffect(() => {
    if (latestReasoning) {
      setActiveDecision({
        decision: latestDecision,
        confidence: latestConfidence,
        reasoning: latestReasoning,
        modelName: latestModelName || 'Autonomous-Quant-Engine',
        time: latestTime || '实时',
        riskWarning: latestRiskWarning || '',
        passed: latestPassed,
      });
    }
  }, [latestDecision, latestConfidence, latestReasoning, latestModelName, latestTime, latestRiskWarning, latestPassed]);

  // 注释：获取历史推演日志
  async function fetchHistory() {
    try {
      const res = await NetWorkController.getLlmDecisionHistory();
      if (res?.data?.list && res.data.list.length > 0) {
        setLogs(res.data.list.slice(0, 10));
        // 若外部未传入 reasoning，则用日志首条回填当前实时卡片
        const first = res.data.list[0];
        setActiveDecision((prev) => ({
          decision: first.decision || prev.decision,
          confidence: first.confidence ?? prev.confidence,
          reasoning: first.reasoning || prev.reasoning,
          modelName: first.modelName || prev.modelName,
          time: first.createTime?.replace('T', ' ') || prev.time,
          riskWarning: first.riskWarning || prev.riskWarning,
          passed: first.passedRiskGuard ?? prev.passed,
        }));
      }
    } catch (e) {
      console.warn('获取大模型决策日志失败:', e);
    }
  }

  // 注释：渲染头部与当前占用的模型标签
  function renderHeader() {
    const isDual = currentProvider.includes(',');
    const providerList = currentProvider.split(',').map((s) => s.trim()).filter(Boolean);

    return (
      <div className="flex flex-col sm:flex-row sm:items-center justify-between pb-3 border-b border-crypto-border gap-2">
        <div className="flex items-center gap-2 flex-wrap min-w-0">
          <div className="flex items-center gap-1.5 flex-shrink-0">
            <Cpu className="w-4 h-4 text-purple-400" />
            <span className="text-sm font-bold text-gray-200">LLM 量化决策大脑终端</span>
          </div>

          {/* 展示当前占用的模型驱动标识 */}
          <div className="flex items-center gap-1 flex-wrap">
            <span className="text-[10px] text-gray-400 whitespace-nowrap">驱动占用:</span>
            {providerList.map((p) => (
              <span
                key={p}
                className="px-2 py-0.5 rounded text-[11px] font-mono font-bold bg-purple-900/60 border border-purple-500/50 text-purple-300 shadow-sm whitespace-nowrap"
              >
                {p}
              </span>
            ))}
            {isDual ? (
              <span className="px-1.5 py-0.5 rounded text-[10px] bg-blue-950 text-blue-300 border border-blue-800 font-semibold flex items-center gap-1 whitespace-nowrap">
                <Layers className="w-2.5 h-2.5" />
                双LLM交叉验证
              </span>
            ) : (
              <span className="px-1.5 py-0.5 rounded text-[10px] bg-gray-800 text-gray-400 border border-gray-700 whitespace-nowrap">
                单模型驱动
              </span>
            )}
            <span className="px-1.5 py-0.5 rounded text-[10px] bg-purple-950/70 text-purple-200 border border-purple-700/60 font-mono whitespace-nowrap">
              K线: {(klineTimeframes || '15m,1h,4h').replace(/,/g, '+')}
            </span>
          </div>
        </div>

        <div className="flex items-center gap-2 flex-shrink-0 whitespace-nowrap">
          {isRunning ? (
            <div className="flex items-center gap-1 text-[11px] text-green-400 font-mono whitespace-nowrap flex-shrink-0">
              <span className="relative flex h-2 w-2">
                <span className="animate-ping absolute inline-flex h-full w-full rounded-full bg-green-400 opacity-75" />
                <span className="relative inline-flex rounded-full h-2 w-2 bg-green-500" />
              </span>
              <span className="whitespace-nowrap">自主推演运行中</span>
            </div>
          ) : (
            <div className="flex items-center gap-1 text-[11px] text-gray-400 font-mono whitespace-nowrap flex-shrink-0">
              <span className="relative flex h-2 w-2">
                <span className="relative inline-flex rounded-full h-2 w-2 bg-gray-500" />
              </span>
              <span className="whitespace-nowrap">推演已休眠 (策略未启动)</span>
            </div>
          )}
        </div>
      </div>
    );
  }

  // 注释：渲染实时大模型决策与推演原因高亮大屏
  // 时间：2026/11/23
  // 作者：郭翰林
  function renderRealtimeDecisionCard() {
    const isBuy = activeDecision.decision === 'BUY_LONG';
    const isSell = activeDecision.decision === 'SELL_SHORT';
    const isHold = activeDecision.decision === 'HOLD';
    const CONFIDENCE_THRESHOLD = 80;
    const confidenceMet = activeDecision.confidence >= CONFIDENCE_THRESHOLD;
    const isActionable = (isBuy || isSell) && confidenceMet && activeDecision.passed !== 0;

    return (
      <div className="mt-3 p-3.5 rounded-lg bg-gradient-to-br from-gray-900/90 via-[#131722] to-gray-900/80 border border-purple-900/40 shadow-inner">
        {!isRunning && (
          <div className="mb-2.5 px-3 py-2 rounded bg-amber-950/40 border border-amber-800/60 text-amber-300 text-xs flex items-center gap-2">
            <AlertOctagon className="w-4 h-4 text-amber-400 flex-shrink-0" />
            <span>【推演休眠中】策略未启动，拒绝执行任何大模型推演。请在控制面板启动策略以激活研判。</span>
          </div>
        )}
        <div className="flex flex-wrap items-center justify-between gap-2 mb-2.5 border-b border-gray-800/80 pb-2">
          <div className="flex items-center gap-2">
            <span className="text-xs text-gray-400">实时推演动作:</span>
            <span
              className={`px-2.5 py-0.5 rounded text-xs font-bold font-mono tracking-wide ${
                isBuy
                  ? 'bg-crypto-green/20 text-crypto-green border border-crypto-green/40'
                  : isSell
                  ? 'bg-crypto-red/20 text-crypto-red border border-crypto-red/40'
                  : 'bg-yellow-500/20 text-yellow-300 border border-yellow-500/40'
              }`}
            >
              {activeDecision.decision}
            </span>
          </div>

          {/* 置信度条 */}
          <div className="flex items-center gap-2">
            <span className="text-xs text-gray-400">置信度:</span>
            <span className={`text-xs font-mono font-bold ${confidenceMet ? 'text-crypto-green' : 'text-amber-400'}`}>
              {activeDecision.confidence}%
            </span>
            <span
              className={`text-[10px] px-1.5 py-0.2 rounded border font-sans ${
                isActionable
                  ? 'bg-green-950/60 border-green-700 text-green-300'
                  : isHold
                  ? 'bg-blue-950/60 border-blue-700 text-blue-300'
                  : 'bg-amber-950/60 border-amber-700 text-amber-300'
              }`}
            >
              {isActionable
                ? `≥${CONFIDENCE_THRESHOLD}% 满足开仓`
                : isHold
                ? '观望防守'
                : `<${CONFIDENCE_THRESHOLD}% 门禁拦截`}
            </span>
            <span className="text-[10px] text-gray-500 font-mono">{activeDecision.time}</span>
          </div>
        </div>

        {/* 核心原因大文本高亮区域 */}
        <div className="space-y-2">
          <div className="flex items-center gap-1.5 text-[11px] font-semibold text-purple-300">
            <Activity className="w-3.5 h-3.5 text-purple-400" />
            <span>实时研判思维与决策原因:</span>
          </div>
          <div className="p-3 rounded bg-black/40 border border-gray-800 text-xs text-gray-200 font-mono leading-relaxed whitespace-pre-wrap max-h-40 overflow-y-auto">
            {activeDecision.reasoning}
          </div>
        </div>

        {/* 风险预警提示 */}
        {activeDecision.riskWarning && (
          <div className="mt-2 text-[11px] text-amber-400/95 flex items-start gap-1.5 bg-amber-950/20 p-2 rounded border border-amber-900/40">
            <AlertOctagon className="w-3.5 h-3.5 flex-shrink-0 mt-0.5 text-amber-400" />
            <span>风险预警: {activeDecision.riskWarning}</span>
          </div>
        )}
      </div>
    );
  }

  // 注释：渲染历史推演日志流水
  function renderDecisionLogs() {
    return (
      <div className="mt-4 flex-1 min-h-0 flex flex-col">
        <div className="flex items-center justify-between gap-2 text-[11px] text-gray-400 px-1 pb-2 font-mono flex-shrink-0">
          <span className="truncate">历史推演思维链流水 (实时滚动 · 最近 10 条):</span>
          <Link
            href="/brain-history"
            className="text-purple-400 hover:text-purple-300 flex items-center gap-1 font-semibold transition-colors group flex-shrink-0 whitespace-nowrap"
          >
            <span>查看全部历史</span>
            <ExternalLink className="w-3 h-3 group-hover:translate-x-0.5 transition-transform" />
          </Link>
        </div>
        <div className="space-y-2 flex-1 min-h-0 max-h-96 lg:max-h-none overflow-y-auto pr-1">
          {logs.length === 0 ? (
            <div className="text-xs text-gray-500 text-center py-8 font-mono">
              {isRunning
                ? '量化感知引擎已接入后台，正在持续产生推演日志...'
                : '策略未启动，推演引擎处于休眠状态。启动策略后将自动生成推演日志。'}
            </div>
          ) : (
            logs.map((item) => {
              const isBuy = item.decision === 'BUY_LONG';
              const isSell = item.decision === 'SELL_SHORT';
              return (
                <div
                  key={item.id}
                  className="p-2 rounded bg-gray-900/60 hover:bg-gray-900 border border-gray-800/80 text-xs font-mono transition-colors"
                >
                  <div className="flex items-center justify-between mb-1">
                    <div className="flex items-center gap-2">
                      <span className="font-bold text-white">{item.symbol}</span>
                      <span
                        className={`px-1.5 py-0.2 rounded text-[10px] font-bold ${
                          isBuy
                            ? 'bg-crypto-green/20 text-crypto-green'
                            : isSell
                            ? 'bg-crypto-red/20 text-crypto-red'
                            : 'bg-gray-800 text-gray-300'
                        }`}
                      >
                        {item.decision}
                      </span>
                      <span className="text-gray-400">置信度: {item.confidence}%</span>
                      <span className="text-purple-400/90 text-[10px]">[{item.provider}]</span>
                    </div>
                    <span className="text-[10px] text-gray-500">{item.createTime?.replace('T', ' ')}</span>
                  </div>
                  <p className="text-gray-300 text-[11px] leading-relaxed line-clamp-2">{item.reasoning}</p>
                </div>
              );
            })
          )}
        </div>
      </div>
    );
  }

  return (
    <div className="w-full h-full bg-crypto-card border border-crypto-border rounded-xl p-5 shadow-lg flex flex-col">
      <div className="flex-shrink-0">
        {renderHeader()}
        {renderRealtimeDecisionCard()}
      </div>
      {renderDecisionLogs()}
    </div>
  );
}
