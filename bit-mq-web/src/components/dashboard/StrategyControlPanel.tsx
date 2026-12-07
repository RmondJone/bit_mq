'use client';

import React, { useState, useEffect } from 'react';
import { Play, Pause, RefreshCw, Sliders, Plus, X, AlertTriangle, ShieldCheck, Check } from 'lucide-react';
import { StrategyStatusResponse } from '@/lib/modules/quant/models/response/strategyStatus.response';
import { NetWorkController } from '@/lib/axios/NetWorkController';
import { ApiResponse } from '@/lib/axios/types';
import { useStrategyToggle } from '@/hooks/useStrategyToggle';
import { AddCoinModal } from './AddCoinModal';
import { useModal } from '@/components/common/ModalContext';

interface Props {
  status: StrategyStatusResponse | null;
  onUpdateStatus?: (updater: (prev: StrategyStatusResponse | null) => StrategyStatusResponse | null) => void;
  onRefresh: () => void | Promise<void>;
}

const DEFAULT_COINS = ['BTCUSDT', 'ETHUSDT', 'SOLUSDT', 'BNBUSDT', 'DOGEUSDT'];
const CANDIDATE_STORAGE_KEY = 'bitmq_candidate_coins';
const DEFAULT_TIMEFRAMES = ['15m', '1h', '4h'];
const KLINE_TIMEFRAME_OPTIONS = [
  { code: '1m', label: '1m', role: '微观入场' },
  { code: '5m', label: '5m', role: '短线动能' },
  { code: '15m', label: '15m', role: '波段结构' },
  { code: '1h', label: '1h', role: '主力结构' },
  { code: '4h', label: '4h', role: '趋势背景' },
  { code: '1d', label: '1d', role: '宏观方向' },
];
const TIMEFRAME_ORDER: Record<string, number> = {
  '1m': 1,
  '5m': 2,
  '15m': 3,
  '1h': 4,
  '4h': 5,
  '1d': 6,
};
const KLINE_PRESETS = [
  { label: '短线', frames: ['5m', '15m', '1h'] },
  { label: '波段推荐', frames: ['15m', '1h', '4h'] },
  { label: '大趋势', frames: ['1h', '4h', '1d'] },
];

// 注释：校验配置更新接口的业务返回码，非 200 时抛出后端错误提示
// 时间：2026/12/07
// 作者：郭翰林
function ensureUpdateSuccess(res: ApiResponse<void> | undefined) {
  if (!res || res.code !== 200) {
    throw new Error(res?.message || '配置更新失败');
  }
}

// 注释：策略控制与多币种风控参数面板
// 时间：2026/11/23
// 作者：BitQuant
export function StrategyControlPanel({ status, onUpdateStatus, onRefresh }: Props) {
  const [loading, setLoading] = useState(false);
  const [isAddModalOpen, setIsAddModalOpen] = useState(false);
  const modal = useModal();
  const strategyToggle = useStrategyToggle({ status, onUpdateStatus, onRefresh });

  // 杠杆本地拖动状态
  const serverLeverage = status?.leverage ?? 5;
  const [localLeverage, setLocalLeverage] = useState<number>(serverLeverage);

  // 并发持仓数与单仓最低金额本地状态 (默认最大2仓，单仓最低10U)
  const serverMaxPositions = status?.maxActivePositions ?? 2;
  const [localMaxPositions, setLocalMaxPositions] = useState<number>(serverMaxPositions);

  const serverMinMargin = status?.minMarginAmount ?? 10;
  const [localMinMargin, setLocalMinMargin] = useState<number>(serverMinMargin);

  // 保证金硬止损比例本地状态 (百分比展示，例如 5 表示 5%)
  const serverStopLossPercent = Number((((status?.hardStopLossPct ?? 0.05) * 100)).toFixed(1));
  const [localStopLossPercent, setLocalStopLossPercent] = useState<number>(serverStopLossPercent);
  const isStopLossDirty = Math.abs(localStopLossPercent - serverStopLossPercent) >= 0.05;

  // LLM 多周期 K 线组合配置状态
  const serverTimeframesStr = normalizeTimeframesCsv(status?.klineTimeframes || DEFAULT_TIMEFRAMES.join(','));
  const [localTimeframes, setLocalTimeframes] = useState<string[]>(serverTimeframesStr.split(','));
  const isTimeframesDirty = normalizeTimeframesCsv(localTimeframes.join(',')) !== serverTimeframesStr;

  // 资金安全预算与阻断校验测算
  const availableBalance = status?.availableBalance ?? 0;
  const safetyBuffer = Math.max(availableBalance * 0.15, 5);
  const investableBudget = Math.max(0, availableBalance - safetyBuffer);
  const totalRequiredBudget = localMaxPositions * localMinMargin;
  const isBudgetExceeded = availableBalance > 0 && investableBudget < totalRequiredBudget;
  const maxSupportedPositions = localMinMargin > 0 ? Math.floor(investableBudget / localMinMargin) : 0;
  const estimatedPerSlot = localMaxPositions > 0 ? investableBudget / localMaxPositions : 0;
  const isPositionConfigDirty =
    localMaxPositions !== serverMaxPositions || localMinMargin !== serverMinMargin;

  // 候选币种池（持久化在 localStorage）
  const [candidateCoins, setCandidateCoins] = useState<string[]>(DEFAULT_COINS);

  const selectedCoins = (status?.targetSymbols || 'BTCUSDT,ETHUSDT,SOLUSDT')
    .split(',')
    .map((s) => s.trim())
    .filter(Boolean);

  // 注释：同步服务端杠杆倍数到本地
  useEffect(() => {
    setLocalLeverage(serverLeverage);
  }, [serverLeverage]);

  // 注释：同步服务端最大持仓数与单仓最低金额到本地
  useEffect(() => {
    setLocalMaxPositions(serverMaxPositions);
  }, [serverMaxPositions]);

  useEffect(() => {
    setLocalMinMargin(serverMinMargin);
  }, [serverMinMargin]);

  useEffect(() => {
    setLocalStopLossPercent(serverStopLossPercent);
  }, [serverStopLossPercent]);

  useEffect(() => {
    setLocalTimeframes(serverTimeframesStr.split(','));
  }, [serverTimeframesStr]);

  // 注释：从本地存储加载候选币种池并与服务端选中的币种合并
  useEffect(() => {
    try {
      const stored = localStorage.getItem(CANDIDATE_STORAGE_KEY);
      let list = DEFAULT_COINS;
      if (stored) {
        const parsed = JSON.parse(stored);
        if (Array.isArray(parsed) && parsed.length > 0) {
          list = parsed;
        }
      }
      // 保证服务端当前已选的币种一定在候选池中
      const merged = Array.from(new Set([...list, ...selectedCoins]));
      setCandidateCoins(merged);
      localStorage.setItem(CANDIDATE_STORAGE_KEY, JSON.stringify(merged));
    } catch {
      setCandidateCoins(DEFAULT_COINS);
    }
  }, [status?.targetSymbols]);

  // 注释：保存候选池到本地存储
  function saveCandidateCoins(newList: string[]) {
    setCandidateCoins(newList);
    try {
      localStorage.setItem(CANDIDATE_STORAGE_KEY, JSON.stringify(newList));
    } catch (e) {
      console.error('Failed to save candidate coins', e);
    }
  }

  // 注释：滑块变动实时响应
  function handleLeverageSliderChange(e: React.ChangeEvent<HTMLInputElement>) {
    const val = parseInt(e.target.value, 10);
    setLocalLeverage(val);
  }

  // 注释：滑块松开或点击时提交杠杆参数
  // 时间：2026/11/23
  // 作者：郭翰林
  async function handleCommitLeverage(lev: number) {
    if (lev === serverLeverage) return;
    setLoading(true);
    try {
      const res = await NetWorkController.updateStrategyConfig({ leverage: lev });
      ensureUpdateSuccess(res);
      if (onUpdateStatus) {
        onUpdateStatus((prev) => (prev ? { ...prev, leverage: lev } : null));
      }
      await onRefresh();
    } catch (e: any) {
      await modal.error('修改杠杆失败: ' + (e?.message || '未知错误'), '杠杆设置异常');
      setLocalLeverage(serverLeverage);
      await onRefresh();
    } finally {
      setLoading(false);
    }
  }

  // 注释：保存持仓槽位与单仓最低金额配置
  // 时间：2026/11/24
  // 作者：郭翰林
  async function handleSavePositionConfig() {
    if (isBudgetExceeded) {
      await modal.error(
        `当前可用资金 ${availableBalance.toFixed(2)} USDT（扣除风控安全垫后预算 ${investableBudget.toFixed(2)} USDT），不足以支撑同时开 ${localMaxPositions} 个仓位（单仓最低 ${localMinMargin} USDT，共需预算 ${totalRequiredBudget.toFixed(2)} USDT）！\n当前资金最多仅能支持 ${maxSupportedPositions} 个仓位。请减少最大持仓数或调低单仓最低金额后再提交。`,
        '仓位资金不足阻断'
      );
      return;
    }

    setLoading(true);
    try {
      const res = await NetWorkController.updateStrategyConfig({
        maxActivePositions: localMaxPositions,
        minMarginAmount: localMinMargin,
      });
      ensureUpdateSuccess(res);
      if (onUpdateStatus) {
        onUpdateStatus((prev) =>
          prev
            ? {
                ...prev,
                maxActivePositions: localMaxPositions,
                minMarginAmount: localMinMargin,
              }
            : null
        );
      }
      await modal.success(
        `持仓参数配置已更新：最多允许 ${localMaxPositions} 仓，单仓最低 ${localMinMargin} USDT`,
        '配置保存成功'
      );
      await onRefresh();
    } catch (e: any) {
      await modal.error('更新持仓配置失败: ' + (e?.message || '未知错误'), '配置异常');
      setLocalMaxPositions(serverMaxPositions);
      setLocalMinMargin(serverMinMargin);
      await onRefresh();
    } finally {
      setLoading(false);
    }
  }

  // 注释：切换监控池中的币种选中状态
  // 时间：2026/11/23
  // 作者：郭翰林
  async function handleToggleCoin(coin: string) {
    let nextList: string[];
    if (selectedCoins.includes(coin)) {
      if (selectedCoins.length <= 1) {
        await modal.warning('至少需保留一个监控币种', '提示');
        return;
      }
      nextList = selectedCoins.filter((c) => c !== coin);
    } else {
      nextList = [...selectedCoins, coin];
    }
    setLoading(true);
    try {
      const res = await NetWorkController.updateStrategyConfig({ targetSymbols: nextList.join(',') });
      ensureUpdateSuccess(res);
      await onRefresh();
    } catch (e: any) {
      await modal.error('修改监控池失败: ' + (e?.message || '未知错误'), '监控池更新异常');
    } finally {
      setLoading(false);
    }
  }

  // 注释：添加新币种到候选池
  // 时间：2026/11/23
  // 作者：郭翰林
  async function handleAddCoinToPool(symbol: string) {
    if (candidateCoins.includes(symbol)) {
      return;
    }
    const newList = [...candidateCoins, symbol];
    saveCandidateCoins(newList);

    // 默认同时将其加入监控池
    if (!selectedCoins.includes(symbol)) {
      const nextSelected = [...selectedCoins, symbol];
      setLoading(true);
      try {
        const res = await NetWorkController.updateStrategyConfig({ targetSymbols: nextSelected.join(',') });
        ensureUpdateSuccess(res);
        await onRefresh();
      } catch (e: any) {
        await modal.error('加入监控池失败: ' + (e?.message || '未知错误'), '监控池更新异常');
      } finally {
        setLoading(false);
      }
    }
  }

  // 注释：从候选池中移除币种 (默认5个不可移除)
  // 时间：2026/11/23
  // 作者：郭翰林
  async function handleRemoveCandidateCoin(e: React.MouseEvent, coin: string) {
    e.stopPropagation();
    if (DEFAULT_COINS.includes(coin)) {
      await modal.warning('默认核心币种不支持移除', '提示');
      return;
    }
    const confirmed = await modal.confirm({
      title: '移除候选币种确认',
      content: `确认将 ${coin} 从候选币种池中移除吗？`,
      type: 'warning',
      confirmText: '确认移除',
      cancelText: '取消',
    });
    if (!confirmed) {
      return;
    }

    const nextCandidates = candidateCoins.filter((c) => c !== coin);
    saveCandidateCoins(nextCandidates);

    // 若当前正在监控中，则同步从监控池移除
    if (selectedCoins.includes(coin)) {
      if (selectedCoins.length <= 1) {
        await modal.warning('该币种正在被监控且是当前唯一的监控币种，请先选择其他币种', '提示');
        return;
      }
      const nextSelected = selectedCoins.filter((c) => c !== coin);
      setLoading(true);
      try {
        const res = await NetWorkController.updateStrategyConfig({ targetSymbols: nextSelected.join(',') });
        ensureUpdateSuccess(res);
        await onRefresh();
      } catch (e: any) {
        await modal.error('更新监控池失败: ' + (e?.message || '未知错误'), '操作异常');
      } finally {
        setLoading(false);
      }
    }
  }

  // 注释：规范化并按周期从小到大排序 K 线周期列表
  function normalizeTimeframesCsv(raw: string): string {
    const items = raw
      .split(',')
      .map((s) => s.trim().toLowerCase())
      .filter((s) => Boolean(TIMEFRAME_ORDER[s]));
    const unique = Array.from(new Set(items));
    if (unique.length === 0) {
      return DEFAULT_TIMEFRAMES.join(',');
    }
    unique.sort((a, b) => TIMEFRAME_ORDER[a] - TIMEFRAME_ORDER[b]);
    return unique.join(',');
  }

  // 注释：切换单个 K 线周期选中状态
  async function handleToggleTimeframe(code: string) {
    if (localTimeframes.includes(code)) {
      if (localTimeframes.length <= 1) {
        await modal.warning('至少需保留 1 个 K 线周期用于大模型研判', '提示');
        return;
      }
      setLocalTimeframes(localTimeframes.filter((item) => item !== code));
    } else {
      if (localTimeframes.length >= 4) {
        await modal.warning('最多同时选择 4 个 K 线周期，建议 2~3 个跨度组合即可', '提示');
        return;
      }
      const next = [...localTimeframes, code].sort((a, b) => TIMEFRAME_ORDER[a] - TIMEFRAME_ORDER[b]);
      setLocalTimeframes(next);
    }
  }

  // 注释：提交保存 K 线周期组合到后端
  async function handleSaveTimeframes(targetFrames?: string[]) {
    const framesToSave = targetFrames || localTimeframes;
    const normalized = normalizeTimeframesCsv(framesToSave.join(','));
    setLocalTimeframes(normalized.split(','));

    setLoading(true);
    try {
      const res = await NetWorkController.updateStrategyConfig({ klineTimeframes: normalized });
      ensureUpdateSuccess(res);
      if (onUpdateStatus) {
        onUpdateStatus((prev) => (prev ? { ...prev, klineTimeframes: normalized } : null));
      }
      await modal.success(`LLM 多周期 K 线已更新为: ${normalized}`, '周期配置已保存');
      await onRefresh();
    } catch (e: any) {
      await modal.error('修改 K 线周期失败: ' + (e?.message || '未知错误'), '配置异常');
      setLocalTimeframes(serverTimeframesStr.split(','));
      await onRefresh();
    } finally {
      setLoading(false);
    }
  }

  // 注释：保存保证金硬止损阈值并同步更新当前活动持仓止损单
  // 时间：2026/11/30
  // 作者：郭翰林
  async function handleSaveStopLoss(targetPercent?: number) {
    const rawPct = targetPercent ?? localStopLossPercent;
    const clampedPct = Math.max(1, Math.min(50, Number(rawPct.toFixed(1))));
    const ratio = Number((clampedPct / 100).toFixed(4));
    setLocalStopLossPercent(clampedPct);

    setLoading(true);
    try {
      const res = await NetWorkController.updateStrategyConfig({ hardStopLossPct: ratio });
      ensureUpdateSuccess(res);
      if (onUpdateStatus) {
        onUpdateStatus((prev) => (prev ? { ...prev, hardStopLossPct: ratio } : null));
      }
      await modal.success(
        `保证金硬止损阈值已更新为 -${clampedPct.toFixed(1)}%，并已同步更新现有活动持仓的交易所止损单`,
        '止损配置已生效'
      );
      await onRefresh();
    } catch (e: any) {
      await modal.error('更新止损配置失败: ' + (e?.message || '未知错误'), '止损配置异常');
      setLocalStopLossPercent(serverStopLossPercent);
      await onRefresh();
    } finally {
      setLoading(false);
    }
  }

  // 注释：绘制保证金硬止损阈值配置模块
  // 时间：2026/11/30
  // 作者：郭翰林
  function renderHardStopLossSettings() {
    const stopLossPresets = [3, 5, 8, 10, 15];

    return (
      <div className="py-4 border-b border-crypto-border text-xs">
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-2 mb-2">
          <div>
            <span className="font-medium text-gray-300 block sm:inline">保证金硬止损阈值 (唯一亏损退出线)</span>
            <span className="text-[11px] text-gray-500 font-mono block sm:inline sm:ml-2">
              (默认 5%，仅在净亏损到达该线时触发市价止损与交易所条件单，未到线不提前平仓)
            </span>
          </div>

          {isStopLossDirty && (
            <button
              type="button"
              onClick={() => handleSaveStopLoss()}
              disabled={loading}
              className="w-full sm:w-auto px-3 py-2 sm:py-1 rounded-xl sm:rounded-md text-[11px] font-bold bg-red-500 hover:bg-red-400 text-white shadow-sm transition-all flex items-center justify-center gap-1"
            >
              {loading ? <RefreshCw className="w-3 h-3 animate-spin" /> : <Check className="w-3 h-3" />}
              保存并同步止损单
            </button>
          )}
        </div>

        <div className="bg-gray-900/60 border border-crypto-border rounded-xl sm:rounded-lg p-3 mt-2.5 flex flex-col sm:flex-row sm:items-center justify-between gap-3">
          <div className="grid grid-cols-5 gap-1.5 flex-1">
            {stopLossPresets.map((pct) => (
              <button
                key={pct}
                type="button"
                onClick={() => handleSaveStopLoss(pct)}
                disabled={loading}
                className={`py-1.5 sm:py-1 rounded-lg sm:rounded border text-[11px] font-mono font-bold transition-all text-center ${
                  Math.abs(localStopLossPercent - pct) < 0.05
                    ? 'bg-red-500/20 border-red-400 text-red-300 shadow-sm'
                    : 'bg-gray-800/80 border-gray-700 text-gray-400 hover:text-white hover:border-gray-600'
                }`}
              >
                -{pct}%
              </button>
            ))}
          </div>

          <div className="flex items-center justify-end gap-1.5 shrink-0">
            <span className="text-gray-400 text-[11px] font-mono">自定义:</span>
            <span className="text-red-400 font-mono font-bold">-</span>
            <input
              type="number"
              min={1}
              max={50}
              step={0.5}
              value={localStopLossPercent}
              onChange={(e) => {
                const v = parseFloat(e.target.value);
                if (!Number.isNaN(v)) {
                  setLocalStopLossPercent(Math.max(1, Math.min(50, v)));
                }
              }}
              disabled={loading}
              className="w-16 bg-gray-950 border border-red-500/40 rounded px-2 py-0.5 text-right font-mono font-bold text-red-300 text-sm focus:outline-none focus:border-red-400"
            />
            <span className="text-gray-400 text-xs font-mono">%</span>
          </div>
        </div>
      </div>
    );
  }

  // 注释：渲染主开关
  // 时间：2026/11/23
  // 作者：郭翰林
  function renderMainToggle() {
    const isRunning = strategyToggle.displayRunning;
    const isSyncing = !strategyToggle.isStatusReady;
    const isDisabled = strategyToggle.isPending || isSyncing;
    const showSpinner = strategyToggle.isToggling || isSyncing;
    // 切换过程中按钮配色跟随本次操作（启动绿 / 停止红），完成后回归真实状态
    const isDangerAction = strategyToggle.isToggling
      ? strategyToggle.pendingTarget === 'STOPPED'
      : isRunning;
    let toggleLabel = isRunning ? '暂停量化策略' : '立即启动策略';
    if (isSyncing) {
      toggleLabel = '状态同步中...';
    } else if (strategyToggle.isToggling) {
      toggleLabel = strategyToggle.pendingTarget === 'RUNNING' ? '启动中...' : '停止中...';
    }

    return (
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-3 pb-4 border-b border-crypto-border">
        <div>
          <div className="text-sm font-bold text-gray-200">策略运行状态</div>
          <div className="text-xs text-gray-400 mt-0.5">
            当前处于: <span className="font-semibold text-white">{status?.stateDescription || '就绪'}</span>
          </div>
        </div>

        <button
          onClick={strategyToggle.handleToggle}
          disabled={isDisabled}
          className={`w-full sm:w-auto flex items-center justify-center gap-2 px-5 py-2.5 sm:py-2 rounded-xl sm:rounded-lg text-sm font-bold text-white shadow-md transition-all active:scale-[0.99] disabled:opacity-70 disabled:cursor-not-allowed ${
            isDangerAction ? 'bg-crypto-red hover:bg-red-600' : 'bg-crypto-green hover:bg-emerald-600'
          }`}
        >
          {showSpinner ? (
            <RefreshCw className="w-4 h-4 animate-spin" />
          ) : isRunning ? (
            <Pause className="w-4 h-4" />
          ) : (
            <Play className="w-4 h-4" />
          )}
          {toggleLabel}
        </button>
      </div>
    );
  }

  // 注释：渲染杠杆滑块组件
  function renderLeverageSlider() {
    const isHighRisk = localLeverage > 10;
    const isUltraRisk = localLeverage >= 16;
    const quickPresets = [1, 3, 5, 10, 15, 20];

    return (
      <div className="py-4 border-b border-crypto-border text-xs">
        <div className="flex items-start sm:items-center justify-between gap-2 mb-2">
          <div className="min-w-0">
            <span className="font-medium text-gray-300 block sm:inline">最大逐仓杠杆上限</span>
            <span className="text-[11px] text-gray-500 font-mono block sm:inline sm:ml-2">
              (LLM 建议不超过此值，封顶 10x)
            </span>
          </div>
          <div className="flex items-center gap-1.5 shrink-0">
            {isHighRisk ? (
              <span className="flex items-center gap-1 text-[11px] px-2 py-0.5 rounded bg-red-950/60 border border-red-700/60 text-red-400 font-semibold">
                <AlertTriangle className="w-3 h-3" />
                {isUltraRisk ? '高波动' : '中高杠杆'}
              </span>
            ) : (
              <span className="flex items-center gap-1 text-[11px] px-2 py-0.5 rounded bg-emerald-950/60 border border-emerald-700/60 text-emerald-400 font-semibold">
                <ShieldCheck className="w-3 h-3" />
                稳健
              </span>
            )}
            <span className="text-base font-mono font-extrabold text-yellow-400 px-2 py-0.5 rounded bg-yellow-500/10 border border-yellow-500/30">
              {localLeverage}x
            </span>
          </div>
        </div>

        {/* 范围滑动条 */}
        <div className="space-y-2.5 mt-3">
          <div className="relative flex items-center">
            <input
              type="range"
              min={1}
              max={20}
              step={1}
              value={localLeverage}
              onChange={handleLeverageSliderChange}
              onMouseUp={() => handleCommitLeverage(localLeverage)}
              onTouchEnd={() => handleCommitLeverage(localLeverage)}
              disabled={loading}
              className="w-full h-2 bg-gray-800 rounded-lg appearance-none cursor-pointer accent-yellow-400 hover:accent-yellow-300 focus:outline-none transition-all"
            />
          </div>

          {/* 刻度文字标识 */}
          <div className="flex justify-between items-center text-[10px] text-gray-500 font-mono px-0.5">
            <span>1x</span>
            <span>5x</span>
            <span>10x</span>
            <span>15x</span>
            <span>20x</span>
          </div>

          {/* 快捷档位预设点 */}
          <div className="space-y-1.5 sm:space-y-0 sm:flex sm:items-center sm:gap-1.5 pt-1">
            <span className="text-[11px] text-gray-400 block sm:inline sm:mr-1">快捷档位:</span>
            <div className="grid grid-cols-6 sm:flex sm:items-center gap-1.5">
              {quickPresets.map((lev) => (
                <button
                  key={lev}
                  onClick={() => {
                    setLocalLeverage(lev);
                    handleCommitLeverage(lev);
                  }}
                  disabled={loading}
                  className={`py-1.5 sm:py-0.5 sm:px-2 rounded-lg sm:rounded border text-[11px] font-mono font-bold transition-all text-center ${
                    localLeverage === lev
                      ? 'bg-yellow-500/20 border-yellow-500 text-yellow-400'
                      : 'bg-gray-800/80 border-gray-700 text-gray-400 hover:text-white hover:border-gray-600'
                  }`}
                >
                  {lev}x
                </button>
              ))}
            </div>
          </div>
        </div>
      </div>
    );
  }

  // 注释：渲染动态资金测算条与阻断警告
  function renderBudgetSummaryBar() {
    return (
      <>
        <div className="mt-3 p-3 sm:p-2.5 rounded-xl sm:rounded-lg bg-gray-950/60 border border-gray-800 grid grid-cols-2 sm:flex sm:flex-wrap items-center justify-between gap-2 text-[11px] font-mono">
          <div className="contents sm:flex sm:items-center sm:gap-3 text-gray-400">
            <span>
              可用余额: <strong className="text-gray-200">{availableBalance.toFixed(2)}U</strong>
            </span>
            <span className="hidden sm:inline text-gray-600">|</span>
            <span>
              安全垫(15%): <strong className="text-gray-400">{safetyBuffer.toFixed(2)}U</strong>
            </span>
            <span className="hidden sm:inline text-gray-600">|</span>
            <span>
              可投预算: <strong className="text-emerald-400">{investableBudget.toFixed(2)}U</strong>
            </span>
          </div>

          <div className="text-gray-400">
            单仓预计: <strong className="text-yellow-400">~{estimatedPerSlot.toFixed(2)}U</strong>
          </div>
        </div>

        {isBudgetExceeded && (
          <div className="mt-2.5 p-3 rounded-xl sm:rounded-lg bg-red-950/40 border border-red-700/60 flex items-start gap-2.5 text-xs text-red-300 animate-in fade-in duration-200">
            <AlertTriangle className="w-4 h-4 text-red-400 shrink-0 mt-0.5" />
            <div className="space-y-1">
              <div className="font-bold text-red-200">仓位过多阻断警告</div>
              <div className="text-[11px] text-red-300/90 leading-relaxed">
                按当前可用余额 <strong>{availableBalance.toFixed(2)} USDT</strong>（扣除安全垫后预算 <strong>{investableBudget.toFixed(2)} USDT</strong>），
                同时开 <strong>{localMaxPositions}</strong> 个仓位（单仓最低 <strong>{localMinMargin} USDT</strong>）共需预算 <strong>{totalRequiredBudget.toFixed(2)} USDT</strong>，已超出当前预算！
                当前资金最多仅能支持 <strong>{maxSupportedPositions}</strong> 个仓位。请减少最大持仓数或调低单仓最低金额，否则策略无法按该标准开仓。
              </div>
            </div>
          </div>
        )}
      </>
    );
  }

  // 注释：渲染并发持仓与单仓资金配置面板
  // 时间：2026/11/24
  // 作者：郭翰林
  function renderPositionAllocationSettings() {
    const positionPresets = [1, 2, 3, 4, 5];
    const marginPresets = [10, 20, 30, 50, 100];

    return (
      <div className="py-4 border-b border-crypto-border text-xs">
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-2 mb-2">
          <div>
            <span className="font-medium text-gray-300 block sm:inline">并发持仓与单仓资金风控</span>
            <span className="text-[11px] text-gray-500 font-mono block sm:inline sm:ml-2">
              (1~5 仓可配，单仓最低保底)
            </span>
          </div>

          {isPositionConfigDirty && (
            <button
              onClick={handleSavePositionConfig}
              disabled={loading || isBudgetExceeded}
              className={`w-full sm:w-auto px-3 py-2 sm:py-1 rounded-xl sm:rounded-md text-[11px] font-bold shadow-sm transition-all flex items-center justify-center gap-1 ${
                isBudgetExceeded
                  ? 'bg-red-950/40 border border-red-700/60 text-red-400 cursor-not-allowed'
                  : 'bg-yellow-500 hover:bg-yellow-400 text-gray-950 cursor-pointer'
              }`}
            >
              {loading ? (
                <RefreshCw className="w-3 h-3 animate-spin" />
              ) : isBudgetExceeded ? (
                <AlertTriangle className="w-3 h-3" />
              ) : (
                <Check className="w-3 h-3" />
              )}
              {isBudgetExceeded ? '资金不足无法保存' : '保存持仓配置'}
            </button>
          )}
        </div>

        {/* 持仓数与单仓金额两列网格 */}
        <div className="grid grid-cols-1 md:grid-cols-2 gap-3 mt-3">
          {/* 左侧：最大并发持仓数量 */}
          <div className="bg-gray-900/60 border border-crypto-border rounded-xl sm:rounded-lg p-3">
            <div className="flex items-center justify-between mb-2.5">
              <span className="text-gray-400 font-medium">最大允许持仓数量</span>
              <span className="text-sm font-mono font-bold text-yellow-400 px-2 py-0.5 rounded bg-yellow-500/10 border border-yellow-500/30">
                {localMaxPositions} 仓
              </span>
            </div>

            <div className="grid grid-cols-5 gap-1.5 pt-0.5">
              {positionPresets.map((count) => (
                <button
                  key={count}
                  onClick={() => setLocalMaxPositions(count)}
                  disabled={loading}
                  className={`py-1.5 sm:py-1 rounded-lg sm:rounded border text-[11px] font-mono font-bold transition-all text-center ${
                    localMaxPositions === count
                      ? 'bg-yellow-500/20 border-yellow-500 text-yellow-400 shadow-sm'
                      : 'bg-gray-800/80 border-gray-700 text-gray-400 hover:text-white hover:border-gray-600'
                  }`}
                >
                  {count} 仓
                </button>
              ))}
            </div>
          </div>

          {/* 右侧：单仓最低开仓金额 (USDT) */}
          <div className="bg-gray-900/60 border border-crypto-border rounded-xl sm:rounded-lg p-3">
            <div className="flex items-center justify-between mb-2.5">
              <span className="text-gray-400 font-medium">单仓最低保证金</span>
              <div className="flex items-center gap-1">
                <input
                  type="number"
                  min={5}
                  max={5000}
                  step={5}
                  value={localMinMargin}
                  onChange={(e) => setLocalMinMargin(Math.max(5, parseFloat(e.target.value) || 5))}
                  disabled={loading}
                  className="w-20 bg-gray-950 border border-yellow-500/40 rounded px-2 py-0.5 text-right font-mono font-bold text-yellow-400 text-sm focus:outline-none focus:border-yellow-400"
                />
                <span className="text-gray-400 text-xs font-mono">USDT</span>
              </div>
            </div>

            <div className="grid grid-cols-5 gap-1.5 pt-0.5">
              {marginPresets.map((margin) => (
                <button
                  key={margin}
                  onClick={() => setLocalMinMargin(margin)}
                  disabled={loading}
                  className={`py-1.5 sm:py-1 rounded-lg sm:rounded border text-[11px] font-mono font-bold transition-all text-center ${
                    localMinMargin === margin
                      ? 'bg-yellow-500/20 border-yellow-500 text-yellow-400 shadow-sm'
                      : 'bg-gray-800/80 border-gray-700 text-gray-400 hover:text-white hover:border-gray-600'
                  }`}
                >
                  {margin}U
                </button>
              ))}
            </div>
          </div>
        </div>

        {renderBudgetSummaryBar()}
      </div>
    );
  }

  // 注释：渲染 LLM 多周期 K 线组合选择器
  function renderKlineTimeframeSettings() {
    return (
      <div className="py-4 border-b border-crypto-border text-xs">
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-2 mb-2">
          <div>
            <span className="font-medium text-gray-300 block sm:inline">LLM 多周期 K 线决策组合</span>
            <span className="text-[11px] text-gray-500 font-mono block sm:inline sm:ml-2">
              (可选 1~4 个，建议大+中+小组合)
            </span>
          </div>
          {isTimeframesDirty && (
            <button
              onClick={() => handleSaveTimeframes()}
              disabled={loading}
              className="w-full sm:w-auto px-3 py-2 sm:py-1 rounded-xl sm:rounded-md text-[11px] font-bold bg-yellow-500 hover:bg-yellow-400 text-gray-950 shadow-sm transition-all flex items-center justify-center gap-1"
            >
              {loading ? <RefreshCw className="w-3 h-3 animate-spin" /> : <Check className="w-3 h-3" />}
              保存K线周期
            </button>
          )}
        </div>

        <div className="grid grid-cols-3 sm:flex sm:flex-wrap gap-2 mt-2.5">
          {KLINE_TIMEFRAME_OPTIONS.map((opt) => {
            const active = localTimeframes.includes(opt.code);
            return (
              <button
                key={opt.code}
                type="button"
                onClick={() => handleToggleTimeframe(opt.code)}
                disabled={loading}
                className={`flex flex-col sm:flex-row items-center justify-center sm:justify-start gap-0.5 sm:gap-1.5 px-2.5 py-2 sm:py-1.5 rounded-xl sm:rounded-lg border text-xs font-mono transition-all ${
                  active
                    ? 'bg-purple-500/20 border-purple-400 text-purple-200 font-bold shadow-sm'
                    : 'bg-gray-800/80 border-gray-700 text-gray-400 hover:text-gray-200 hover:border-gray-600'
                }`}
              >
                <span>{opt.label}</span>
                <span className={`text-[10px] font-sans ${active ? 'text-purple-300' : 'text-gray-500'}`}>
                  {opt.role}
                </span>
              </button>
            );
          })}
        </div>

        <div className="mt-3 flex flex-col sm:flex-row sm:items-center justify-between gap-2 text-[11px]">
          <div className="space-y-1.5 sm:space-y-0 sm:flex sm:items-center sm:gap-1.5">
            <span className="text-gray-400 block sm:inline">快捷组合:</span>
            <div className="grid grid-cols-3 sm:flex sm:items-center gap-1.5">
              {KLINE_PRESETS.map((preset) => {
                const presetCsv = preset.frames.join(',');
                const isCurrent = normalizeTimeframesCsv(localTimeframes.join(',')) === presetCsv;
                return (
                  <button
                    key={preset.label}
                    type="button"
                    onClick={() => handleSaveTimeframes(preset.frames)}
                    disabled={loading}
                    className={`px-2 py-1.5 sm:py-0.5 rounded-lg sm:rounded border font-mono transition-all text-center truncate ${
                      isCurrent
                        ? 'bg-purple-500/20 border-purple-400 text-purple-300'
                        : 'bg-gray-800/80 border-gray-700 text-gray-400 hover:text-white hover:border-gray-600'
                    }`}
                  >
                    <span className="sm:hidden">{preset.label}</span>
                    <span className="hidden sm:inline">{preset.label} ({preset.frames.join('+')})</span>
                  </button>
                );
              })}
            </div>
          </div>
          <span className="text-gray-500">大周期定方向 · 中周期看结构 · 小周期找入场</span>
        </div>
      </div>
    );
  }

  // 注释：渲染候选币种池与添加按钮
  function renderCandidateCoinPool() {
    return (
      <div className="pt-4 pb-1 text-xs">
        <div className="flex items-center justify-between gap-2 mb-2.5">
          <div>
            <span className="font-medium text-gray-300">监控候选币种池</span>
            <span className="text-gray-500 ml-1.5 text-[11px] block sm:inline">
              (已监控 <span className="text-crypto-green font-bold font-mono">{selectedCoins.length}</span> / 共 {candidateCoins.length} 币种)
            </span>
          </div>
          <button
            onClick={() => setIsAddModalOpen(true)}
            className="flex items-center gap-1 px-3 py-1.5 sm:py-1 rounded-xl sm:rounded-md bg-yellow-500/10 hover:bg-yellow-500/20 text-yellow-400 border border-yellow-500/40 text-[11px] font-semibold transition-all shadow-sm shrink-0"
          >
            <Plus className="w-3.5 h-3.5" />
            添加币种
          </button>
        </div>

        <div className="grid grid-cols-2 sm:flex sm:flex-wrap gap-2 items-center">
          {candidateCoins.map((coin) => {
            const isSelected = selectedCoins.includes(coin);
            const isDefault = DEFAULT_COINS.includes(coin);
            return (
              <div
                key={coin}
                onClick={() => handleToggleCoin(coin)}
                className={`group relative flex items-center justify-between sm:justify-start gap-1.5 px-3 py-2 sm:py-1.5 rounded-xl sm:rounded-lg border font-mono text-xs font-semibold cursor-pointer transition-all ${
                  isSelected
                    ? 'bg-crypto-green/20 border-crypto-green text-crypto-green shadow-sm'
                    : 'bg-gray-800/90 border-gray-700 text-gray-400 hover:text-gray-200 hover:border-gray-600'
                }`}
                title={isSelected ? '已在实时监控轮动池中，点击取消监控' : '未开启监控，点击加入实时轮动池'}
              >
                <div className="flex items-center gap-1.5 min-w-0">
                  <span className={`w-1.5 h-1.5 rounded-full shrink-0 ${isSelected ? 'bg-crypto-green' : 'bg-gray-500'}`} />
                  <span className="truncate">{coin}</span>
                </div>

                {/* 非默认币种支持移除 */}
                {!isDefault && (
                  <button
                    onClick={(e) => handleRemoveCandidateCoin(e, coin)}
                    className="ml-0.5 p-0.5 rounded text-gray-500 hover:text-red-400 hover:bg-gray-700/60 transition-colors shrink-0"
                    title="从候选池中移除此代币"
                  >
                    <X className="w-3 h-3" />
                  </button>
                )}
              </div>
            );
          })}
        </div>

        <div className="mt-2.5 text-[11px] text-gray-500 leading-relaxed">
          💡 提示：绿色表示正在实时轮动监控，灰色为待选候选。点击标签可切换是否纳入监控；自定义币种可点击小叉移除。
        </div>
      </div>
    );
  }

  return (
    <div className="bg-crypto-card border border-crypto-border rounded-2xl md:rounded-xl p-4 md:p-5 shadow-lg">
      <div className="flex items-center gap-2 mb-4 text-sm font-bold text-gray-200">
        <Sliders className="w-4 h-4 text-yellow-500" />
        量化运行与风控参数
        {status?.lossPaused ? (
          <span className="ml-auto rounded-full border border-yellow-800/60 bg-yellow-950/30 px-2 py-0.5 text-[10px] font-mono font-normal text-yellow-400">
            连亏暂停 {Math.max(1, Math.ceil((status.lossPauseRemainingSeconds ?? 0) / 60))}m
          </span>
        ) : (status?.consecutiveLosses ?? 0) > 0 ? (
          <span className="ml-auto rounded-full border border-gray-700 bg-gray-800/60 px-2 py-0.5 text-[10px] font-mono font-normal text-gray-400">
            连亏 {status?.consecutiveLosses} 笔
          </span>
        ) : null}
      </div>

      {renderMainToggle()}
      {renderLeverageSlider()}
      {renderHardStopLossSettings()}
      {renderPositionAllocationSettings()}
      {renderKlineTimeframeSettings()}
      {renderCandidateCoinPool()}

      {/* 币种选择与搜索添加弹窗 */}
      <AddCoinModal
        isOpen={isAddModalOpen}
        onClose={() => setIsAddModalOpen(false)}
        candidateCoins={candidateCoins}
        onAddCoin={handleAddCoinToPool}
      />
    </div>
  );
}
