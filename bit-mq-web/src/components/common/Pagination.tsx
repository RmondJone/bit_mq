'use client';

import React, { useState } from 'react';
import { ChevronLeft, ChevronRight, ChevronsLeft, ChevronsRight } from 'lucide-react';

export interface PaginationProps {
  pageNo: number;
  pageSize: number;
  total: number;
  pageSizeOptions?: number[];
  onPageChange: (newPage: number) => void;
  onPageSizeChange?: (newPageSize: number) => void;
  className?: string;
  disabled?: boolean;
}

// 注释：通用专业暗色风格分页器组件 (支持智能省略折叠、直接跳页、条数切换)
// 时间：2026/11/23
// 作者：郭翰林
export function Pagination({
  pageNo,
  pageSize,
  total,
  pageSizeOptions = [10, 20, 50, 100],
  onPageChange,
  onPageSizeChange,
  className = '',
  disabled = false,
}: PaginationProps) {
  const [jumpPageInput, setJumpPageInput] = useState('');

  const totalPages = Math.max(1, Math.ceil(total / pageSize));

  // 注释：处理跳页切换
  function handlePageClick(targetPage: number) {
    if (disabled || targetPage === pageNo || targetPage < 1 || targetPage > totalPages) {
      return;
    }
    onPageChange(targetPage);
  }

  // 注释：处理上一页
  function handlePrev() {
    if (disabled || pageNo <= 1) return;
    onPageChange(pageNo - 1);
  }

  // 注释：处理下一页
  function handleNext() {
    if (disabled || pageNo >= totalPages) return;
    onPageChange(pageNo + 1);
  }

  // 注释：处理直接输入跳页提交
  function handleJumpSubmit(e: React.FormEvent) {
    e.preventDefault();
    const parsed = parseInt(jumpPageInput.trim(), 10);
    if (!isNaN(parsed) && parsed >= 1 && parsed <= totalPages) {
      onPageChange(parsed);
      setJumpPageInput('');
    }
  }

  // 注释：生成智能折叠页码序列
  function generatePageList(): Array<number | 'dots'> {
    if (totalPages <= 7) {
      const list: number[] = [];
      for (let i = 1; i <= totalPages; i++) list.push(i);
      return list;
    }

    if (pageNo <= 4) {
      return [1, 2, 3, 4, 5, 'dots', totalPages];
    }

    if (pageNo >= totalPages - 3) {
      return [1, 'dots', totalPages - 4, totalPages - 3, totalPages - 2, totalPages - 1, totalPages];
    }

    return [1, 'dots', pageNo - 1, pageNo, pageNo + 1, 'dots', totalPages];
  }

  // 注释：渲染各个页码按钮项
  function renderPageNumbers() {
    const pages = generatePageList();

    return (
      <div className="flex items-center gap-1">
        {pages.map((p, idx) => {
          if (p === 'dots') {
            return (
              <span key={`dots-${idx}`} className="px-1 text-gray-500 font-mono select-none">
                ...
              </span>
            );
          }

          const isCurrent = p === pageNo;
          return (
            <button
              key={`page-${p}`}
              type="button"
              disabled={disabled}
              onClick={() => handlePageClick(p)}
              className={`min-w-[32px] h-8 px-2 rounded text-xs font-mono transition-all flex items-center justify-center ${
                isCurrent
                  ? 'bg-purple-600 text-white font-bold border border-purple-500 shadow-sm'
                  : 'bg-gray-800 text-gray-300 hover:bg-gray-700 hover:text-white border border-gray-700'
              }`}
            >
              {p}
            </button>
          );
        })}
      </div>
    );
  }

  const startRecord = total === 0 ? 0 : (pageNo - 1) * pageSize + 1;
  const endRecord = Math.min(pageNo * pageSize, total);

  return (
    <div
      className={`flex flex-col md:flex-row items-center justify-between gap-3 pt-4 border-t border-crypto-border text-xs text-gray-400 font-mono ${className}`}
    >
      {/* 左侧条数统计与单页限制 */}
      <div className="flex items-center gap-3 flex-wrap">
        <span>
          共 <span className="text-purple-300 font-bold">{total}</span> 条记录
          {total > 0 && (
            <span className="text-gray-500 ml-1.5">
              (当前显示 {startRecord}-{endRecord} 条)
            </span>
          )}
        </span>

        {onPageSizeChange && (
          <div className="flex items-center gap-1.5 pl-2 border-l border-gray-800">
            <span>每页:</span>
            <select
              value={pageSize}
              disabled={disabled}
              onChange={(e) => onPageSizeChange(Number(e.target.value))}
              className="bg-[#131722] border border-gray-700 rounded px-2 py-1 text-xs text-white focus:outline-none focus:border-purple-500"
            >
              {pageSizeOptions.map((opt) => (
                <option key={opt} value={opt}>
                  {opt} 条
                </option>
              ))}
            </select>
          </div>
        )}
      </div>

      {/* 右侧核心翻页与跳页控件 */}
      <div className="flex items-center gap-2 flex-wrap justify-center">
        {/* 首页 */}
        <button
          type="button"
          onClick={() => handlePageClick(1)}
          disabled={pageNo <= 1 || disabled}
          className="p-1.5 rounded bg-gray-800 hover:bg-gray-700 disabled:opacity-30 disabled:hover:bg-gray-800 text-gray-300 border border-gray-700 transition-colors"
          title="首页"
        >
          <ChevronsLeft className="w-4 h-4" />
        </button>

        {/* 上一页 */}
        <button
          type="button"
          onClick={handlePrev}
          disabled={pageNo <= 1 || disabled}
          className="p-1.5 rounded bg-gray-800 hover:bg-gray-700 disabled:opacity-30 disabled:hover:bg-gray-800 text-gray-300 border border-gray-700 transition-colors"
          title="上一页"
        >
          <ChevronLeft className="w-4 h-4" />
        </button>

        {/* 页码序列列表 */}
        {renderPageNumbers()}

        {/* 下一页 */}
        <button
          type="button"
          onClick={handleNext}
          disabled={pageNo >= totalPages || disabled}
          className="p-1.5 rounded bg-gray-800 hover:bg-gray-700 disabled:opacity-30 disabled:hover:bg-gray-800 text-gray-300 border border-gray-700 transition-colors"
          title="下一页"
        >
          <ChevronRight className="w-4 h-4" />
        </button>

        {/* 末页 */}
        <button
          type="button"
          onClick={() => handlePageClick(totalPages)}
          disabled={pageNo >= totalPages || disabled}
          className="p-1.5 rounded bg-gray-800 hover:bg-gray-700 disabled:opacity-30 disabled:hover:bg-gray-800 text-gray-300 border border-gray-700 transition-colors"
          title="末页"
        >
          <ChevronsRight className="w-4 h-4" />
        </button>

        {/* 快速前往指定页 */}
        <form onSubmit={handleJumpSubmit} className="flex items-center gap-1 ml-2 pl-2 border-l border-gray-800">
          <span className="text-[11px] text-gray-500">前往</span>
          <input
            type="text"
            value={jumpPageInput}
            onChange={(e) => setJumpPageInput(e.target.value.replace(/[^0-9]/g, ''))}
            placeholder={String(pageNo)}
            disabled={disabled}
            className="w-11 h-7 bg-[#131722] border border-gray-700 rounded px-1.5 text-center text-xs text-white placeholder-gray-600 focus:outline-none focus:border-purple-500"
          />
          <span className="text-[11px] text-gray-500">页</span>
          <button
            type="submit"
            disabled={disabled || !jumpPageInput}
            className="px-2 py-1 bg-gray-800 hover:bg-gray-700 text-purple-300 text-xs rounded border border-gray-700 disabled:opacity-30"
          >
            跳转
          </button>
        </form>
      </div>
    </div>
  );
}
