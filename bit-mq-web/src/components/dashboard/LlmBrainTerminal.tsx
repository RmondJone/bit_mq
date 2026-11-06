'use client';

import React, { useState, useEffect } from 'react';
import { Cpu, Sparkles, RefreshCw, CheckCircle2, AlertOctagon } from 'lucide-react';
import { LlmDecisionLogItem } from '@/lib/modules/quant/models/response/llmDecision.response';
import { NetWorkController } from '@/lib/axios/NetWorkController';

interface Props {
  currentProvider?: string;
  latestDecision?: string;
  latestConfidence?: number;
  onRefresh: () => void;
}

const PROVIDERS = ['DEEPSEEK', 'OPENAI', 'CLAUDE', 'GEMINI'];

// 注释：大模型量化决策思维终端
// 时间：2026/11/6
// 作者：BitQuant
export function LlmBrainTerminal({ currentProvider = 'DEEPSEEK', latestDecision = 'HOLD', latestConfidence = 80, onRefresh }: Props) {
  const [logs, setLogs] = useState<LlmDecisionLogItem[]>([]);
  const [testing, setTesting] = useState(false);

  useEffect(() => {
    fetchHistory();
  }, []);

  async function fetchHistory() {
    try {
      const res = await NetWorkController.getLlmDecisionHistory();
      if (res?.data?.list) {
        setLogs(res.data.list.slice(0, 10));
      }
    } catch (e) {
      console.warn('获取大模型日志失败:', e);
    }
  }

  // 注释：切换选用的大模型服务商
  async function handleSwitchProvider(provider: string) {
    try {
      await NetWorkController.updateStrategyConfig({ llmProvider: provider });
      onRefresh();
    } catch (e: any) {
      alert('切换大模型失败: ' + e.message);
    }
  }

  // 注释：手动触发一次大模型评估推演
  async function handleTriggerEvaluate() {
    setTesting(true);
    try {
      const res = await NetWorkController.evaluateSymbol({ symbol: 'BTCUSDT' });
      alert(`【${res.data.decision}】置信度 ${res.data.confidence}%\n理由: ${res.data.reasoning}`);
      fetchHistory();
      onRefresh();
    } catch (e: any) {
      alert('评估异常: ' + e.message);
    } finally {
      setTesting(false);
    }
  }

  // 注释：绘制头部与模型切换器
  function renderHeader() {
    return (
      <div className="flex flex-col sm:flex-row sm:items-center justify-between pb-3 border-b border-crypto-border gap-2">
        <div className="flex items-center gap-2">
          <Cpu className="w-4 h-4 text-purple-400" />
          <span className="text-sm font-bold text-gray-200">LLM 量化决策大脑终端</span>
        </div>

        <div className="flex items-center gap-2">
          <div className="flex rounded border border-crypto-border overflow-hidden text-[11px]">
            {PROVIDERS.map((p) => (
              <button
                key={p}
                onClick={() => handleSwitchProvider(p)}
                className={`px-2.5 py-1 font-medium transition-all ${currentProvider === p ? 'bg-purple-900/60 text-purple-300 font-bold' : 'bg-gray-800 text-gray-400 hover:text-white'}`}
              >
                {p}
              </button>
            ))}
          </div>

          <button
            onClick={handleTriggerEvaluate}
            disabled={testing}
            className="flex items-center gap-1 px-2.5 py-1 bg-purple-600 hover:bg-purple-500 text-white text-xs font-semibold rounded shadow transition-all"
          >
            {testing ? <RefreshCw className="w-3.5 h-3.5 animate-spin" /> : <Sparkles className="w-3.5 h-3.5" />}
            即时推演
          </button>
        </div>
      </div>
    );
  }

  // 注释：绘制最新决策快照与思维链流水
  function renderDecisionLogs() {
    return (
      <div className="mt-3 space-y-2 max-h-64 overflow-y-auto pr-1">
        {logs.length === 0 ? (
          <div className="text-xs text-gray-400 text-center py-6">暂无决策日志，点击上方【即时推演】启动测试</div>
        ) : (
          logs.map((item) => {
            const isBuy = item.decision === 'BUY_LONG';
            const isSell = item.decision === 'SELL_SHORT';
            return (
              <div key={item.id} className="p-2.5 rounded bg-gray-900/70 border border-gray-800 text-xs font-mono">
                <div className="flex items-center justify-between mb-1">
                  <div className="flex items-center gap-2">
                    <span className="font-bold text-white">{item.symbol}</span>
                    <span className={`px-1.5 py-0.2 rounded text-[10px] font-bold ${isBuy ? 'bg-crypto-green/20 text-crypto-green' : isSell ? 'bg-crypto-red/20 text-crypto-red' : 'bg-gray-700 text-gray-300'}`}>
                      {item.decision}
                    </span>
                    <span className="text-gray-400">置信度: {item.confidence}%</span>
                  </div>
                  <span className="text-[11px] text-gray-400">{item.createTime?.replace('T', ' ')}</span>
                </div>
                <p className="text-gray-300 text-[11px] leading-relaxed">{item.reasoning}</p>
                {item.riskWarning && (
                  <p className="text-amber-400/90 text-[10px] mt-1 flex items-center gap-1">
                    <AlertOctagon className="w-3 h-3 flex-shrink-0" />
                    {item.riskWarning}
                  </p>
                )}
              </div>
            );
          })
        )}
      </div>
    );
  }

  return (
    <div className="bg-crypto-card border border-crypto-border rounded-xl p-5 shadow-lg">
      {renderHeader()}
      {renderDecisionLogs()}
    </div>
  );
}
