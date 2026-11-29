'use client';

import React, { useEffect, useRef, useState } from 'react';
import { AlertCircle, Check, Copy } from 'lucide-react';
import { copyTextToClipboard, selectElementText } from '@/lib/utils/clipboard';

interface CopyButtonProps {
  text: string;
  label?: string;
  copiedLabel?: string;
  failedLabel?: string;
  className?: string;
  stopPropagation?: boolean;
  targetRef?: React.RefObject<HTMLElement>;
  disabled?: boolean;
  title?: string;
}

type CopyStatus = 'idle' | 'copied' | 'failed';

// 注释：通用移动端兼容复制按钮组件（支持 Clipboard API 降级与选区兜底提示）
// 时间：2026/11/29
// 作者：郭翰林
export function CopyButton({
  text,
  label = '复制',
  copiedLabel = '已复制',
  failedLabel = '已选中请长按复制',
  className = '',
  stopPropagation = true,
  targetRef,
  disabled = false,
  title = '复制到剪贴板',
}: CopyButtonProps) {
  const [status, setStatus] = useState<CopyStatus>('idle');
  const timerRef = useRef<number | null>(null);

  useEffect(function cleanupTimer() {
    return function clearExistingTimer() {
      if (timerRef.current !== null) {
        window.clearTimeout(timerRef.current);
      }
    };
  }, []);

  // 注释：重置复制状态定时器
  function scheduleReset(delayMs: number) {
    if (timerRef.current !== null) {
      window.clearTimeout(timerRef.current);
    }
    timerRef.current = window.setTimeout(function resetStatus() {
      setStatus('idle');
      timerRef.current = null;
    }, delayMs);
  }

  // 注释：执行点击复制操作（含移动端降级与文本选中兜底）
  async function handleCopyClick(e: React.MouseEvent<HTMLButtonElement>) {
    if (stopPropagation) {
      e.stopPropagation();
    }
    if (!text || disabled) {
      return;
    }

    const ok = await copyTextToClipboard(text);
    if (ok) {
      setStatus('copied');
      scheduleReset(1800);
      return;
    }

    if (targetRef?.current) {
      selectElementText(targetRef.current);
    }
    setStatus('failed');
    scheduleReset(2600);
  }

  const isDisabled = disabled || !text;
  const statusStyle =
    status === 'copied'
      ? 'bg-emerald-950/70 border-crypto-green/60 text-crypto-green'
      : status === 'failed'
      ? 'bg-amber-950/70 border-amber-500/60 text-amber-300'
      : 'bg-gray-800/90 hover:bg-gray-700 active:bg-gray-700 border-gray-700 text-gray-200';

  return (
    <button
      type="button"
      disabled={isDisabled}
      onClick={handleCopyClick}
      title={title}
      className={`inline-flex items-center justify-center gap-1 px-2.5 py-1 min-h-[28px] rounded-md text-[11px] font-medium border transition-all touch-manipulation active:scale-95 disabled:opacity-40 disabled:active:scale-100 shrink-0 whitespace-nowrap ${statusStyle} ${className}`}
    >
      {status === 'copied' ? (
        <Check className="w-3 h-3 shrink-0" />
      ) : status === 'failed' ? (
        <AlertCircle className="w-3 h-3 shrink-0" />
      ) : (
        <Copy className="w-3 h-3 shrink-0" />
      )}
      <span>{status === 'copied' ? copiedLabel : status === 'failed' ? failedLabel : label}</span>
    </button>
  );
}
