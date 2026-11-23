'use client';

import React, { useState, useEffect } from 'react';
import { Play, Pause, RefreshCw, Sliders, Plus, X, AlertTriangle, ShieldCheck } from 'lucide-react';
import { StrategyStatusResponse } from '@/lib/modules/quant/models/response/strategyStatus.response';
import { NetWorkController } from '@/lib/axios/NetWorkController';
import { AddCoinModal } from './AddCoinModal';
import { useModal } from '@/components/common/ModalContext';

interface Props {
  status: StrategyStatusResponse | null;
  onUpdateStatus?: (updater: (prev: StrategyStatusResponse | null) => StrategyStatusResponse | null) => void;
  onRefresh: () => void | Promise<void>;
}

const DEFAULT_COINS = ['BTCUSDT', 'ETHUSDT', 'SOLUSDT', 'BNBUSDT', 'DOGEUSDT'];
const CANDIDATE_STORAGE_KEY = 'bitmq_candidate_coins';

// 注释：策略控制与多币种风控参数面板
// 时间：2026/11/23
// 作者：BitQuant
export function StrategyControlPanel({ status, onUpdateStatus, onRefresh }: Props) {
  const [loading, setLoading] = useState(false);
  const [isAddModalOpen, setIsAddModalOpen] = useState(false);
  const modal = useModal();

  // 杠杆本地拖动状态
  const serverLeverage = status?.leverage ?? 5;
  const [localLeverage, setLocalLeverage] = useState<number>(serverLeverage);

  // 候选币种池（持久化在 localStorage）
  const [candidateCoins, setCandidateCoins] = useState<string[]>(DEFAULT_COINS);

  const isRunning = status?.strategyStatus === 'RUNNING';
  const isPaper = status?.isPaperMode === 1;
  const selectedCoins = (status?.targetSymbols || 'BTCUSDT,ETHUSDT,SOLUSDT')
    .split(',')
    .map((s) => s.trim())
    .filter(Boolean);

  // 注释：同步服务端杠杆倍数到本地
  useEffect(() => {
    setLocalLeverage(serverLeverage);
  }, [serverLeverage]);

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

  // 注释：切换策略启停状态
  // 时间：2026/11/23
  // 作者：郭翰林
  async function handleToggleStatus() {
    const nextRunning = !isRunning;
    const targetStatus = nextRunning ? 'RUNNING' : 'STOPPED';
    const targetState = nextRunning ? 'SCANNING' : 'STOPPED';
    const targetDesc = nextRunning ? '动量与大模型多币种巡检中' : '策略已暂停/停止';

    // 1. 立即乐观更新 UI 状态，杜绝任何迟钝或假死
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

    setLoading(true);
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
      setLoading(false);
    }
  }

  // 注释：切换模拟盘与实盘
  // 时间：2026/11/23
  // 作者：郭翰林
  async function handleTogglePaperMode() {
    const nextMode = isPaper ? 0 : 1;
    if (nextMode === 0) {
      const confirmed = await modal.confirm({
        title: '⚠️ 切换实盘模式确认',
        content: '您即将切换为【实盘交易模式】，量化系统将使用已配置的真实交易所资金下单！确认切换吗？',
        type: 'danger',
        confirmText: '确认进入实盘',
        cancelText: '取消',
      });
      if (!confirmed) {
        return;
      }
    }

    // 乐观立即切换本地显示
    if (onUpdateStatus) {
      onUpdateStatus((prev) => (prev ? { ...prev, isPaperMode: nextMode } : null));
    }

    setLoading(true);
    try {
      await NetWorkController.updateStrategyConfig({ isPaperMode: nextMode });
      await modal.success(
        nextMode === 0 ? '已成功切换为交易所实盘交易模式' : '已成功切换为模拟交易模式',
        '模式切换成功'
      );
      await onRefresh();
    } catch (e: any) {
      await modal.error('切换模式失败: ' + (e?.message || '未知错误'), '操作异常');
      await onRefresh();
    } finally {
      setLoading(false);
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
    if (onUpdateStatus) {
      onUpdateStatus((prev) => (prev ? { ...prev, leverage: lev } : null));
    }
    setLoading(true);
    try {
      await NetWorkController.updateStrategyConfig({ leverage: lev });
      await onRefresh();
    } catch (e: any) {
      await modal.error('修改杠杆失败: ' + (e?.message || '未知错误'), '杠杆设置异常');
      setLocalLeverage(serverLeverage);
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
      await NetWorkController.updateStrategyConfig({ targetSymbols: nextList.join(',') });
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
        await NetWorkController.updateStrategyConfig({ targetSymbols: nextSelected.join(',') });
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
        await NetWorkController.updateStrategyConfig({ targetSymbols: nextSelected.join(',') });
        await onRefresh();
      } catch (e: any) {
        await modal.error('更新监控池失败: ' + (e?.message || '未知错误'), '操作异常');
      } finally {
        setLoading(false);
      }
    }
  }

  // 注释：渲染主开关
  function renderMainToggle() {
    return (
      <div className="flex items-center justify-between pb-4 border-b border-crypto-border">
        <div>
          <div className="text-sm font-bold text-gray-200">策略运行状态</div>
          <div className="text-xs text-gray-400 mt-0.5">
            当前处于: <span className="font-semibold text-white">{status?.stateDescription || '就绪'}</span>
          </div>
        </div>

        <button
          onClick={handleToggleStatus}
          disabled={loading}
          className={`flex items-center gap-2 px-5 py-2 rounded-lg text-sm font-bold text-white shadow-md transition-all ${
            isRunning ? 'bg-crypto-red hover:bg-red-600' : 'bg-crypto-green hover:bg-emerald-600'
          }`}
        >
          {loading ? (
            <RefreshCw className="w-4 h-4 animate-spin" />
          ) : isRunning ? (
            <Pause className="w-4 h-4" />
          ) : (
            <Play className="w-4 h-4" />
          )}
          {isRunning ? '暂停量化策略' : '立即启动策略'}
        </button>
      </div>
    );
  }

  // 注释：渲染撮合环境切换
  function renderEnvironmentToggle() {
    return (
      <div className="flex items-center justify-between py-3 border-b border-crypto-border text-xs">
        <div>
          <div className="font-medium text-gray-300">撮合交易环境</div>
          <div className="text-gray-400">测试策略请优先在模拟仓验证滑点与费率</div>
        </div>
        <button
          onClick={handleTogglePaperMode}
          disabled={loading}
          className={`px-3 py-1.5 rounded-lg border font-bold transition-all ${
            isPaper
              ? 'bg-amber-900/30 border-amber-600 text-amber-300'
              : 'bg-blue-900/30 border-blue-600 text-blue-300'
          }`}
        >
          {isPaper ? '当前: 模拟仓测试' : '当前: 真实交易所实盘'}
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
      <div className="py-3.5 border-b border-crypto-border text-xs">
        <div className="flex items-center justify-between mb-2">
          <div className="flex items-center gap-2">
            <span className="font-medium text-gray-300">默认逐仓杠杆自定义</span>
            <span className="text-[11px] text-gray-500 font-mono">(1x - 20x)</span>
          </div>
          <div className="flex items-center gap-1.5">
            {isHighRisk ? (
              <span className="flex items-center gap-1 text-[11px] px-2 py-0.5 rounded bg-red-950/60 border border-red-700/60 text-red-400 font-semibold">
                <AlertTriangle className="w-3 h-3" />
                {isUltraRisk ? '高波动风险' : '中高杠杆'}
              </span>
            ) : (
              <span className="flex items-center gap-1 text-[11px] px-2 py-0.5 rounded bg-emerald-950/60 border border-emerald-700/60 text-emerald-400 font-semibold">
                <ShieldCheck className="w-3 h-3" />
                稳健防穿仓
              </span>
            )}
            <span className="text-base font-mono font-extrabold text-yellow-400 px-2 py-0.5 rounded bg-yellow-500/10 border border-yellow-500/30">
              {localLeverage}x
            </span>
          </div>
        </div>

        {/* 范围滑动条 */}
        <div className="space-y-2 mt-3">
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
          <div className="flex items-center gap-1.5 pt-1">
            <span className="text-[11px] text-gray-400 mr-1">快捷档位:</span>
            {quickPresets.map((lev) => (
              <button
                key={lev}
                onClick={() => {
                  setLocalLeverage(lev);
                  handleCommitLeverage(lev);
                }}
                disabled={loading}
                className={`px-2 py-0.5 rounded border text-[11px] font-mono font-bold transition-all ${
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
    );
  }

  // 注释：渲染候选币种池与添加按钮
  function renderCandidateCoinPool() {
    return (
      <div className="py-3 text-xs">
        <div className="flex items-center justify-between mb-2">
          <div>
            <span className="font-medium text-gray-300">监控候选币种池</span>
            <span className="text-gray-500 ml-1.5 text-[11px]">
              (已监控 <span className="text-crypto-green font-bold font-mono">{selectedCoins.length}</span> / 候选池共 {candidateCoins.length} 币种)
            </span>
          </div>
          <button
            onClick={() => setIsAddModalOpen(true)}
            className="flex items-center gap-1 px-2.5 py-1 rounded-md bg-yellow-500/10 hover:bg-yellow-500/20 text-yellow-400 border border-yellow-500/40 text-[11px] font-semibold transition-all shadow-sm"
          >
            <Plus className="w-3.5 h-3.5" />
            添加币种
          </button>
        </div>

        <div className="flex flex-wrap gap-2 items-center">
          {candidateCoins.map((coin) => {
            const isSelected = selectedCoins.includes(coin);
            const isDefault = DEFAULT_COINS.includes(coin);
            return (
              <div
                key={coin}
                onClick={() => handleToggleCoin(coin)}
                className={`group relative flex items-center gap-1.5 px-3 py-1.5 rounded-lg border font-mono text-xs font-semibold cursor-pointer transition-all ${
                  isSelected
                    ? 'bg-crypto-green/20 border-crypto-green text-crypto-green shadow-sm'
                    : 'bg-gray-800/90 border-gray-700 text-gray-400 hover:text-gray-200 hover:border-gray-600'
                }`}
                title={isSelected ? '已在实时监控轮动池中，点击取消监控' : '未开启监控，点击加入实时轮动池'}
              >
                <span className={`w-1.5 h-1.5 rounded-full ${isSelected ? 'bg-crypto-green' : 'bg-gray-500'}`} />
                <span>{coin}</span>

                {/* 非默认币种支持移除 */}
                {!isDefault && (
                  <button
                    onClick={(e) => handleRemoveCandidateCoin(e, coin)}
                    className="ml-0.5 p-0.5 rounded text-gray-500 hover:text-red-400 hover:bg-gray-700/60 transition-colors"
                    title="从候选池中移除此代币"
                  >
                    <X className="w-3 h-3" />
                  </button>
                )}
              </div>
            );
          })}
        </div>

        <div className="mt-2 text-[11px] text-gray-500">
          💡 提示：绿色表示正在实时轮动监控，灰色为待选候选。点击标签可切换是否纳入监控；自定义币种可点击小叉移除。
        </div>
      </div>
    );
  }

  return (
    <div className="bg-crypto-card border border-crypto-border rounded-xl p-5 shadow-lg">
      <div className="flex items-center gap-2 mb-4 text-sm font-bold text-gray-200">
        <Sliders className="w-4 h-4 text-yellow-500" />
        量化运行与风控参数
      </div>

      {renderMainToggle()}
      {renderEnvironmentToggle()}
      {renderLeverageSlider()}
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
