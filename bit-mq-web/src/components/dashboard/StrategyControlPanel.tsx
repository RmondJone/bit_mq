'use client';

import React, { useState } from 'react';
import { Play, Pause, RefreshCw, Layers, Sliders, Shield } from 'lucide-react';
import { StrategyStatusResponse } from '@/lib/modules/quant/models/response/strategyStatus.response';
import { NetWorkController } from '@/lib/axios/NetWorkController';

interface Props {
  status: StrategyStatusResponse | null;
  onRefresh: () => void;
}

const AVAILABLE_COINS = ['BTCUSDT', 'ETHUSDT', 'SOLUSDT', 'BNBUSDT', 'DOGEUSDT'];

// 注释：策略控制与多币种参数面板
// 时间：2026/11/6
// 作者：BitQuant
export function StrategyControlPanel({ status, onRefresh }: Props) {
  const [loading, setLoading] = useState(false);

  const isRunning = status?.strategyStatus === 'RUNNING';
  const isPaper = status?.isPaperMode === 1;
  const currentLeverage = status?.leverage ?? 5;
  const selectedCoins = (status?.targetSymbols || 'BTCUSDT,ETHUSDT,SOLUSDT').split(',');

  // 注释：切换策略启停状态
  async function handleToggleStatus() {
    setLoading(true);
    try {
      if (isRunning) {
        await NetWorkController.stopStrategy();
      } else {
        await NetWorkController.startStrategy();
      }
      onRefresh();
    } catch (e: any) {
      alert('操作失败: ' + e.message);
    } finally {
      setLoading(false);
    }
  }

  // 注释：切换模拟盘与实盘
  async function handleTogglePaperMode() {
    const nextMode = isPaper ? 0 : 1;
    if (nextMode === 0) {
      if (!window.confirm('⚠️ 警告：您即将切换为【实盘交易模式】，量化系统将使用已配置的真实交易所资金下单！确认切换吗？')) {
        return;
      }
    }
    setLoading(true);
    try {
      await NetWorkController.updateStrategyConfig({ isPaperMode: nextMode });
      onRefresh();
    } catch (e: any) {
      alert('切换模式失败: ' + e.message);
    } finally {
      setLoading(false);
    }
  }

  // 注释：更新杠杆倍数
  async function handleLeverageSelect(lev: number) {
    setLoading(true);
    try {
      await NetWorkController.updateStrategyConfig({ leverage: lev });
      onRefresh();
    } catch (e: any) {
      alert('修改杠杆失败: ' + e.message);
    } finally {
      setLoading(false);
    }
  }

  // 注释：切换币种选择
  async function handleToggleCoin(coin: string) {
    let nextList: string[];
    if (selectedCoins.includes(coin)) {
      if (selectedCoins.length <= 1) {
        alert('至少需保留一个监控币种');
        return;
      }
      nextList = selectedCoins.filter((c) => c !== coin);
    } else {
      nextList = [...selectedCoins, coin];
    }
    setLoading(true);
    try {
      await NetWorkController.updateStrategyConfig({ targetSymbols: nextList.join(',') });
      onRefresh();
    } catch (e: any) {
      alert('修改币种池失败: ' + e.message);
    } finally {
      setLoading(false);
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
          className={`flex items-center gap-2 px-5 py-2 rounded-lg text-sm font-bold text-white shadow-md transition-all ${isRunning ? 'bg-crypto-red hover:bg-red-600' : 'bg-crypto-green hover:bg-emerald-600'}`}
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

  return (
    <div className="bg-crypto-card border border-crypto-border rounded-xl p-5 shadow-lg">
      <div className="flex items-center gap-2 mb-4 text-sm font-bold text-gray-200">
        <Sliders className="w-4 h-4 text-yellow-500" />
        量化运行与风控参数
      </div>

      {renderMainToggle()}

      {/* 模拟仓 / 实盘模式切换 */}
      <div className="flex items-center justify-between py-3 border-b border-crypto-border text-xs">
        <div>
          <div className="font-medium text-gray-300">撮合交易环境</div>
          <div className="text-gray-400">测试策略请优先在模拟仓验证滑点与费率</div>
        </div>
        <button
          onClick={handleTogglePaperMode}
          disabled={loading}
          className={`px-3 py-1.5 rounded-lg border font-bold transition-all ${isPaper ? 'bg-amber-900/30 border-amber-600 text-amber-300' : 'bg-blue-900/30 border-blue-600 text-blue-300'}`}
        >
          {isPaper ? '当前: 模拟仓测试' : '当前: 真实交易所实盘'}
        </button>
      </div>

      {/* 杠杆倍数调整 */}
      <div className="py-3 border-b border-crypto-border text-xs">
        <div className="font-medium text-gray-300 mb-2">默认逐仓杠杆 (最大限制 10x 抗穿仓)</div>
        <div className="flex items-center gap-2">
          {[2, 3, 5, 8, 10].map((lev) => (
            <button
              key={lev}
              onClick={() => handleLeverageSelect(lev)}
              className={`px-3 py-1 rounded border text-xs font-mono font-bold transition-all ${currentLeverage === lev ? 'bg-yellow-500/20 border-yellow-500 text-yellow-400' : 'bg-gray-800 border-gray-700 text-gray-400 hover:text-white'}`}
            >
              {lev}x
            </button>
          ))}
        </div>
      </div>

      {/* 币种池选择 */}
      <div className="py-3 text-xs">
        <div className="font-medium text-gray-300 mb-2">监控候选币种池 (自动轮动扫描)</div>
        <div className="flex flex-wrap gap-2">
          {AVAILABLE_COINS.map((coin) => {
            const active = selectedCoins.includes(coin);
            return (
              <button
                key={coin}
                onClick={() => handleToggleCoin(coin)}
                className={`px-2.5 py-1 rounded border font-mono font-medium transition-all ${active ? 'bg-crypto-green/20 border-crypto-green text-crypto-green' : 'bg-gray-800 border-gray-700 text-gray-400 hover:text-gray-300'}`}
              >
                {coin}
              </button>
            );
          })}
        </div>
      </div>
    </div>
  );
}
