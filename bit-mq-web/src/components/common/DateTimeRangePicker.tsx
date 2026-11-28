'use client';

import React, { useState, useEffect, useRef } from 'react';
import { Calendar, Clock, ChevronDown, X, Check, RotateCcw } from 'lucide-react';

export interface DateTimeRangePickerProps {
  startTime?: string;
  endTime?: string;
  onChange: (startTime: string, endTime: string) => void;
  placeholder?: string;
  className?: string;
}

// 注释：时间范围选择器组件 (支持快捷周期预设与原生日期时间精确选择)
// 时间：2026/11/23
// 作者：郭翰林
export function DateTimeRangePicker({
  startTime = '',
  endTime = '',
  onChange,
  placeholder = '选择时间范围 (全部流水)',
  className = '',
}: DateTimeRangePickerProps) {
  const [isOpen, setIsOpen] = useState(false);
  const [tempStart, setTempStart] = useState('');
  const [tempEnd, setTempEnd] = useState('');
  const [activePreset, setActivePreset] = useState<string>('all');

  const containerRef = useRef<HTMLDivElement>(null);

  // 注释：辅助将 Date 格式化为 yyyy-MM-dd HH:mm:ss
  function formatToStandard(d: Date): string {
    const pad = (n: number) => (n < 10 ? '0' + n : String(n));
    const year = d.getFullYear();
    const month = pad(d.getMonth() + 1);
    const day = pad(d.getDate());
    const hours = pad(d.getHours());
    const minutes = pad(d.getMinutes());
    const seconds = pad(d.getSeconds());
    return `${year}-${month}-${day} ${hours}:${minutes}:${seconds}`;
  }

  // 注释：将标准时间字符串转为 datetime-local input 可用的格式 yyyy-MM-ddTHH:mm:ss
  function standardToInput(str?: string): string {
    if (!str) return '';
    const trimmed = str.trim();
    if (!trimmed) return '';
    return trimmed.replace(' ', 'T');
  }

  // 注释：将 datetime-local input 的值转换为标准 yyyy-MM-dd HH:mm:ss 格式
  function inputToStandard(val: string, isEnd: boolean = false): string {
    if (!val) return '';
    const formatted = val.replace('T', ' ');
    // 如果只有分没有秒 (yyyy-MM-dd HH:mm)
    if (formatted.length === 16) {
      return isEnd ? `${formatted}:59` : `${formatted}:00`;
    }
    return formatted;
  }

  // 注释：每次打开面板或外部 props 变动时同步临时状态
  useEffect(() => {
    setTempStart(standardToInput(startTime));
    setTempEnd(standardToInput(endTime));
    if (!startTime && !endTime) {
      setActivePreset('all');
    } else {
      setActivePreset('');
    }
  }, [startTime, endTime, isOpen]);

  // 注释：处理外部点击与 ESC 键监听
  useEffect(() => {
    function handleClickOutside(event: MouseEvent) {
      if (containerRef.current && !containerRef.current.contains(event.target as Node)) {
        setIsOpen(false);
      }
    }

    function handleKeyDown(event: KeyboardEvent) {
      if (event.key === 'Escape') {
        setIsOpen(false);
      }
    }

    if (isOpen) {
      document.addEventListener('mousedown', handleClickOutside);
      document.addEventListener('keydown', handleKeyDown);
    }
    return () => {
      document.removeEventListener('mousedown', handleClickOutside);
      document.removeEventListener('keydown', handleKeyDown);
    };
  }, [isOpen]);

  // 注释：处理切换展开收起面板
  function handleToggleOpen() {
    setIsOpen((prev) => !prev);
  }

  // 注释：处理快捷时间范围选择并直接应用
  function handleApplyPreset(preset: 'all' | 'today' | '24h' | '3days' | '7days' | '30days') {
    setActivePreset(preset);
    const now = new Date();
    if (preset === 'all') {
      onChange('', '');
      setIsOpen(false);
      return;
    }

    let startStr = '';
    const endStr = formatToStandard(now);

    if (preset === 'today') {
      const todayStart = new Date(now.getFullYear(), now.getMonth(), now.getDate(), 0, 0, 0);
      startStr = formatToStandard(todayStart);
    } else if (preset === '24h') {
      const past24h = new Date(now.getTime() - 24 * 60 * 60 * 1000);
      startStr = formatToStandard(past24h);
    } else if (preset === '3days') {
      const past3d = new Date(now.getTime() - 3 * 24 * 60 * 60 * 1000);
      startStr = formatToStandard(past3d);
    } else if (preset === '7days') {
      const past7d = new Date(now.getTime() - 7 * 24 * 60 * 60 * 1000);
      startStr = formatToStandard(past7d);
    } else if (preset === '30days') {
      const past30d = new Date(now.getTime() - 30 * 24 * 60 * 60 * 1000);
      startStr = formatToStandard(past30d);
    }

    onChange(startStr, endStr);
    setIsOpen(false);
  }

  // 注释：处理一键清空重置
  function handleClear(e?: React.MouseEvent) {
    if (e) e.stopPropagation();
    onChange('', '');
    setActivePreset('all');
    setIsOpen(false);
  }

  // 注释：处理点击确定应用自定义时间范围
  function handleConfirmCustom() {
    const startStr = inputToStandard(tempStart, false);
    const endStr = inputToStandard(tempEnd, true);
    onChange(startStr, endStr);
    setActivePreset('');
    setIsOpen(false);
  }

  // 注释：设置快捷微调时间
  function handleQuickSetStart(type: 'todayStart' | 'now') {
    const now = new Date();
    if (type === 'todayStart') {
      const d = new Date(now.getFullYear(), now.getMonth(), now.getDate(), 0, 0, 0);
      setTempStart(standardToInput(formatToStandard(d)));
    } else {
      setTempStart(standardToInput(formatToStandard(now)));
    }
  }

  // 注释：设置快捷微调截止时间
  function handleQuickSetEnd(type: 'now' | 'todayEnd') {
    const now = new Date();
    if (type === 'todayEnd') {
      const d = new Date(now.getFullYear(), now.getMonth(), now.getDate(), 23, 59, 59);
      setTempEnd(standardToInput(formatToStandard(d)));
    } else {
      setTempEnd(standardToInput(formatToStandard(now)));
    }
  }

  // 注释：渲染快捷时间标签区
  function renderPresetButtons() {
    const presets: Array<{ key: 'all' | 'today' | '24h' | '3days' | '7days' | '30days'; label: string }> = [
      { key: 'all', label: '全部' },
      { key: 'today', label: '今天' },
      { key: '24h', label: '近24小时' },
      { key: '3days', label: '近3天' },
      { key: '7days', label: '近7天' },
      { key: '30days', label: '近30天' },
    ];

    return (
      <div className="p-3 border-b border-gray-800 bg-gray-900/60">
        <div className="flex items-center gap-1.5 flex-wrap">
          <span className="text-[11px] text-gray-400 font-mono mr-1">快捷预设:</span>
          {presets.map((item) => (
            <button
              key={item.key}
              type="button"
              onClick={() => handleApplyPreset(item.key)}
              className={`px-2.5 py-1 text-xs rounded transition-all font-mono ${
                activePreset === item.key
                  ? 'bg-purple-600 text-white font-bold shadow-sm'
                  : 'bg-gray-800 text-gray-300 hover:bg-gray-700 hover:text-white border border-gray-700'
              }`}
            >
              {item.label}
            </button>
          ))}
        </div>
      </div>
    );
  }

  // 注释：渲染自定义日期时间输入行
  function renderCustomInputs() {
    return (
      <div className="p-3.5 space-y-3">
        {/* 起始时间 */}
        <div>
          <div className="flex items-center justify-between mb-1">
            <label className="text-xs text-gray-400 font-mono flex items-center gap-1.5">
              <Clock className="w-3.5 h-3.5 text-purple-400" />
              <span>起始时间</span>
            </label>
            <div className="flex items-center gap-1">
              <button
                type="button"
                onClick={() => handleQuickSetStart('todayStart')}
                className="text-[10px] text-purple-400 hover:text-purple-300 underline font-mono"
              >
                今日零点
              </button>
              <span className="text-gray-600 text-[10px]">|</span>
              <button
                type="button"
                onClick={() => handleQuickSetStart('now')}
                className="text-[10px] text-purple-400 hover:text-purple-300 underline font-mono"
              >
                当前时刻
              </button>
            </div>
          </div>
          <input
            type="datetime-local"
            step="1"
            value={tempStart}
            onChange={(e) => setTempStart(e.target.value)}
            className="w-full bg-[#131722] border border-crypto-border rounded px-2.5 py-1.5 text-xs text-white focus:outline-none focus:border-purple-500 font-mono [color-scheme:dark]"
          />
        </div>

        {/* 截止时间 */}
        <div>
          <div className="flex items-center justify-between mb-1">
            <label className="text-xs text-gray-400 font-mono flex items-center gap-1.5">
              <Clock className="w-3.5 h-3.5 text-purple-400" />
              <span>截止时间</span>
            </label>
            <div className="flex items-center gap-1">
              <button
                type="button"
                onClick={() => handleQuickSetEnd('now')}
                className="text-[10px] text-purple-400 hover:text-purple-300 underline font-mono"
              >
                当前时刻
              </button>
              <span className="text-gray-600 text-[10px]">|</span>
              <button
                type="button"
                onClick={() => handleQuickSetEnd('todayEnd')}
                className="text-[10px] text-purple-400 hover:text-purple-300 underline font-mono"
              >
                今日 23:59
              </button>
            </div>
          </div>
          <input
            type="datetime-local"
            step="1"
            value={tempEnd}
            onChange={(e) => setTempEnd(e.target.value)}
            className="w-full bg-[#131722] border border-crypto-border rounded px-2.5 py-1.5 text-xs text-white focus:outline-none focus:border-purple-500 font-mono [color-scheme:dark]"
          />
        </div>
      </div>
    );
  }

  // 注释：渲染底部确认与重置控制条
  function renderFooterBar() {
    return (
      <div className="flex items-center justify-between px-3.5 py-2.5 bg-gray-950/80 border-t border-gray-800">
        <button
          type="button"
          onClick={handleClear}
          className="flex items-center gap-1 px-2.5 py-1 text-xs text-gray-400 hover:text-white rounded hover:bg-gray-800 transition-colors"
        >
          <RotateCcw className="w-3 h-3" />
          <span>清除条件</span>
        </button>

        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={() => setIsOpen(false)}
            className="px-3 py-1 text-xs text-gray-300 hover:text-white rounded border border-gray-700 hover:bg-gray-800 transition-colors"
          >
            取消
          </button>
          <button
            type="button"
            onClick={handleConfirmCustom}
            className="flex items-center gap-1 px-3.5 py-1 text-xs font-bold text-white bg-purple-600 hover:bg-purple-500 rounded transition-colors shadow-sm"
          >
            <Check className="w-3.5 h-3.5" />
            <span>应用时间</span>
          </button>
        </div>
      </div>
    );
  }

  const hasValue = Boolean(startTime || endTime);

  // 格式化展示文本
  let displayText = placeholder;
  if (hasValue) {
    const s = startTime ? startTime.substring(0, 16) : '最早';
    const e = endTime ? endTime.substring(0, 16) : '至今';
    displayText = `${s} ~ ${e}`;
  }

  return (
    <div ref={containerRef} className={`relative text-left ${className}`}>
      {/* 触发器按钮 */}
      <div
        onClick={handleToggleOpen}
        className={`flex items-center justify-between gap-2 px-3 py-1.5 rounded border cursor-pointer select-none transition-all h-[34px] ${
          hasValue
            ? 'bg-purple-950/40 border-purple-600 text-purple-200'
            : 'bg-[#131722] border-crypto-border text-gray-300 hover:border-gray-600'
        }`}
        title="点击选择推演时间范围"
      >
        <div className="flex items-center gap-2 truncate">
          <Calendar className={`w-3.5 h-3.5 shrink-0 ${hasValue ? 'text-purple-400' : 'text-gray-400'}`} />
          <span className="font-mono text-xs truncate">{displayText}</span>
        </div>

        <div className="flex items-center gap-1 shrink-0">
          {hasValue && (
            <button
              type="button"
              onClick={handleClear}
              className="p-0.5 hover:bg-purple-800/60 rounded-full transition-all text-purple-300 hover:text-white"
              title="清空时间范围"
            >
              <X className="w-3 h-3" />
            </button>
          )}
          <ChevronDown
            className={`w-3.5 h-3.5 text-gray-400 transition-transform ${isOpen ? 'rotate-180' : ''}`}
          />
        </div>
      </div>

      {/* 下拉面板浮层 */}
      {isOpen && (
        <div className="absolute left-0 right-0 sm:right-auto top-full mt-1.5 w-full sm:w-[360px] bg-crypto-card border border-crypto-border rounded-xl shadow-2xl z-50 overflow-hidden">
          {renderPresetButtons()}
          {renderCustomInputs()}
          {renderFooterBar()}
        </div>
      )}
    </div>
  );
}
