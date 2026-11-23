'use client';

import React from 'react';
import { TrendingUp, TrendingDown, AlertTriangle, ShieldCheck, XCircle, BrainCircuit, Compass, AlertOctagon } from 'lucide-react';
import { LivePositionResponse } from '@/lib/modules/quant/models/response/livePosition.response';
import { NetWorkController } from '@/lib/axios/NetWorkController';
import { useModal } from '@/components/common/ModalContext';

interface Props {
  position: LivePositionResponse | null;
  isPaperMode?: number;
  onRefresh: () => void;
}

// 注释：实时活动持仓卡片与阶梯止盈进度条
// 时间：2026/11/6
// 作者：BitQuant
export function LivePositionCard({ position, isPaperMode = 1, onRefresh }: Props) {
  const isPaper = isPaperMode === 1;
  const modal = useModal();

  // 注释：处理手动单币种平仓
  // 时间：2026/11/23
  // 作者：郭翰林
  async function handleManualClose(symbol: string) {
    const confirmed = await modal.confirm({
      title: '市价平仓确认',
      content: `确认要市价全平当前 ${isPaper ? '【模拟仓】' : '【实盘】'} ${symbol} 持仓吗？`,
      type: 'warning',
      confirmText: '确认平仓',
      cancelText: '取消',
    });
    if (!confirmed) {
      return;
    }
    try {
      await NetWorkController.closePosition({ symbol });
      await modal.success(`已成功下发 ${symbol} 市价平仓指令`, '平仓指令下发');
      onRefresh();
    } catch (e: any) {
      await modal.error('平仓失败: ' + (e?.message || '未知错误'), '平仓异常');
    }
  }

  // 注释：绘制空仓等待状态
  function renderNoPosition() {
    return (
      <div className="bg-crypto-card border border-crypto-border rounded-xl p-6 text-center">
        <div className="w-12 h-12 rounded-full bg-gray-800 border border-gray-700 flex items-center justify-center mx-auto mb-3">
          <ShieldCheck className="w-6 h-6 text-crypto-green" />
        </div>
        <div className="flex items-center justify-center gap-2">
          <span className={`px-2 py-0.5 rounded text-[11px] font-bold border ${isPaper ? 'bg-amber-900/40 text-amber-300 border-amber-700/60' : 'bg-blue-900/40 text-blue-300 border-blue-700/60'}`}>
            {isPaper ? '模拟仓' : '实盘'}
          </span>
          <h3 className="text-sm font-bold text-gray-200">当前无活动持仓 (空仓防守中)</h3>
        </div>
        <p className="text-xs text-gray-400 mt-1 max-w-md mx-auto">
          {isPaper ? '模拟仓' : '实盘'} 候选多币种扫描器与大模型量化大脑正在对技术面、资金费率与盘口深度巡检，发现高胜率机会时将自动执行开仓。
        </p>
      </div>
    );
  }

  // 注释：绘制阶梯保盈与回退计数器进度条
  function renderLadderIndicator(pos: LivePositionResponse) {
    const roiPct = (pos.unrealizedPnlPct ?? 0) * 100;
    const tier = (pos.highestLadderTier ?? 0) * 100;
    const retrace = pos.retraceCount ?? 0;

    return (
      <div className="mt-4 p-3 rounded-lg bg-gray-900/60 border border-crypto-border">
        <div className="flex items-center justify-between text-xs mb-2">
          <div className="flex items-center gap-2">
            <span className="font-semibold text-gray-300">阶梯保盈追踪 (10%/20%/30%...)</span>
            {tier > 0 ? (
              <span className="px-2 py-0.5 rounded bg-crypto-green/20 text-crypto-green font-bold text-[11px] border border-crypto-green/30">
                已锁死 {tier.toFixed(0)}% 保盈基准档位
              </span>
            ) : (
              <span className="text-gray-400">尚未触及 10% 初始档位</span>
            )}
          </div>
          <div className="flex items-center gap-1 font-mono text-xs">
            <span className="text-gray-400">连续跌破计数:</span>
            <span className={`font-bold px-1.5 py-0.5 rounded ${retrace === 1 ? 'bg-amber-900/40 text-amber-300 border border-amber-600' : 'bg-gray-800 text-gray-300'}`}>
              {retrace} / 2 次
            </span>
          </div>
        </div>

        {/* 阶梯进度节点 */}
        <div className="grid grid-cols-4 gap-2 text-center text-[11px]">
          {['10% 档位', '20% 档位', '30% 档位', '40%+ 档位'].map((label, idx) => {
            const threshold = (idx + 1) * 10;
            const reached = tier >= threshold;
            return (
              <div
                key={label}
                className={`py-1.5 px-2 rounded border font-medium transition-all ${reached ? 'bg-crypto-green/10 border-crypto-green text-crypto-green' : 'bg-gray-800/40 border-gray-700 text-gray-400'}`}
              >
                {reached ? '✓ ' : ''}{label}
              </div>
            );
          })}
        </div>

        {retrace === 1 && (
          <div className="flex items-center gap-1.5 text-xs text-amber-400 mt-2 bg-amber-900/20 px-2.5 py-1 rounded">
            <AlertTriangle className="w-3.5 h-3.5 flex-shrink-0" />
            <span>收益率已从高位跌破当前保盈档第 1 次，若再次跌破将立即以市价全部止盈！</span>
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
    const provider = pos.llmProvider || 'Autonomous-Quant-Brain';
    const confidence = pos.confidence;
    const regime = pos.marketRegime;

    return (
      <div className="mt-4 p-3.5 rounded-lg bg-gradient-to-br from-purple-950/20 via-gray-900/60 to-gray-900/40 border border-purple-900/40">
        <div className="flex flex-wrap items-center justify-between gap-2 pb-2 mb-2 border-b border-gray-800/80">
          <div className="flex items-center gap-2 flex-wrap">
            <div className="flex items-center gap-1.5 text-xs font-bold text-purple-300">
              <BrainCircuit className="w-4 h-4 text-purple-400" />
              <span>LLM 开单决策溯源:</span>
            </div>
            <span className="px-2 py-0.5 rounded text-[11px] font-mono font-bold bg-purple-900/50 border border-purple-500/40 text-purple-200">
              {provider}
            </span>
            {confidence !== undefined && confidence !== null && confidence > 0 && (
              <span className="px-2 py-0.5 rounded text-[11px] font-mono font-bold bg-green-950/60 border border-green-700/60 text-green-300">
                置信度: {confidence}%
              </span>
            )}
            {regime && (
              <span className="px-2 py-0.5 rounded text-[11px] font-mono bg-blue-950/60 border border-blue-800 text-blue-300 flex items-center gap-1">
                <Compass className="w-3 h-3 text-blue-400" />
                {regime}
              </span>
            )}
          </div>
          <span className="text-[11px] text-gray-400 font-mono">
            开仓时间: {pos.openTime?.replace('T', ' ')}
          </span>
        </div>

        <div className="text-xs text-gray-200 font-mono leading-relaxed whitespace-pre-wrap bg-black/40 p-2.5 rounded border border-gray-800/80">
          {hasReason ? pos.openReason : '系统根据量化指标与行情突破自主开仓'}
        </div>

        {pos.riskWarning && (
          <div className="mt-2 text-[11px] text-amber-300/90 flex items-start gap-1.5 bg-amber-950/20 p-2 rounded border border-amber-900/40">
            <AlertOctagon className="w-3.5 h-3.5 flex-shrink-0 mt-0.5 text-amber-400" />
            <span>开仓风险提示: {pos.riskWarning}</span>
          </div>
        )}
      </div>
    );
  }

  if (!position || position.quantity <= 0) {
    return renderNoPosition();
  }

  const isLong = position.side === 'LONG';
  const isProfit = position.unrealizedPnl >= 0;
  const pnlPct = (position.unrealizedPnlPct ?? 0) * 100;

  return (
    <div className="bg-crypto-card border border-crypto-border rounded-xl p-5 shadow-lg">
      <div className="flex items-center justify-between pb-3 border-b border-crypto-border">
        <div className="flex items-center gap-3">
          <div className="text-lg font-bold text-white font-mono">{position.symbol}</div>
          <span className={`px-2 py-0.5 text-xs font-bold rounded flex items-center gap-1 ${isLong ? 'bg-crypto-green/20 text-crypto-green border border-crypto-green/30' : 'bg-crypto-red/20 text-crypto-red border border-crypto-red/30'}`}>
            {isLong ? <TrendingUp className="w-3.5 h-3.5" /> : <TrendingDown className="w-3.5 h-3.5" />}
            {isLong ? '做多 (LONG)' : '做空 (SHORT)'}
          </span>
          <span className="text-xs text-gray-400 bg-gray-800 px-2 py-0.5 rounded border border-gray-700">
            逐仓 {position.leverage}x
          </span>
          <span className={`px-2 py-0.5 text-xs font-bold rounded border ${
            isPaper
              ? 'bg-amber-900/40 text-amber-300 border-amber-700/60'
              : 'bg-blue-900/40 text-blue-300 border-blue-700/60'
          }`}>
            {isPaper ? '模拟持仓' : '实盘持仓'}
          </span>
        </div>

        <button
          onClick={() => handleManualClose(position.symbol)}
          className="flex items-center gap-1 px-3 py-1 bg-gray-800 hover:bg-gray-700 text-gray-300 hover:text-white text-xs rounded border border-gray-700 transition-all"
        >
          <XCircle className="w-3.5 h-3.5" />
          市价平仓
        </button>
      </div>

      <div className="grid grid-cols-2 md:grid-cols-5 gap-4 mt-4 text-xs font-mono">
        <div>
          <div className="text-gray-400">开仓均价</div>
          <div className="text-sm font-bold text-gray-200 mt-0.5">${position.entryPrice.toFixed(2)}</div>
        </div>
        <div>
          <div className="text-gray-400">最新标记价</div>
          <div className="text-sm font-bold text-gray-200 mt-0.5">${position.markPrice.toFixed(2)}</div>
        </div>
        <div>
          <div className="text-gray-400">占用保证金</div>
          <div className="text-sm font-bold text-gray-200 mt-0.5">${position.marginAmount.toFixed(2)} USDT</div>
        </div>
        <div>
          <div className="text-gray-400">预估强平价</div>
          <div className="text-sm font-bold text-amber-400 mt-0.5">${position.liquidationPrice ? position.liquidationPrice.toFixed(2) : '--'}</div>
        </div>
        <div>
          <div className="text-gray-400">未实现盈亏 (ROE)</div>
          <div className={`text-base font-extrabold mt-0.5 ${isProfit ? 'text-crypto-green' : 'text-crypto-red'}`}>
            {isProfit ? '+' : ''}{position.unrealizedPnl.toFixed(2)} USDT ({isProfit ? '+' : ''}{pnlPct.toFixed(2)}%)
          </div>
        </div>
      </div>

      {renderOpenReasonSection(position)}
      {renderLadderIndicator(position)}
    </div>
  );
}
