'use client';

import React, { useRef, useState } from 'react';
import {
  TrendingUp,
  TrendingDown,
  AlertTriangle,
  ShieldCheck,
  XCircle,
  BrainCircuit,
  Compass,
  AlertOctagon,
  Layers,
  FileText,
  RefreshCw,
} from 'lucide-react';
import { LivePositionResponse } from '@/lib/modules/quant/models/response/livePosition.response';
import { useModal } from '@/components/common/ModalContext';
import { useManualClose } from '@/hooks/useManualClose';
import { PositionLlmTraceModal } from '@/components/dashboard/PositionLlmTraceModal';
import { CopyButton } from '@/components/common/CopyButton';

interface Props {
  position?: LivePositionResponse | null;
  positions?: LivePositionResponse[];
  maxPositions?: number;
  strategyRunning?: boolean;
  /** 首次持仓数据尚未就绪时展示骨架屏，避免误显示"当前无持仓" */
  isLoading?: boolean;
  onRefresh: () => void;
}

// 注释：实时活动持仓卡片与多持仓阶梯止盈面板
// 时间：2026/11/23
// 作者：郭翰林
export function LivePositionCard({
  position,
  positions,
  maxPositions = 3,
  strategyRunning = true,
  isLoading = false,
  onRefresh,
}: Props) {
  const modal = useModal();
  const manualClose = useManualClose();
  const [selectedSymbol, setSelectedSymbol] = useState<string>('');
  const [tracePosition, setTracePosition] = useState<LivePositionResponse | null>(null);
  const openReasonRef = useRef<HTMLDivElement>(null);

  const activeList = positions && positions.length > 0
    ? positions
    : (position && position.quantity > 0 ? [position] : []);

  // 注释：处理手动单币种市价平仓
  // 时间：2026/11/23
  // 作者：郭翰林
  async function handleManualClose(symbol: string) {
    if (manualClose.isClosing) {
      return;
    }
    const confirmed = await modal.confirm({
      title: '市价平仓确认',
      content: `确认要市价全平当前【实盘】 ${symbol} 持仓吗？`,
      type: 'warning',
      confirmText: '确认平仓',
      cancelText: '取消',
    });
    if (!confirmed) {
      return;
    }

    const outcome = await manualClose.closePosition(symbol);
    // 无论结果如何都刷新一次，避免面板停留在陈旧持仓上
    onRefresh();

    if (outcome.type === 'closed') {
      await modal.success(`已成功市价平仓 ${symbol}`, '平仓完成');
      return;
    }
    if (outcome.type === 'pending') {
      await modal.info(
        `平仓指令已下发，交易所成交确认仍在处理中，请稍后查看持仓列表，请勿重复操作。`,
        '平仓处理中'
      );
      return;
    }
    await modal.error('平仓失败: ' + outcome.message, '平仓异常');
  }

  // 注释：切换选中的持仓币种
  // 时间：2026/11/23
  // 作者：郭翰林
  function handleSelectSymbol(symbol: string) {
    setSelectedSymbol(symbol);
  }

  // 注释：打开开仓 LLM 提示词与返回详情弹窗
  // 时间：2026/11/25
  // 作者：郭翰林
  function handleOpenLlmTrace(pos: LivePositionResponse) {
    setTracePosition(pos);
  }

  // 注释：关闭开仓 LLM 提示词与返回详情弹窗
  // 时间：2026/11/25
  // 作者：郭翰林
  function handleCloseLlmTrace() {
    setTracePosition(null);
  }

  // 注释：绘制持仓数据同步中的骨架屏（避免首屏误报空仓）
  // 时间：2026/12/03
  // 作者：郭翰林
  function renderLoadingSkeleton() {
    return (
      <div className="bg-crypto-card border border-crypto-border rounded-2xl md:rounded-xl p-4 md:p-5 shadow-lg animate-pulse">
        <div className="flex flex-col md:flex-row md:items-center justify-between gap-3 pb-3 border-b border-crypto-border">
          <div className="flex items-center gap-2 flex-wrap">
            <div className="h-6 w-24 rounded bg-gray-800" />
            <div className="h-5 w-16 rounded bg-gray-800" />
            <div className="h-5 w-20 rounded bg-gray-800" />
          </div>
          <div className="flex items-center gap-2">
            <div className="h-7 w-24 rounded bg-gray-800" />
            <div className="h-7 w-20 rounded bg-gray-800" />
          </div>
        </div>

        <div className="grid grid-cols-2 md:grid-cols-6 gap-2.5 md:gap-4 mt-3.5 md:mt-4">
          {[0, 1, 2, 3, 4, 5].map((idx) => (
            <div key={idx} className="h-12 rounded-xl md:rounded bg-gray-900/60 border border-gray-800/70" />
          ))}
        </div>

        <div className="mt-4 h-24 rounded-xl md:rounded-lg bg-gray-900/60 border border-crypto-border" />

        <div className="mt-3 flex items-center justify-center gap-2 text-xs text-gray-500">
          <span className="w-1.5 h-1.5 rounded-full bg-crypto-green animate-ping" />
          正在同步实盘持仓数据...
        </div>
      </div>
    );
  }

  // 注释：绘制空仓等待状态
  // 时间：2026/11/23
  // 作者：郭翰林
  function renderNoPosition() {
    return (
      <div className="bg-crypto-card border border-crypto-border rounded-2xl md:rounded-xl p-5 md:p-6 text-center shadow-lg">
        <div className="w-11 h-11 md:w-12 md:h-12 rounded-full bg-gray-800 border border-gray-700 flex items-center justify-center mx-auto mb-3">
          <ShieldCheck className="w-5 h-5 md:w-6 md:h-6 text-crypto-green" />
        </div>
        <div className="flex items-center justify-center gap-2 flex-wrap">
          <span className="px-2 py-0.5 rounded text-[11px] font-bold border bg-blue-900/40 text-blue-300 border-blue-700/60">
            实盘
          </span>
          <h3 className="text-sm font-bold text-gray-200">当前无活动持仓 (空仓防守中)</h3>
        </div>
        <p className="text-xs text-gray-400 mt-1.5 max-w-md mx-auto leading-relaxed">
          候选多币种扫描器与大模型量化大脑正在对技术面、资金费率与盘口深度巡检，支持最多 {maxPositions} 笔并发持仓，发现高胜率机会时将自动执行开仓。
        </p>
      </div>
    );
  }

  // 注释：绘制多持仓币种切换标签栏
  // 时间：2026/11/23
  // 作者：郭翰林
  function renderPositionTabs(currentSymbol: string) {
    if (activeList.length <= 1) {
      return null;
    }

    return (
      <div className="flex items-center gap-2 mb-3.5 pb-3 border-b border-crypto-border/60 overflow-x-auto no-scrollbar">
        <div className="flex items-center gap-1.5 text-xs text-gray-400 font-medium mr-1 flex-shrink-0">
          <Layers className="w-3.5 h-3.5 text-crypto-accent" />
          <span className="hidden sm:inline">活动仓位:</span>
        </div>
        {activeList.map((pos) => {
          const isSelected = pos.symbol === currentSymbol;
          const isPosLong = pos.side === 'LONG';
          const pnl = pos.unrealizedPnl ?? 0;
          const pnlPct = (pos.unrealizedPnlPct ?? 0) * 100;
          const isPosProfit = pnl >= 0;

          return (
            <button
              key={pos.id || pos.symbol}
              onClick={() => handleSelectSymbol(pos.symbol)}
              className={`flex items-center gap-2 px-3 py-1.5 rounded-xl md:rounded-lg border text-xs font-mono transition-all flex-shrink-0 ${
                isSelected
                  ? 'bg-crypto-card-hover border-crypto-accent text-white shadow-sm'
                  : 'bg-gray-900/60 border-crypto-border text-gray-400 hover:text-gray-200 hover:bg-gray-800'
              }`}
            >
              <span className="font-bold">{pos.symbol}</span>
              <span
                className={`text-[10px] px-1 py-0.2 rounded font-sans font-semibold ${
                  isPosLong
                    ? 'bg-crypto-green/20 text-crypto-green border border-crypto-green/30'
                    : 'bg-crypto-red/20 text-crypto-red border border-crypto-red/30'
                }`}
              >
                {isPosLong ? '多' : '空'}
              </span>
              <span
                className={`text-[11px] font-bold ${
                  isPosProfit ? 'text-crypto-green' : 'text-crypto-red'
                }`}
              >
                {isPosProfit ? '+' : ''}{pnlPct.toFixed(1)}%
              </span>
            </button>
          );
        })}
      </div>
    );
  }

  // 注释：绘制提前保本 (+5%峰值锁4%) 与阶梯双轨止盈 (+10%起步，max(档位-1%, 峰值-2%)) 追踪进度条
  // 时间：2026/12/3
  // 作者：郭翰林
  function renderLadderIndicator(pos: LivePositionResponse) {
    const tier = (pos.highestLadderTier ?? 0) * 100;
    const peakPct = (pos.peakPnlPct ?? 0) * 100;
    const retrace = pos.retraceCount ?? 0;
    const isLadderActive = tier >= 10;
    const isHighBreakevenActive = !isLadderActive && peakPct >= 5;
    const maxRetraceLimit = 5;
    const steps = [
      { label: '5% 保本线', reached: peakPct >= 5 },
      { label: '10% 档位', reached: tier >= 10 },
      { label: '15% 档位', reached: tier >= 15 },
      { label: '20% 档位', reached: tier >= 20 },
      { label: '25%+ 档位', reached: tier >= 25 },
    ];

    return (
      <div className="mt-4 p-3 rounded-xl md:rounded-lg bg-gray-900/60 border border-crypto-border">
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-2 text-xs mb-2.5">
          <div className="flex items-center gap-2 flex-wrap">
            <span className="font-semibold text-gray-300">提前保本与阶梯双轨止盈追踪 (5%保本 / 10%起锁盈)</span>
            {isLadderActive ? (
              <span className="px-2 py-0.5 rounded bg-crypto-green/20 text-crypto-green font-bold text-[11px] border border-crypto-green/30">
                已锁定 {tier.toFixed(0)}% 阶梯 (峰值 {peakPct.toFixed(1)}%)
              </span>
            ) : isHighBreakevenActive ? (
              <span className="px-2 py-0.5 rounded bg-blue-900/40 text-blue-300 font-bold text-[11px] border border-blue-600/50">
                已锁定 +4.0% 高阶保本 (峰值 {peakPct.toFixed(1)}%)
              </span>
            ) : (
              <span className="text-[11px] text-gray-400">尚未触及 +5% 锁4% 线</span>
            )}
          </div>
          <div className="flex items-center justify-between sm:justify-end gap-1.5 font-mono text-xs shrink-0">
            <span className="text-gray-400">跌破确认次数:</span>
            <span
              className={`font-bold px-2 py-0.5 rounded ${
                retrace > 0 && (isLadderActive || isHighBreakevenActive)
                  ? 'bg-amber-900/40 text-amber-300 border border-amber-600'
                  : 'bg-gray-800 text-gray-300'
              }`}
            >
              {retrace} / {maxRetraceLimit} 次
            </span>
          </div>
        </div>

        <div className="grid grid-cols-2 sm:grid-cols-5 gap-2 text-center text-[11px]">
          {steps.map((step) => (
            <div
              key={step.label}
              className={`py-1.5 px-2 rounded-lg md:rounded border font-medium transition-all ${
                step.reached
                  ? 'bg-crypto-green/10 border-crypto-green text-crypto-green'
                  : 'bg-gray-800/40 border-gray-700 text-gray-400'
              }`}
            >
              {step.reached ? '✓ ' : ''}{step.label}
            </div>
          ))}
        </div>

        {retrace > 0 && (isLadderActive || isHighBreakevenActive) && (
          <div className="flex items-center gap-1.5 text-xs text-amber-400 mt-2.5 bg-amber-900/20 px-2.5 py-1.5 rounded-lg">
            <AlertTriangle className="w-3.5 h-3.5 flex-shrink-0" />
            <span>
              {isHighBreakevenActive
                ? `净收益率已回落跌破 +4.0% 保本线，立即市价平仓（峰值达 5% 后不再等待连续确认）！`
                : `净收益率已跌破双轨止盈线 (${retrace}/5 次确认)，连续 5 次将市价止盈平仓！`}
            </span>
          </div>
        )}
      </div>
    );
  }

  // 注释：渲染当前持仓的大模型开仓决策溯源与推演原因
  // 时间：2026/11/23
  // 作者：郭翰林
  function renderOpenReasonSection(pos: LivePositionResponse) {
    const hasReason = Boolean(pos.openReason && pos.openReason.trim().length > 0);
    const reasonText = hasReason ? pos.openReason!.trim() : '';
    const provider = pos.llmProvider || 'Autonomous-Quant-Brain';
    const confidence = pos.confidence;
    const regime = pos.marketRegime;

    return (
      <div className="mt-4 p-3.5 rounded-xl md:rounded-lg bg-gradient-to-br from-purple-950/20 via-gray-900/60 to-gray-900/40 border border-purple-900/40">
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-2 pb-2 mb-2 border-b border-gray-800/80">
          <div className="flex items-center gap-1.5 flex-wrap">
            <div className="flex items-center gap-1.5 text-xs font-bold text-purple-300">
              <BrainCircuit className="w-4 h-4 text-purple-400" />
              <span>LLM 开单决策溯源</span>
            </div>
            <span className="px-2 py-0.5 rounded text-[11px] font-mono font-bold bg-purple-900/50 border border-purple-500/40 text-purple-200">
              {provider}
            </span>
            {confidence !== undefined && confidence !== null && confidence > 0 && (
              <span className="px-2 py-0.5 rounded text-[11px] font-mono font-bold bg-green-950/60 border border-green-700/60 text-green-300">
                置信度 {confidence}%
              </span>
            )}
            {regime && (
              <span className="px-2 py-0.5 rounded text-[11px] font-mono bg-blue-950/60 border border-blue-800 text-blue-300 flex items-center gap-1">
                <Compass className="w-3 h-3 text-blue-400" />
                {regime}
              </span>
            )}
          </div>
          <div className="flex items-center justify-between sm:justify-end gap-2">
            <span className="text-[11px] text-gray-400 font-mono">
              开仓时间: {pos.openTime?.replace('T', ' ')}
            </span>
            {hasReason && (
              <CopyButton text={reasonText} label="复制原因" targetRef={openReasonRef} />
            )}
          </div>
        </div>

        <div
          ref={openReasonRef}
          style={{ WebkitUserSelect: 'text', WebkitTouchCallout: 'default' }}
          className="text-xs text-gray-200 font-mono leading-relaxed whitespace-pre-wrap break-words select-text bg-black/40 p-2.5 rounded-lg border border-gray-800/80 max-h-36 sm:max-h-48 overflow-y-auto"
        >
          {hasReason ? pos.openReason : '系统根据量化指标与行情突破自主开仓'}
        </div>

        {pos.riskWarning && (
          <div
            style={{ WebkitUserSelect: 'text', WebkitTouchCallout: 'default' }}
            className="mt-2 text-[11px] text-amber-300/90 flex items-start gap-1.5 bg-amber-950/20 p-2 rounded-lg border border-amber-900/40 select-text"
          >
            <AlertOctagon className="w-3.5 h-3.5 flex-shrink-0 mt-0.5 text-amber-400" />
            <span>开仓风险提示: {pos.riskWarning}</span>
          </div>
        )}
      </div>
    );
  }

  // 注释：根据价格量级自适应格式化展示精度
  // 时间：2026/11/25
  // 作者：郭翰林
  function formatPrice(value?: number | null) {
    if (value === undefined || value === null || Number.isNaN(value) || value <= 0) {
      return '--';
    }
    const abs = Math.abs(value);
    if (abs >= 1000) return `$${value.toFixed(2)}`;
    if (abs >= 10) return `$${value.toFixed(3)}`;
    if (abs >= 1) return `$${value.toFixed(4)}`;
    if (abs >= 0.01) return `$${value.toFixed(5)}`;
    return `$${value.toFixed(8)}`;
  }

  // 注释：渲染持仓关键指标网格（移动端 App 英雄盈亏卡 + 2x2 指标 / 桌面端 5 列）
  // 时间：2026/11/28
  // 作者：郭翰林
  // 注释：渲染止损托管状态标签（策略停止后自动止损与交易所条件单均已停用）
  // 时间：2026/12/03
  // 作者：郭翰林
  function renderStopLossBadge(pos: LivePositionResponse) {
    if (!strategyRunning) {
      return <span className="text-gray-500">(已停用)</span>;
    }
    return (
      <span className={pos.exchangeSlSynced ? 'text-emerald-400' : 'text-amber-400'}>
        ({pos.exchangeSlSynced ? '已同步' : '兜底'})
      </span>
    );
  }

  function renderMetricsGrid(pos: LivePositionResponse) {
    const isProfit = pos.unrealizedPnl >= 0;
    const pnlPct = (pos.unrealizedPnlPct ?? 0) * 100;

    return (
      <div className="mt-3.5 md:mt-4 space-y-2.5 md:space-y-0">
        {/* 移动端专属未实现盈亏高亮条 */}
        <div
          className={`md:hidden rounded-xl p-3 border flex items-center justify-between gap-2 font-mono ${
            isProfit
              ? 'bg-crypto-green/10 border-crypto-green/30'
              : 'bg-crypto-red/10 border-crypto-red/30'
          }`}
        >
          <span className="text-xs text-gray-300 font-sans">未实现盈亏 (ROE)</span>
          <div className={`text-base font-extrabold ${isProfit ? 'text-crypto-green' : 'text-crypto-red'}`}>
            {isProfit ? '+' : ''}{pos.unrealizedPnl.toFixed(2)} U ({isProfit ? '+' : ''}{pnlPct.toFixed(2)}%)
          </div>
        </div>

        <div className="grid grid-cols-2 md:grid-cols-6 gap-2.5 md:gap-4 text-xs font-mono">
          <div className="bg-gray-900/50 md:bg-transparent border border-gray-800/70 md:border-0 rounded-xl md:rounded-none p-2.5 md:p-0">
            <div className="text-[11px] md:text-xs text-gray-400 font-sans">开仓均价</div>
            <div className="text-sm font-bold text-gray-200 mt-0.5">{formatPrice(pos.entryPrice)}</div>
          </div>
          <div className="bg-gray-900/50 md:bg-transparent border border-gray-800/70 md:border-0 rounded-xl md:rounded-none p-2.5 md:p-0">
            <div className="text-[11px] md:text-xs text-gray-400 font-sans">最新标记价</div>
            <div className="text-sm font-bold text-gray-200 mt-0.5">{formatPrice(pos.markPrice)}</div>
          </div>
          <div className="bg-gray-900/50 md:bg-transparent border border-gray-800/70 md:border-0 rounded-xl md:rounded-none p-2.5 md:p-0">
            <div className="text-[11px] md:text-xs text-gray-400 font-sans">占用保证金</div>
            <div className="text-sm font-bold text-gray-200 mt-0.5">${pos.marginAmount.toFixed(2)} USDT</div>
          </div>
          <div className="bg-gray-900/50 md:bg-transparent border border-gray-800/70 md:border-0 rounded-xl md:rounded-none p-2.5 md:p-0">
            <div className="text-[11px] md:text-xs text-gray-400 font-sans">
              止损触发价 {renderStopLossBadge(pos)}
            </div>
            <div className="text-sm font-bold text-red-400 mt-0.5">{formatPrice(pos.stopLossPrice)}</div>
          </div>
          <div className="bg-gray-900/50 md:bg-transparent border border-gray-800/70 md:border-0 rounded-xl md:rounded-none p-2.5 md:p-0">
            <div className="text-[11px] md:text-xs text-gray-400 font-sans">预估强平价</div>
            <div className="text-sm font-bold text-amber-400 mt-0.5">{formatPrice(pos.liquidationPrice)}</div>
          </div>
          <div className="hidden md:block">
            <div className="text-gray-400 font-sans">未实现盈亏 (ROE)</div>
            <div className={`text-base font-extrabold mt-0.5 ${isProfit ? 'text-crypto-green' : 'text-crypto-red'}`}>
              {isProfit ? '+' : ''}{pos.unrealizedPnl.toFixed(2)} USDT ({isProfit ? '+' : ''}{pnlPct.toFixed(2)}%)
            </div>
          </div>
        </div>
      </div>
    );
  }

  // 注释：渲染持仓头部标的标签与操作按钮组
  // 时间：2026/11/28
  // 作者：郭翰林
  function renderPositionHeader(currentPos: LivePositionResponse) {
    const isLong = currentPos.side === 'LONG';
    const isClosingThisSymbol = manualClose.closingSymbol === currentPos.symbol;

    return (
      <div className="flex flex-col md:flex-row md:items-center justify-between gap-3 pb-3 border-b border-crypto-border">
        <div className="flex items-center gap-2 flex-wrap">
          <div className="text-lg font-bold text-white font-mono">{currentPos.symbol}</div>
          <span
            className={`px-2 py-0.5 text-xs font-bold rounded flex items-center gap-1 ${
              isLong
                ? 'bg-crypto-green/20 text-crypto-green border border-crypto-green/30'
                : 'bg-crypto-red/20 text-crypto-red border border-crypto-red/30'
            }`}
          >
            {isLong ? <TrendingUp className="w-3.5 h-3.5" /> : <TrendingDown className="w-3.5 h-3.5" />}
            {isLong ? '做多 (LONG)' : '做空 (SHORT)'}
          </span>
          <span className="text-xs text-gray-400 bg-gray-800 px-2 py-0.5 rounded border border-gray-700">
            {currentPos.marginMode === 'CROSS' ? '全仓' : '逐仓'} {currentPos.leverage}x
          </span>
          <span className="px-2 py-0.5 text-xs font-bold rounded border bg-blue-900/40 text-blue-300 border-blue-700/60">
            实盘持仓
          </span>
          <span className="px-2 py-0.5 text-[11px] font-mono text-purple-300 bg-purple-950/50 border border-purple-800/60 rounded">
            并发: {activeList.length} / {maxPositions}
          </span>
        </div>

        <div className="grid grid-cols-2 sm:flex items-center gap-2 flex-shrink-0">
          <button
            type="button"
            onClick={() => handleOpenLlmTrace(currentPos)}
            className="flex items-center justify-center gap-1.5 px-3 py-2 md:py-1 bg-purple-900/40 hover:bg-purple-800/50 text-purple-200 hover:text-white text-xs rounded-xl md:rounded border border-purple-500/40 transition-all font-medium"
          >
            <FileText className="w-3.5 h-3.5 text-purple-300 shrink-0" />
            <span className="truncate">LLM 溯源详情</span>
          </button>
          <button
            type="button"
            onClick={() => handleManualClose(currentPos.symbol)}
            disabled={manualClose.isClosing}
            className="flex items-center justify-center gap-1 px-3 py-2 md:py-1 bg-gray-800 hover:bg-gray-700 text-gray-200 hover:text-white text-xs rounded-xl md:rounded border border-gray-700 transition-all font-medium disabled:opacity-60 disabled:cursor-not-allowed disabled:hover:bg-gray-800"
          >
            {isClosingThisSymbol ? (
              <RefreshCw className="w-3.5 h-3.5 shrink-0 animate-spin" />
            ) : (
              <XCircle className="w-3.5 h-3.5 shrink-0" />
            )}
            <span>{isClosingThisSymbol ? '平仓中...' : '市价平仓'}</span>
          </button>
        </div>
      </div>
    );
  }

  // 注释：渲染市价平仓处理中提示条（等待交易所成交确认）
  // 时间：2026/12/03
  // 作者：郭翰林
  function renderClosingBanner() {
    if (!manualClose.closingSymbol) {
      return null;
    }

    return (
      <div className="mt-3 flex items-center gap-2 px-3 py-2 rounded-xl md:rounded-lg bg-amber-900/20 border border-amber-700/50 text-xs text-amber-300">
        <RefreshCw className="w-3.5 h-3.5 shrink-0 animate-spin" />
        <span className="font-medium">
          正在对 {manualClose.closingSymbol} 执行市价平仓，等待交易所成交确认，请勿重复操作...
        </span>
      </div>
    );
  }

  if (activeList.length === 0) {
    return isLoading ? renderLoadingSkeleton() : renderNoPosition();
  }

  const currentPos = activeList.find((p) => p.symbol === selectedSymbol) || activeList[0];

  return (
    <div className="bg-crypto-card border border-crypto-border rounded-2xl md:rounded-xl p-4 md:p-5 shadow-lg">
      {renderPositionTabs(currentPos.symbol)}
      {renderPositionHeader(currentPos)}
      {renderClosingBanner()}
      {renderMetricsGrid(currentPos)}
      {renderOpenReasonSection(currentPos)}
      {renderLadderIndicator(currentPos)}

      <PositionLlmTraceModal
        position={tracePosition}
        onClose={handleCloseLlmTrace}
      />
    </div>
  );
}
