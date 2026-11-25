'use client';

import React, { useEffect, useState } from 'react';
import {
  BrainCircuit,
  Check,
  Copy,
  FileText,
  Loader2,
  MessageSquareCode,
  X,
} from 'lucide-react';
import { NetWorkController } from '@/lib/axios/NetWorkController';
import { LivePositionResponse } from '@/lib/modules/quant/models/response/livePosition.response';
import { PositionLlmTraceResponse } from '@/lib/modules/quant/models/response/positionLlmTrace.response';

type TraceTab = 'all' | 'prompt' | 'response';

interface Props {
  position: LivePositionResponse | null;
  onClose: () => void;
}

// 注释：持仓开仓 LLM 提示词与分析返回内容查看弹窗组件
// 时间：2026/11/25
// 作者：郭翰林
export function PositionLlmTraceModal({ position, onClose }: Props) {
  const [traceData, setTraceData] = useState<PositionLlmTraceResponse | null>(null);
  const [loading, setLoading] = useState<boolean>(false);
  const [errorMsg, setErrorMsg] = useState<string>('');
  const [activeTab, setActiveTab] = useState<TraceTab>('all');
  const [copiedKey, setCopiedKey] = useState<string>('');

  useEffect(() => {
    if (!position || !position.id) {
      setTraceData(null);
      setErrorMsg('');
      return;
    }

    let cancelled = false;
    async function loadTraceDetail(positionId: number) {
      setLoading(true);
      setErrorMsg('');
      try {
        const res = await NetWorkController.getPositionLlmTrace(positionId);
        if (!cancelled) {
          setTraceData(res?.data || null);
        }
      } catch (e: any) {
        if (!cancelled) {
          setErrorMsg(e?.message || '获取开仓 LLM 详情失败');
        }
      } finally {
        if (!cancelled) {
          setLoading(false);
        }
      }
    }

    loadTraceDetail(position.id);
    return function cleanup() {
      cancelled = true;
    };
  }, [position?.id]);

  useEffect(() => {
    if (!position) {
      return;
    }
    function handleKeyDown(e: KeyboardEvent) {
      if (e.key === 'Escape') {
        onClose();
      }
    }
    window.addEventListener('keydown', handleKeyDown);
    return function cleanup() {
      window.removeEventListener('keydown', handleKeyDown);
    };
  }, [position, onClose]);

  if (!position) {
    return null;
  }

  // 注释：复制指定文本到剪贴板
  // 时间：2026/11/25
  // 作者：郭翰林
  async function handleCopyText(key: string, text: string) {
    if (!text) {
      return;
    }
    try {
      await navigator.clipboard.writeText(text);
      setCopiedKey(key);
      setTimeout(function resetCopied() {
        setCopiedKey('');
      }, 1500);
    } catch (e) {
      console.warn('复制失败:', e);
    }
  }

  // 注释：切换查看标签页
  // 时间：2026/11/25
  // 作者：郭翰林
  function handleSelectTab(tab: TraceTab) {
    setActiveTab(tab);
  }

  // 注释：格式化展示原始响应内容（若是 JSON 则自动缩进美化）
  // 时间：2026/11/25
  // 作者：郭翰林
  function formatResponseDisplay(rawText?: string) {
    if (!rawText || !rawText.trim()) {
      return '';
    }
    const trimmed = rawText.trim();
    if ((trimmed.startsWith('{') && trimmed.endsWith('}')) || (trimmed.startsWith('[') && trimmed.endsWith(']'))) {
      try {
        return JSON.stringify(JSON.parse(trimmed), null, 2);
      } catch {
        return trimmed;
      }
    }
    return trimmed;
  }

  // 注释：渲染弹窗头部信息
  // 时间：2026/11/25
  // 作者：郭翰林
  function renderHeader() {
    const side = traceData?.side || position?.side || 'LONG';
    const isLong = side === 'LONG';
    const provider = traceData?.llmProvider || position?.llmProvider || 'Autonomous-Quant-Brain';
    const confidence = traceData?.confidence ?? position?.confidence;
    const openTime = (traceData?.openTime || position?.openTime || '').replace('T', ' ');

    return (
      <div className="flex items-start justify-between gap-3 px-5 py-4 border-b border-crypto-border bg-gray-900/50">
        <div className="flex flex-col gap-1.5 min-w-0">
          <div className="flex items-center gap-2 flex-wrap">
            <div className="w-8 h-8 rounded-lg bg-purple-900/40 border border-purple-500/40 flex items-center justify-center text-purple-300 flex-shrink-0">
              <BrainCircuit className="w-4 h-4" />
            </div>
            <h3 className="text-base font-bold text-white font-mono">
              {position?.symbol} 开仓 LLM 提示词与分析返回
            </h3>
            <span
              className={`px-2 py-0.5 rounded text-[11px] font-bold ${
                isLong
                  ? 'bg-crypto-green/20 text-crypto-green border border-crypto-green/30'
                  : 'bg-crypto-red/20 text-crypto-red border border-crypto-red/30'
              }`}
            >
              {isLong ? '做多 LONG' : '做空 SHORT'}
            </span>
          </div>
          <div className="flex items-center gap-2 flex-wrap text-[11px] font-mono text-gray-400">
            <span className="px-2 py-0.5 rounded bg-purple-950/60 border border-purple-700/50 text-purple-200">
              模型: {provider}
            </span>
            {confidence !== undefined && confidence !== null && confidence > 0 && (
              <span className="px-2 py-0.5 rounded bg-green-950/60 border border-green-700/50 text-green-300">
                置信度: {confidence}%
              </span>
            )}
            {openTime && <span>开仓时间: {openTime}</span>}
          </div>
        </div>

        <button
          type="button"
          onClick={onClose}
          className="p-1.5 rounded-lg text-gray-400 hover:text-white hover:bg-gray-800 transition-colors flex-shrink-0"
          title="关闭"
        >
          <X className="w-4 h-4" />
        </button>
      </div>
    );
  }

  // 注释：渲染视图切换栏
  // 时间：2026/11/25
  // 作者：郭翰林
  function renderTabBar() {
    const tabs: { key: TraceTab; label: string }[] = [
      { key: 'all', label: '分栏对照 (全部)' },
      { key: 'prompt', label: '丢给 LLM 的提示词' },
      { key: 'response', label: 'LLM 分析返回内容' },
    ];

    return (
      <div className="flex items-center justify-between gap-2 px-5 py-2.5 border-b border-crypto-border bg-gray-900/30">
        <div className="flex items-center gap-2 flex-wrap">
          {tabs.map((tab) => {
            const isActive = activeTab === tab.key;
            return (
              <button
                key={tab.key}
                type="button"
                onClick={() => handleSelectTab(tab.key)}
                className={`px-3 py-1 rounded-lg text-xs font-semibold transition-all border ${
                  isActive
                    ? 'bg-purple-600/25 border-purple-500 text-purple-200'
                    : 'bg-gray-900/60 border-gray-800 text-gray-400 hover:text-gray-200 hover:bg-gray-800'
                }`}
              >
                {tab.label}
              </button>
            );
          })}
        </div>
        <span className="text-[11px] text-gray-500 font-mono hidden sm:inline">
          用于回溯分析开仓入参质量与提示词调优
        </span>
      </div>
    );
  }

  // 注释：渲染单个文本内容面板（提示词或返回内容）
  // 时间：2026/11/25
  // 作者：郭翰林
  function renderContentPanel(params: {
    panelKey: string;
    title: string;
    icon: React.ReactNode;
    content: string;
    emptyText: string;
    accentClass: string;
  }) {
    const isCopied = copiedKey === params.panelKey;
    return (
      <div className="flex flex-col rounded-lg border border-crypto-border bg-gray-950/70 overflow-hidden min-h-0">
        <div className="flex items-center justify-between gap-2 px-3.5 py-2.5 border-b border-gray-800 bg-gray-900/60">
          <div className={`flex items-center gap-1.5 text-xs font-bold ${params.accentClass}`}>
            {params.icon}
            <span>{params.title}</span>
          </div>
          <button
            type="button"
            disabled={!params.content}
            onClick={() => handleCopyText(params.panelKey, params.content)}
            className="flex items-center gap-1 px-2 py-1 rounded text-[11px] bg-gray-800 hover:bg-gray-700 disabled:opacity-40 text-gray-200 border border-gray-700 transition-colors"
          >
            {isCopied ? <Check className="w-3 h-3 text-crypto-green" /> : <Copy className="w-3 h-3" />}
            <span>{isCopied ? '已复制' : '复制'}</span>
          </button>
        </div>
        <pre className="p-3.5 text-xs text-gray-200 font-mono leading-relaxed whitespace-pre-wrap break-words overflow-y-auto max-h-[55vh] flex-1">
          {params.content || params.emptyText}
        </pre>
      </div>
    );
  }

  // 注释：渲染主体内容区域
  // 时间：2026/11/25
  // 作者：郭翰林
  function renderBody() {
    if (loading) {
      return (
        <div className="flex flex-col items-center justify-center py-16 text-gray-400 gap-2">
          <Loader2 className="w-6 h-6 animate-spin text-purple-400" />
          <span className="text-xs font-mono">正在加载开仓 LLM 提示词与分析返回内容...</span>
        </div>
      );
    }

    if (errorMsg) {
      return (
        <div className="p-6 text-center text-xs text-crypto-red font-mono">
          {errorMsg}
        </div>
      );
    }

    const promptText = traceData?.llmPrompt?.trim() || '';
    const formattedRawResponse = formatResponseDisplay(traceData?.llmRawResponse);
    const responseText = formattedRawResponse || traceData?.openReason?.trim() || position?.openReason?.trim() || '';

    const gridColsClass = activeTab === 'all' ? 'grid grid-cols-1 lg:grid-cols-2 gap-4' : 'grid grid-cols-1 gap-4';

    return (
      <div className={`p-5 overflow-y-auto max-h-[70vh] ${gridColsClass}`}>
        {(activeTab === 'all' || activeTab === 'prompt') &&
          renderContentPanel({
            panelKey: 'prompt',
            title: '丢给 LLM 的提示词 (System + User Prompt)',
            icon: <FileText className="w-3.5 h-3.5 text-blue-400" />,
            content: promptText,
            emptyText: '暂无该持仓的开仓提示词记录（可能为本次功能升级前开立的历史持仓）。',
            accentClass: 'text-blue-300',
          })}

        {(activeTab === 'all' || activeTab === 'response') &&
          renderContentPanel({
            panelKey: 'response',
            title: 'LLM 分析返回内容 (Raw Response)',
            icon: <MessageSquareCode className="w-3.5 h-3.5 text-purple-400" />,
            content: responseText,
            emptyText: '暂无该持仓的 LLM 原始返回记录。',
            accentClass: 'text-purple-300',
          })}
      </div>
    );
  }

  return (
    <div
      className="fixed inset-0 z-[100] flex items-center justify-center p-4 bg-black/80 backdrop-blur-sm"
      onClick={onClose}
    >
      <div
        className="w-full max-w-5xl bg-crypto-card border border-crypto-border rounded-xl shadow-2xl overflow-hidden flex flex-col"
        onClick={(e) => e.stopPropagation()}
      >
        {renderHeader()}
        {renderTabBar()}
        {renderBody()}
      </div>
    </div>
  );
}
