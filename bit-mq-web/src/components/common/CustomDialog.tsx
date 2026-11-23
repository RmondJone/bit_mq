'use client';

import React, { useEffect } from 'react';
import { CheckCircle2, XCircle, AlertTriangle, AlertOctagon, Info, X } from 'lucide-react';

export type DialogType = 'info' | 'success' | 'warning' | 'error' | 'danger';

export interface CustomDialogProps {
  isOpen: boolean;
  type?: DialogType;
  title?: string;
  content: string;
  isConfirm?: boolean;
  confirmText?: string;
  cancelText?: string;
  onConfirm: () => void;
  onCancel: () => void;
}

// 注释：根据弹窗类型获取默认标题
// 时间：2026/11/23
// 作者：郭翰林
function getDefaultTitle(type: DialogType, isConfirm: boolean): string {
  if (isConfirm) {
    return type === 'danger' ? '危险操作确认' : '操作确认';
  }
  switch (type) {
    case 'success':
      return '操作成功';
    case 'error':
      return '发生错误';
    case 'warning':
      return '注意提示';
    case 'danger':
      return '高风险警告';
    case 'info':
    default:
      return '系统提示';
  }
}

// 注释：自定义暗黑量化风格全局弹窗组件
// 时间：2026/11/23
// 作者：郭翰林
export function CustomDialog({
  isOpen,
  type = 'info',
  title,
  content,
  isConfirm = false,
  confirmText = '确定',
  cancelText = '取消',
  onConfirm,
  onCancel,
}: CustomDialogProps) {
  // 注释：监听 ESC 按键关闭弹窗
  useEffect(() => {
    function handleKeyDown(e: KeyboardEvent) {
      if (e.key === 'Escape') {
        onCancel();
      }
    }
    if (isOpen) {
      window.addEventListener('keydown', handleKeyDown);
    }
    return () => {
      window.removeEventListener('keydown', handleKeyDown);
    };
  }, [isOpen, onCancel]);

  if (!isOpen) return null;

  const displayTitle = title || getDefaultTitle(type, isConfirm);

  // 注释：渲染头部图标与标题
  function renderHeader() {
    function renderIcon() {
      switch (type) {
        case 'success':
          return (
            <div className="w-10 h-10 rounded-xl bg-emerald-500/10 border border-emerald-500/30 flex items-center justify-center text-crypto-green flex-shrink-0">
              <CheckCircle2 className="w-5 h-5" />
            </div>
          );
        case 'error':
          return (
            <div className="w-10 h-10 rounded-xl bg-red-500/10 border border-red-500/30 flex items-center justify-center text-crypto-red flex-shrink-0">
              <XCircle className="w-5 h-5" />
            </div>
          );
        case 'warning':
          return (
            <div className="w-10 h-10 rounded-xl bg-yellow-500/10 border border-yellow-500/30 flex items-center justify-center text-yellow-400 flex-shrink-0">
              <AlertTriangle className="w-5 h-5" />
            </div>
          );
        case 'danger':
          return (
            <div className="w-10 h-10 rounded-xl bg-red-950/40 border border-red-600/50 flex items-center justify-center text-crypto-red flex-shrink-0">
              <AlertOctagon className="w-5 h-5" />
            </div>
          );
        case 'info':
        default:
          return (
            <div className="w-10 h-10 rounded-xl bg-blue-500/10 border border-blue-500/30 flex items-center justify-center text-blue-400 flex-shrink-0">
              <Info className="w-5 h-5" />
            </div>
          );
      }
    }

    return (
      <div className="flex items-start justify-between p-5 border-b border-crypto-border">
        <div className="flex items-center gap-3">
          {renderIcon()}
          <div>
            <h3 className="text-base font-bold text-gray-100">{displayTitle}</h3>
            <p className="text-xs text-gray-400 mt-0.5 font-mono">BitQuant System Prompt</p>
          </div>
        </div>
        <button
          type="button"
          onClick={onCancel}
          className="p-1.5 rounded-lg text-gray-400 hover:text-white hover:bg-gray-800 transition-colors"
        >
          <X className="w-4 h-4" />
        </button>
      </div>
    );
  }

  // 注释：渲染弹窗内容区域
  function renderBody() {
    return (
      <div className="p-5 text-sm text-gray-300 leading-relaxed whitespace-pre-line max-h-96 overflow-y-auto">
        {content}
      </div>
    );
  }

  // 注释：渲染弹窗操作按钮区域
  function renderFooter() {
    const isDanger = type === 'danger' || type === 'error';

    return (
      <div className="flex items-center justify-end gap-3 p-4 border-t border-crypto-border bg-gray-900/40">
        {isConfirm && (
          <button
            type="button"
            onClick={onCancel}
            className="px-4 py-2 rounded-lg bg-gray-800 hover:bg-gray-700 text-gray-300 border border-gray-700 text-xs font-semibold transition-colors"
          >
            {cancelText}
          </button>
        )}
        <button
          type="button"
          onClick={onConfirm}
          className={`px-5 py-2 rounded-lg text-xs font-bold transition-all shadow-md ${
            isDanger
              ? 'bg-crypto-red hover:bg-red-600 text-white'
              : 'bg-yellow-500 hover:bg-yellow-400 text-gray-950'
          }`}
          autoFocus
        >
          {confirmText}
        </button>
      </div>
    );
  }

  return (
    <div
      className="fixed inset-0 z-[100] flex items-center justify-center p-4 bg-black/80 backdrop-blur-sm animate-in fade-in duration-150"
      onClick={onCancel}
    >
      <div
        className="w-full max-w-md bg-crypto-card border border-crypto-border rounded-xl shadow-2xl overflow-hidden flex flex-col animate-in zoom-in-95 duration-150"
        onClick={(e) => e.stopPropagation()}
      >
        {renderHeader()}
        {renderBody()}
        {renderFooter()}
      </div>
    </div>
  );
}
