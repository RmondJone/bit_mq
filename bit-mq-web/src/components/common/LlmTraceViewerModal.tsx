'use client';

import React, { useEffect, useRef, useState } from 'react';
import {
  BrainCircuit,
  FileText,
  Loader2,
  MessageSquareCode,
  X,
} from 'lucide-react';
import { CopyButton } from '@/components/common/CopyButton';

export type LlmTraceTab = 'all' | 'prompt' | 'response';

export interface LlmTraceViewerData {
  title: string;
  badgeText?: string;
  badgeTone?: 'green' | 'red' | 'yellow' | 'orange';
  provider?: string;
  confidence?: number;
  timeLabel?: string;
  timeValue?: string;
  llmPrompt?: string;
  llmRawResponse?: string;
  fallbackReason?: string;
  promptEmptyText?: string;
  responseEmptyText?: string;
}

interface Props {
  open: boolean;
  loading?: boolean;
  errorMsg?: string;
  data: LlmTraceViewerData | null;
  onClose: () => void;
}

// 注释：通用 LLM 提示词与分析返回内容对照查看弹窗组件
// 时间：2026/11/26
// 作者：郭翰林
export function LlmTraceViewerModal({ open, loading = false, errorMsg = '', data, onClose }: Props) {
  const [activeTab, setActiveTab] = useState<LlmTraceTab>('all');
  const promptPreRef = useRef<HTMLPreElement>(null);
  const responsePreRef = useRef<HTMLPreElement>(null);

  useEffect(() => {
    if (open) {
      setActiveTab('all');
    }
  }, [open, data?.title, data?.timeValue]);

  useEffect(() => {
    if (!open) {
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
  }, [open, onClose]);

  if (!open || !data) {
    return null;
  }

  // 注释：切换查看标签页
  function handleSelectTab(tab: LlmTraceTab) {
    setActiveTab(tab);
  }

  // 注释：格式化展示原始响应内容（若是 JSON 则自动缩进美化）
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

  // 注释：解析决策标签颜色样式
  function resolveBadgeClass(tone?: 'green' | 'red' | 'yellow' | 'orange') {
    if (tone === 'green') {
      return 'bg-crypto-green/20 text-crypto-green border border-crypto-green/30';
    }
    if (tone === 'red') {
      return 'bg-crypto-red/20 text-crypto-red border border-crypto-red/30';
    }
    if (tone === 'orange') {
      return 'bg-orange-500/20 text-orange-300 border border-orange-500/40';
    }
    return 'bg-yellow-500/20 text-yellow-300 border border-yellow-500/40';
  }

  // 注释：渲染弹窗头部信息
  function renderHeader() {
    const provider = data?.provider || 'Autonomous-Quant-Brain';
    const confidence = data?.confidence;
    const timeText = data?.timeValue ? data.timeValue.replace('T', ' ') : '';

    return (
      <div className="flex items-start justify-between gap-2.5 px-3.5 py-3 sm:px-5 sm:py-4 border-b border-crypto-border bg-gray-900/50 shrink-0">
        <div className="flex flex-col gap-1.5 min-w-0">
          <div className="flex items-center gap-2 flex-wrap">
            <div className="w-7 h-7 sm:w-8 sm:h-8 rounded-lg bg-purple-900/40 border border-purple-500/40 flex items-center justify-center text-purple-300 flex-shrink-0">
              <BrainCircuit className="w-4 h-4" />
            </div>
            <h3 className="text-sm sm:text-base font-bold text-white font-mono break-words">{data?.title}</h3>
            {data?.badgeText && (
              <span className={`px-2 py-0.5 rounded text-[11px] font-bold ${resolveBadgeClass(data.badgeTone)}`}>
                {data.badgeText}
              </span>
            )}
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
            {timeText && (
              <span>
                {data?.timeLabel || '时间'}: {timeText}
              </span>
            )}
          </div>
        </div>

        <button
          type="button"
          onClick={onClose}
          className="p-2 sm:p-1.5 rounded-lg text-gray-400 hover:text-white hover:bg-gray-800 transition-colors flex-shrink-0 touch-manipulation"
          title="关闭"
        >
          <X className="w-4 h-4" />
        </button>
      </div>
    );
  }

  // 注释：渲染视图切换栏
  function renderTabBar() {
    const tabs: { key: LlmTraceTab; label: string }[] = [
      { key: 'all', label: '分栏对照 (全部)' },
      { key: 'prompt', label: '丢给 LLM 的提示词' },
      { key: 'response', label: 'LLM 分析返回内容' },
    ];

    return (
      <div className="flex items-center justify-between gap-2 px-3.5 py-2 sm:px-5 sm:py-2.5 border-b border-crypto-border bg-gray-900/30 shrink-0">
        <div className="flex items-center gap-1.5 sm:gap-2 overflow-x-auto no-scrollbar">
          {tabs.map((tab) => {
            const isActive = activeTab === tab.key;
            return (
              <button
                key={tab.key}
                type="button"
                onClick={() => handleSelectTab(tab.key)}
                className={`px-2.5 sm:px-3 py-1 rounded-lg text-xs font-semibold transition-all border whitespace-nowrap shrink-0 touch-manipulation ${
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
        <span className="text-[11px] text-gray-500 font-mono hidden sm:inline shrink-0">
          用于回溯分析决策入参质量与提示词调优
        </span>
      </div>
    );
  }

  // 注释：渲染单个文本内容面板（提示词或返回内容）
  function renderContentPanel(params: {
    panelKey: string;
    title: string;
    icon: React.ReactNode;
    content: string;
    emptyText: string;
    accentClass: string;
    preRef: React.RefObject<HTMLPreElement>;
  }) {
    const maxHeightClass = activeTab === 'all' ? 'max-h-[38dvh] lg:max-h-[55vh]' : 'max-h-[64dvh] sm:max-h-[65vh]';

    return (
      <div className="flex flex-col rounded-lg border border-crypto-border bg-gray-950/70 overflow-hidden min-h-0">
        <div className="flex items-center justify-between gap-2 px-3 py-2 sm:px-3.5 sm:py-2.5 border-b border-gray-800 bg-gray-900/60 shrink-0">
          <div className={`flex items-center gap-1.5 text-xs font-bold min-w-0 ${params.accentClass}`}>
            {params.icon}
            <span className="truncate">{params.title}</span>
          </div>
          <CopyButton text={params.content} targetRef={params.preRef} />
        </div>
        <pre
          ref={params.preRef}
          style={{ WebkitUserSelect: 'text', WebkitTouchCallout: 'default' }}
          className={`p-3 sm:p-3.5 text-xs text-gray-200 font-mono leading-relaxed whitespace-pre-wrap break-words overflow-y-auto select-text flex-1 ${maxHeightClass}`}
        >
          {params.content || params.emptyText}
        </pre>
      </div>
    );
  }

  // 注释：渲染主体内容区域
  function renderBody() {
    if (loading) {
      return (
        <div className="flex flex-col items-center justify-center py-16 text-gray-400 gap-2">
          <Loader2 className="w-6 h-6 animate-spin text-purple-400" />
          <span className="text-xs font-mono">正在加载 LLM 提示词与分析返回内容...</span>
        </div>
      );
    }

    if (errorMsg) {
      return <div className="p-6 text-center text-xs text-crypto-red font-mono">{errorMsg}</div>;
    }

    const promptText = data?.llmPrompt?.trim() || '';
    const formattedRawResponse = formatResponseDisplay(data?.llmRawResponse);
    const responseText = formattedRawResponse || data?.fallbackReason?.trim() || '';
    const gridColsClass = activeTab === 'all' ? 'grid grid-cols-1 lg:grid-cols-2 gap-3.5 sm:gap-4' : 'grid grid-cols-1 gap-4';

    return (
      <div className={`p-3.5 sm:p-5 overflow-y-auto flex-1 min-h-0 ${gridColsClass}`}>
        {(activeTab === 'all' || activeTab === 'prompt') &&
          renderContentPanel({
            panelKey: 'prompt',
            title: '丢给 LLM 的提示词 (System + User Prompt)',
            icon: <FileText className="w-3.5 h-3.5 text-blue-400 shrink-0" />,
            content: promptText,
            emptyText: data?.promptEmptyText || '暂无提示词记录（可能为本次功能升级前产生的历史记录）。',
            accentClass: 'text-blue-300',
            preRef: promptPreRef,
          })}

        {(activeTab === 'all' || activeTab === 'response') &&
          renderContentPanel({
            panelKey: 'response',
            title: 'LLM 分析返回内容 (Raw Response)',
            icon: <MessageSquareCode className="w-3.5 h-3.5 text-purple-400 shrink-0" />,
            content: responseText,
            emptyText: data?.responseEmptyText || '暂无 LLM 原始返回记录。',
            accentClass: 'text-purple-300',
            preRef: responsePreRef,
          })}
      </div>
    );
  }

  return (
    <div
      className="fixed inset-0 z-[100] flex items-end sm:items-center justify-center p-0 sm:p-4 bg-black/80 backdrop-blur-sm"
      onClick={onClose}
    >
      <div
        className="w-full max-w-5xl max-h-[92dvh] sm:max-h-[88vh] bg-crypto-card border border-crypto-border rounded-t-2xl sm:rounded-xl shadow-2xl overflow-hidden flex flex-col pb-[env(safe-area-inset-bottom)] sm:pb-0"
        onClick={(e) => e.stopPropagation()}
      >
        {renderHeader()}
        {renderTabBar()}
        {renderBody()}
      </div>
    </div>
  );
}
