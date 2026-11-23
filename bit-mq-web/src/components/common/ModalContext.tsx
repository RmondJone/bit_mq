'use client';

import React, { createContext, useContext, useState, useRef } from 'react';
import { CustomDialog, DialogType } from './CustomDialog';

export interface ModalOptions {
  title?: string;
  content: string;
  type?: DialogType;
  confirmText?: string;
  cancelText?: string;
}

export interface ModalContextValue {
  alert: (contentOrOptions: string | ModalOptions, title?: string) => Promise<void>;
  confirm: (contentOrOptions: string | ModalOptions, title?: string) => Promise<boolean>;
  success: (content: string, title?: string) => Promise<void>;
  error: (content: string, title?: string) => Promise<void>;
  warning: (content: string, title?: string) => Promise<void>;
  info: (content: string, title?: string) => Promise<void>;
}

const ModalContext = createContext<ModalContextValue | null>(null);

interface DialogState {
  isOpen: boolean;
  type: DialogType;
  title?: string;
  content: string;
  isConfirm: boolean;
  confirmText?: string;
  cancelText?: string;
}

const DEFAULT_STATE: DialogState = {
  isOpen: false,
  type: 'info',
  title: undefined,
  content: '',
  isConfirm: false,
  confirmText: '确定',
  cancelText: '取消',
};

// 注释：规范化弹窗入参配置
// 时间：2026/11/23
// 作者：郭翰林
function normalizeOptions(
  contentOrOptions: string | ModalOptions,
  defaultTitle?: string,
  defaultType: DialogType = 'info',
  isConfirm = false
): {
  title?: string;
  content: string;
  type: DialogType;
  confirmText?: string;
  cancelText?: string;
} {
  if (typeof contentOrOptions === 'string') {
    return {
      title: defaultTitle,
      content: contentOrOptions,
      type: defaultType,
      confirmText: isConfirm ? '确认' : '我知道了',
      cancelText: '取消',
    };
  }
  return {
    title: contentOrOptions.title ?? defaultTitle,
    content: contentOrOptions.content,
    type: contentOrOptions.type ?? defaultType,
    confirmText: contentOrOptions.confirmText ?? (isConfirm ? '确认' : '我知道了'),
    cancelText: contentOrOptions.cancelText ?? '取消',
  };
}

// 注释：全局自定义弹窗 Provider
// 时间：2026/11/23
// 作者：郭翰林
export function ModalProvider({ children }: { children: React.ReactNode }) {
  const [dialogState, setDialogState] = useState<DialogState>(DEFAULT_STATE);
  const resolverRef = useRef<((value: any) => void) | null>(null);

  // 注释：处理弹窗确认回调
  // 时间：2026/11/23
  // 作者：郭翰林
  function handleConfirm() {
    if (resolverRef.current) {
      resolverRef.current(true);
      resolverRef.current = null;
    }
    setDialogState((prev) => ({ ...prev, isOpen: false }));
  }

  // 注释：处理弹窗取消或关闭回调
  // 时间：2026/11/23
  // 作者：郭翰林
  function handleCancel() {
    if (resolverRef.current) {
      resolverRef.current(false);
      resolverRef.current = null;
    }
    setDialogState((prev) => ({ ...prev, isOpen: false }));
  }

  // 注释：唤起自定义提示弹窗 (替换原生 alert)
  // 时间：2026/11/23
  // 作者：郭翰林
  function alert(contentOrOptions: string | ModalOptions, title?: string): Promise<void> {
    const opts = normalizeOptions(contentOrOptions, title, 'info', false);
    return new Promise<void>((resolve) => {
      resolverRef.current = () => resolve();
      setDialogState({
        isOpen: true,
        type: opts.type,
        title: opts.title,
        content: opts.content,
        isConfirm: false,
        confirmText: opts.confirmText,
        cancelText: opts.cancelText,
      });
    });
  }

  // 注释：唤起自定义确认弹窗 (替换原生 confirm)
  // 时间：2026/11/23
  // 作者：郭翰林
  function confirm(contentOrOptions: string | ModalOptions, title?: string): Promise<boolean> {
    const opts = normalizeOptions(contentOrOptions, title, 'warning', true);
    return new Promise<boolean>((resolve) => {
      resolverRef.current = (val: boolean) => resolve(val);
      setDialogState({
        isOpen: true,
        type: opts.type,
        title: opts.title,
        content: opts.content,
        isConfirm: true,
        confirmText: opts.confirmText,
        cancelText: opts.cancelText,
      });
    });
  }

  // 注释：快捷成功弹窗
  // 时间：2026/11/23
  // 作者：郭翰林
  function success(content: string, title?: string): Promise<void> {
    return alert({ content, title, type: 'success', confirmText: '完成' });
  }

  // 注释：快捷错误弹窗
  // 时间：2026/11/23
  // 作者：郭翰林
  function error(content: string, title?: string): Promise<void> {
    return alert({ content, title, type: 'error', confirmText: '关闭' });
  }

  // 注释：快捷警告弹窗
  // 时间：2026/11/23
  // 作者：郭翰林
  function warning(content: string, title?: string): Promise<void> {
    return alert({ content, title, type: 'warning', confirmText: '我知道了' });
  }

  // 注释：快捷信息弹窗
  // 时间：2026/11/23
  // 作者：郭翰林
  function info(content: string, title?: string): Promise<void> {
    return alert({ content, title, type: 'info', confirmText: '确定' });
  }

  const contextValue: ModalContextValue = {
    alert,
    confirm,
    success,
    error,
    warning,
    info,
  };

  return (
    <ModalContext.Provider value={contextValue}>
      {children}
      <CustomDialog
        isOpen={dialogState.isOpen}
        type={dialogState.type}
        title={dialogState.title}
        content={dialogState.content}
        isConfirm={dialogState.isConfirm}
        confirmText={dialogState.confirmText}
        cancelText={dialogState.cancelText}
        onConfirm={handleConfirm}
        onCancel={handleCancel}
      />
    </ModalContext.Provider>
  );
}

// 注释：获取全局弹窗控制 Hook
// 时间：2026/11/23
// 作者：郭翰林
export function useModal(): ModalContextValue {
  const context = useContext(ModalContext);
  if (!context) {
    throw new Error('useModal 必须在 ModalProvider 内部使用');
  }
  return context;
}
