'use client';

import React, { useState, useEffect, useRef } from 'react';
import Link from 'next/link';
import { Cpu, AlertOctagon, Activity, Layers, ExternalLink, MessageSquareCode } from 'lucide-react';
import { LlmDecisionLogItem } from '@/lib/modules/quant/models/response/llmDecision.response';
import { NetWorkController } from '@/lib/axios/NetWorkController';
import { CopyButton } from '@/components/common/CopyButton';
import { LlmTraceViewerData, LlmTraceViewerModal } from '@/components/common/LlmTraceViewerModal';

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
  const [traceItem, setTraceItem] = useState<LlmDecisionLogItem | null>(null);
  const realtimeReasonRef = useRef<HTMLDivElement>(null);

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
      <div className="flex flex-col gap-2 pb-3 border-b border-crypto-border">
        <div className="flex items-center justify-between gap-2">
          <div className="flex items-center gap-1.5 min-w-0">
            <Cpu className="w-4 h-4 text-purple-400 shrink-0" />
            <span className="text-sm font-bold text-gray-200 truncate">LLM 量化决策大脑终端</span>
          </div>

          <div className="flex items-center gap-2 flex-shrink-0 whitespace-nowrap">
            {isRunning ? (
              <div className="flex items-center gap-1.5 px-2 py-0.5 rounded-full bg-green-950/50 border border-green-800/60 text-[11px] text-green-400 font-mono">
                <span className="relative flex h-2 w-2">
                  <span className="animate-ping absolute inline-flex h-full w-full rounded-full bg-green-400 opacity-75" />
                  <span className="relative inline-flex rounded-full h-2 w-2 bg-green-500" />
                </span>
                <span>推演运行中</span>
              </div>
            ) : (
              <div className="flex items-center gap-1.5 px-2 py-0.5 rounded-full bg-gray-800/70 border border-gray-700 text-[11px] text-gray-400 font-mono">
                <span className="relative inline-flex rounded-full h-2 w-2 bg-gray-500" />
                <span>已休眠</span>
              </div>
            )}
          </div>
        </div>

        {/* 展示当前占用的模型驱动标识 */}
        <div className="flex items-center gap-1.5 flex-wrap">
          <span className="text-[10px] text-gray-400 whitespace-nowrap">驱动:</span>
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
      <div className="mt-3 p-3.5 rounded-xl md:rounded-lg bg-gradient-to-br from-gray-900/90 via-[#131722] to-gray-900/80 border border-purple-900/40 shadow-inner">
        {!isRunning && (
          <div className="mb-2.5 px-3 py-2 rounded-lg bg-amber-950/40 border border-amber-800/60 text-amber-300 text-xs flex items-center gap-2">
            <AlertOctagon className="w-4 h-4 text-amber-400 flex-shrink-0" />
            <span>【推演休眠中】策略未启动，拒绝执行任何大模型推演。请在控制面板启动策略以激活研判。</span>
          </div>
        )}
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-2 mb-2.5 border-b border-gray-800/80 pb-2">
          <div className="flex items-center gap-2 flex-wrap">
            <span className="text-xs text-gray-400">实时动作:</span>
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
            <span className={`text-xs font-mono font-bold ${confidenceMet ? 'text-crypto-green' : 'text-amber-400'}`}>
              置信度 {activeDecision.confidence}%
            </span>
          </div>

          {/* 置信度门禁与时间 */}
          <div className="flex items-center justify-between sm:justify-end gap-2">
            <span
              className={`text-[10px] px-1.5 py-0.5 rounded border font-sans ${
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
          <div className="flex items-center justify-between gap-2">
            <div className="flex items-center gap-1.5 text-[11px] font-semibold text-purple-300 min-w-0">
              <Activity className="w-3.5 h-3.5 text-purple-400 shrink-0" />
              <span className="truncate">实时研判思维与决策原因:</span>
            </div>
            <CopyButton
              text={activeDecision.reasoning}
              label="复制原因"
              targetRef={realtimeReasonRef}
            />
          </div>
          <div
            ref={realtimeReasonRef}
            style={{ WebkitUserSelect: 'text', WebkitTouchCallout: 'default' }}
            className="p-3 rounded-lg bg-black/40 border border-gray-800 text-xs text-gray-200 font-mono leading-relaxed whitespace-pre-wrap break-words select-text max-h-40 overflow-y-auto"
          >
            {activeDecision.reasoning}
          </div>
        </div>

        {/* 风险预警提示 */}
        {activeDecision.riskWarning && (
          <div
            style={{ WebkitUserSelect: 'text', WebkitTouchCallout: 'default' }}
            className="mt-2 text-[11px] text-amber-400/95 flex items-start gap-1.5 bg-amber-950/20 p-2 rounded-lg border border-amber-900/40 select-text"
          >
            <AlertOctagon className="w-3.5 h-3.5 flex-shrink-0 mt-0.5 text-amber-400" />
            <span>风险预警: {activeDecision.riskWarning}</span>
          </div>
        )}
      </div>
    );
  }

  // 注释：打开单条推演记录的 LLM 提示词与分析返回溯源弹窗
  function handleOpenTraceModal(item: LlmDecisionLogItem) {
    setTraceItem(item);
  }

  // 注释：关闭 LLM 提示词与分析返回溯源弹窗
  function handleCloseTraceModal() {
    setTraceItem(null);
  }

  // 注释：组装决策历史记录的 LLM 溯源弹窗数据
  function buildTraceViewerData(item: LlmDecisionLogItem | null): LlmTraceViewerData | null {
    if (!item) {
      return null;
    }
    const badgeTone =
      item.decision === 'BUY_LONG'
        ? 'green'
        : item.decision === 'SELL_SHORT'
        ? 'red'
        : item.decision === 'CLOSE'
        ? 'orange'
        : 'yellow';
    return {
      title: `${item.symbol} 推演 LLM 提示词与分析返回`,
      badgeText: item.decision,
      badgeTone,
      provider: item.modelName ? `${item.provider} (${item.modelName})` : item.provider,
      confidence: item.confidence,
      timeLabel: '推演时间',
      timeValue: item.createTime,
      llmPrompt: item.llmPrompt,
      llmRawResponse: item.llmRawResponse,
      fallbackReason: item.reasoning,
      promptEmptyText: '暂无该条推演记录的完整提示词（可能为本次功能升级前产生的历史记录）。',
      responseEmptyText: '暂无该条推演记录的 LLM 原始返回内容。',
    };
  }

  // 注释：渲染历史推演日志流水
  function renderDecisionLogs() {
    return (
      <div className="mt-4 flex-1 min-h-0 flex flex-col">
        <div className="flex items-center justify-between gap-2 text-[11px] text-gray-400 px-1 pb-2 font-mono flex-shrink-0">
          <span className="truncate">历史推演思维链流水 (最近 10 条):</span>
          <Link
            href="/brain-history"
            className="text-purple-400 hover:text-purple-300 flex items-center gap-1 font-semibold transition-colors group flex-shrink-0 whitespace-nowrap"
          >
            <span>查看全部历史</span>
            <ExternalLink className="w-3 h-3 group-hover:translate-x-0.5 transition-transform" />
          </Link>
        </div>
        <div className="space-y-2 flex-1 min-h-0 max-h-[55vh] lg:max-h-none overflow-y-auto pr-1">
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
                  className="p-2.5 sm:p-2 rounded-xl sm:rounded bg-gray-900/60 hover:bg-gray-900 border border-gray-800/80 text-xs font-mono transition-colors space-y-1.5"
                >
                  <div className="flex flex-wrap items-center justify-between gap-1.5">
                    <div className="flex items-center gap-1.5 flex-wrap">
                      <span className="font-bold text-white">{item.symbol}</span>
                      <span
                        className={`px-1.5 py-0.5 rounded text-[10px] font-bold ${
                          isBuy
                            ? 'bg-crypto-green/20 text-crypto-green'
                            : isSell
                            ? 'bg-crypto-red/20 text-crypto-red'
                            : 'bg-gray-800 text-gray-300'
                        }`}
                      >
                        {item.decision}
                      </span>
                      <span className="text-gray-400 text-[11px]">{item.confidence}%</span>
                      <span className="text-purple-400/90 text-[10px]">[{item.provider}]</span>
                    </div>
                    <span className="text-[10px] text-gray-500">{item.createTime?.replace('T', ' ')}</span>
                  </div>
                  <p
                    style={{ WebkitUserSelect: 'text', WebkitTouchCallout: 'default' }}
                    className="text-gray-300 text-[11px] leading-relaxed line-clamp-2 select-text"
                  >
                    {item.reasoning}
                  </p>
                  <div className="flex items-center justify-end gap-2 pt-0.5">
                    {item.reasoning && (
                      <CopyButton text={item.reasoning} label="复制原因" className="!py-0.5 !min-h-[24px]" />
                    )}
                    <button
                      type="button"
                      onClick={() => handleOpenTraceModal(item)}
                      className="inline-flex items-center gap-1 px-2 py-0.5 min-h-[24px] rounded-md bg-purple-950/60 hover:bg-purple-900/70 text-purple-200 border border-purple-700/60 text-[11px] font-sans transition-colors touch-manipulation active:scale-95"
                    >
                      <MessageSquareCode className="w-3 h-3 text-purple-300 shrink-0" />
                      <span>提示词/返回</span>
                    </button>
                  </div>
                </div>
              );
            })
          )}
        </div>
      </div>
    );
  }

  return (
    <div className="w-full h-full bg-crypto-card border border-crypto-border rounded-2xl md:rounded-xl p-4 md:p-5 shadow-lg flex flex-col">
      <div className="flex-shrink-0">
        {renderHeader()}
        {renderRealtimeDecisionCard()}
      </div>
      {renderDecisionLogs()}
      <LlmTraceViewerModal
        open={Boolean(traceItem)}
        data={buildTraceViewerData(traceItem)}
        onClose={handleCloseTraceModal}
      />
    </div>
  );
}
