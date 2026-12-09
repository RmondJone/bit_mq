'use client';

import React, { useEffect, useState } from 'react';
import Link from 'next/link';
import {
  ArrowLeft,
  CheckCircle2,
  RefreshCw,
  RotateCcw,
  Search,
  X,
  XCircle,
} from 'lucide-react';
import { NetWorkController } from '@/lib/axios/NetWorkController';
import { SymbolSearchFilter } from '@/components/dashboard/SymbolSearchFilter';
import { DateTimeRangePicker } from '@/components/common/DateTimeRangePicker';
import { Pagination } from '@/components/common/Pagination';
import type { ShadowDecisionItem } from '@/lib/modules/shadow/models/response/shadowDecision.response';
import type { ShadowDecisionDetailResponse } from '@/lib/modules/shadow/models/response/shadowDecisionDetail.response';
import type { ShadowDecisionPageRequest } from '@/lib/modules/shadow/models/request/shadowDecisionPage.request';

// 注释：格式化方向收益比例（接口返回比例，如 0.0123 表示 1.23%）
// 时间：2026/12/9
// 作者：郭翰林
function formatRatioPct(value?: number | null, digits = 2): string {
  if (value == null || Number.isNaN(Number(value))) {
    return '--';
  }
  const pct = Number(value) * 100;
  return `${pct >= 0 ? '+' : ''}${pct.toFixed(digits)}%`;
}

// 注释：根据收益正负返回颜色
// 时间：2026/12/9
// 作者：郭翰林
function resolveReturnClass(value?: number | null): string {
  if (value == null || Number(value) === 0) {
    return 'text-gray-400';
  }
  return Number(value) > 0 ? 'text-crypto-green' : 'text-crypto-red';
}

// 注释：格式化时间
// 时间：2026/12/9
// 作者：郭翰林
function formatTime(value?: string | null): string {
  if (!value) {
    return '--';
  }
  return value.replace('T', ' ').slice(0, 19);
}

// 注释：格式化强位距离（-1 表示 8% 内无强位）
// 时间：2026/12/9
// 作者：郭翰林
function formatStrongDistance(value?: number | null): string {
  if (value == null) {
    return '--';
  }
  if (Number(value) < 0) {
    return '无强位';
  }
  return `${(Number(value) * 100).toFixed(2)}%`;
}

// 注释：LLM 影子评估历史全量分页页
// 时间：2026/12/9
// 作者：郭翰林
export function ShadowHistoryClient() {
  const [symbol, setSymbol] = useState('');
  const [decision, setDecision] = useState('');
  const [overallPass, setOverallPass] = useState('');
  const [directionalOnly, setDirectionalOnly] = useState('true');
  const [startTime, setStartTime] = useState('');
  const [endTime, setEndTime] = useState('');
  const [pageNo, setPageNo] = useState(1);
  const [pageSize, setPageSize] = useState(20);

  const [list, setList] = useState<ShadowDecisionItem[]>([]);
  const [total, setTotal] = useState(0);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const [detailOpen, setDetailOpen] = useState(false);
  const [detail, setDetail] = useState<ShadowDecisionDetailResponse | null>(null);
  const [detailLoading, setDetailLoading] = useState(false);
  const [detailError, setDetailError] = useState<string | null>(null);

  useEffect(function loadOnMount() {
    fetchData(1, 20);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  // 注释：加载分页影子决策，overrides 用于重置筛选时即时覆盖旧状态
  // 时间：2026/12/9
  // 作者：郭翰林
  async function fetchData(targetPage: number, targetSize: number, overrides?: Partial<ShadowDecisionPageRequest>) {
    setLoading(true);
    setError(null);
    try {
      const request: ShadowDecisionPageRequest = {
        symbol: symbol || undefined,
        decision: decision || undefined,
        directionalOnly: directionalOnly === 'true',
        overallPass: overallPass === '' ? null : Number(overallPass),
        startTime: startTime || undefined,
        endTime: endTime || undefined,
        pageNo: targetPage,
        pageSize: targetSize,
        ...overrides,
      };
      const res = await NetWorkController.getShadowPage(request);
      if (res?.code !== 200 || !res.data) {
        throw new Error(res?.message || '影子分页接口返回异常');
      }
      setList(res.data.list || []);
      setTotal(res.data.total || 0);
    } catch (e) {
      setError(e instanceof Error ? e.message : '影子分页数据加载失败');
      setList([]);
      setTotal(0);
    } finally {
      setLoading(false);
    }
  }

  // 注释：执行查询
  // 时间：2026/12/9
  // 作者：郭翰林
  function handleSearch() {
    setPageNo(1);
    fetchData(1, pageSize);
  }

  // 注释：重置全部筛选条件
  // 时间：2026/12/9
  // 作者：郭翰林
  function handleReset() {
    setSymbol('');
    setDecision('');
    setOverallPass('');
    setDirectionalOnly('true');
    setStartTime('');
    setEndTime('');
    setPageNo(1);
    fetchData(1, pageSize, {
      symbol: undefined,
      decision: undefined,
      directionalOnly: true,
      overallPass: null,
      startTime: undefined,
      endTime: undefined,
    });
  }

  // 注释：时间范围变更
  // 时间：2026/12/9
  // 作者：郭翰林
  function handleTimeRangeChange(nextStart: string, nextEnd: string) {
    setStartTime(nextStart);
    setEndTime(nextEnd);
  }

  // 注释：切换页码
  // 时间：2026/12/9
  // 作者：郭翰林
  function handlePageChange(nextPage: number) {
    setPageNo(nextPage);
    fetchData(nextPage, pageSize);
  }

  // 注释：切换每页条数
  // 时间：2026/12/9
  // 作者：郭翰林
  function handlePageSizeChange(nextSize: number) {
    setPageSize(nextSize);
    setPageNo(1);
    fetchData(1, nextSize);
  }

  // 注释：打开单条详情并按需加载大字段
  // 时间：2026/12/9
  // 作者：郭翰林
  async function handleOpenDetail(item: ShadowDecisionItem) {
    setDetailOpen(true);
    setDetailLoading(true);
    setDetailError(null);
    setDetail(null);
    try {
      const res = await NetWorkController.getShadowDetail(item.id);
      if (res?.code !== 200 || !res.data) {
        throw new Error(res?.message || '影子决策详情加载失败');
      }
      setDetail(res.data);
    } catch (e) {
      setDetailError(e instanceof Error ? e.message : '影子决策详情加载失败');
    } finally {
      setDetailLoading(false);
    }
  }

  // 注释：关闭详情弹层
  // 时间：2026/12/9
  // 作者：郭翰林
  function handleCloseDetail() {
    setDetailOpen(false);
    setDetail(null);
    setDetailError(null);
  }

  // 注释：阻止点击详情内容时冒泡关闭
  // 时间：2026/12/9
  // 作者：郭翰林
  function handleStopPropagation(event: React.MouseEvent) {
    event.stopPropagation();
  }

  // 注释：渲染顶部标题与返回入口
  // 时间：2026/12/9
  // 作者：郭翰林
  function renderHeader() {
    return (
      <div className="flex flex-col gap-3 border-b border-crypto-border pb-4 sm:flex-row sm:items-center sm:justify-between">
        <div className="flex items-center gap-2">
          <Link
            href="/"
            className="flex items-center gap-1 rounded-md border border-crypto-border bg-[#0b0e11] px-2 py-1 text-[11px] text-gray-300 hover:border-cyan-700 hover:text-cyan-300"
          >
            <ArrowLeft className="h-3.5 w-3.5" />
            返回首页
          </Link>
          <div className="flex items-center gap-1.5">
            <span className="text-sm font-bold text-gray-200">LLM 影子评估历史</span>
            <span className="text-[10px] text-crypto-muted">全量分页 · 方向收益 · 门禁对比</span>
          </div>
        </div>
        <div className="flex items-center gap-2">
          <span className="text-[10px] text-crypto-muted font-mono">共 {total.toLocaleString('zh-CN')} 条</span>
          <button
            type="button"
            onClick={handleSearch}
            disabled={loading}
            className="flex items-center gap-1 rounded-md border border-crypto-border bg-[#0b0e11] px-2 py-1 text-[10px] text-gray-300 hover:border-cyan-700 hover:text-cyan-300 disabled:opacity-50"
          >
            <RefreshCw className={`h-3.5 w-3.5 ${loading ? 'animate-spin' : ''}`} />
            刷新
          </button>
        </div>
      </div>
    );
  }

  // 注释：渲染筛选条件
  // 时间：2026/12/9
  // 作者：郭翰林
  function renderFilters() {
    return (
      <div className="flex flex-col gap-2 rounded-lg border border-crypto-border bg-[#0b0e11] p-3">
        <div className="flex flex-wrap items-center gap-2">
          <SymbolSearchFilter value={symbol} onChange={setSymbol} />
          <select
            value={decision}
            onChange={function handleDecisionChange(event: React.ChangeEvent<HTMLSelectElement>) { setDecision(event.target.value); }}
            className="h-9 rounded-md border border-crypto-border bg-[#0b0e11] px-3 text-xs text-gray-200 outline-none focus:border-cyan-700"
          >
            <option value="">全部方向</option>
            <option value="BUY_LONG">做多</option>
            <option value="SELL_SHORT">做空</option>
            <option value="HOLD">观望</option>
            <option value="CLOSE">离场</option>
          </select>
          <select
            value={directionalOnly}
            onChange={function handleDirectionalChange(event: React.ChangeEvent<HTMLSelectElement>) { setDirectionalOnly(event.target.value); }}
            className="h-9 rounded-md border border-crypto-border bg-[#0b0e11] px-3 text-xs text-gray-200 outline-none focus:border-cyan-700"
          >
            <option value="true">仅方向性</option>
            <option value="false">全部决策</option>
          </select>
          <select
            value={overallPass}
            onChange={function handlePassChange(event: React.ChangeEvent<HTMLSelectElement>) { setOverallPass(event.target.value); }}
            className="h-9 rounded-md border border-crypto-border bg-[#0b0e11] px-3 text-xs text-gray-200 outline-none focus:border-cyan-700"
          >
            <option value="">全部门禁</option>
            <option value="1">综合放行</option>
            <option value="0">综合拦截</option>
          </select>
          <DateTimeRangePicker
            startTime={startTime}
            endTime={endTime}
            onChange={handleTimeRangeChange}
            placeholder="选择时间范围"
          />
        </div>
        <div className="flex items-center gap-2">
          <button
            type="button"
            onClick={handleSearch}
            disabled={loading}
            className="flex items-center gap-1 rounded-md border border-cyan-800 bg-cyan-950/40 px-3 py-1.5 text-[11px] text-cyan-300 hover:border-cyan-600 disabled:opacity-50"
          >
            <Search className="h-3.5 w-3.5" />
            查询
          </button>
          <button
            type="button"
            onClick={handleReset}
            disabled={loading}
            className="flex items-center gap-1 rounded-md border border-crypto-border bg-[#0b0e11] px-3 py-1.5 text-[11px] text-gray-300 hover:border-gray-600 disabled:opacity-50"
          >
            <RotateCcw className="h-3.5 w-3.5" />
            重置
          </button>
        </div>
      </div>
    );
  }

  // 注释：渲染门禁放行/拦截徽标
  // 时间：2026/12/9
  // 作者：郭翰林
  function renderPassBadge(value?: number | null) {
    if (value === 1) {
      return (
        <span className="inline-flex items-center gap-1 text-[10px] text-crypto-green">
          <CheckCircle2 className="h-3.5 w-3.5" />
          放行
        </span>
      );
    }
    if (value === 0) {
      return (
        <span className="inline-flex items-center gap-1 text-[10px] text-crypto-red">
          <XCircle className="h-3.5 w-3.5" />
          拦截
        </span>
      );
    }
    return <span className="text-[10px] text-gray-500">--</span>;
  }

  // 注释：渲染信号徽标
  // 时间：2026/12/9
  // 作者：郭翰林
  function renderSignalBadge(value: string) {
    if (value === 'BUY_LONG') {
      return <span className="rounded border border-green-800/60 bg-green-950/40 px-1.5 py-0.5 text-[10px] font-bold text-green-400">做多</span>;
    }
    if (value === 'SELL_SHORT') {
      return <span className="rounded border border-red-800/60 bg-red-950/30 px-1.5 py-0.5 text-[10px] font-bold text-red-400">做空</span>;
    }
    return <span className="rounded border border-gray-700 bg-gray-800/60 px-1.5 py-0.5 text-[10px] font-bold text-gray-400">{value}</span>;
  }

  // 注释：渲染方向是否正确徽标
  // 时间：2026/12/9
  // 作者：郭翰林
  function renderCorrectBadge(value?: number | null) {
    if (value === 1) {
      return <span className="text-crypto-green">✓</span>;
    }
    if (value === 0) {
      return <span className="text-crypto-red">✗</span>;
    }
    return <span className="text-gray-500">--</span>;
  }

  // 注释：渲染单行影子决策
  // 时间：2026/12/9
  // 作者：郭翰林
  function renderRow(item: ShadowDecisionItem) {
    return (
      <tr key={item.id} className={`border-t border-crypto-border/60 ${item.overallPass === 0 ? 'bg-red-950/10' : ''}`}>
        <td className="whitespace-nowrap px-2.5 py-2 font-mono text-gray-400">{formatTime(item.createTime)}</td>
        <td className="whitespace-nowrap px-2.5 py-2 font-mono text-gray-200">{item.symbol}</td>
        <td className="whitespace-nowrap px-2.5 py-2">{renderSignalBadge(item.decision)}</td>
        <td className="whitespace-nowrap px-2.5 py-2 font-mono text-gray-300">{item.confidence}</td>
        <td className="whitespace-nowrap px-2.5 py-2">{renderPassBadge(item.oldSpacePass)}</td>
        <td className="whitespace-nowrap px-2.5 py-2">{renderPassBadge(item.newSpacePass)}</td>
        <td className="whitespace-nowrap px-2.5 py-2">{renderPassBadge(item.overallPass)}</td>
        <td className={`whitespace-nowrap px-2.5 py-2 font-mono ${resolveReturnClass(item.forward1hPct)}`}>{formatRatioPct(item.forward1hPct)}</td>
        <td className={`whitespace-nowrap px-2.5 py-2 font-mono ${resolveReturnClass(item.forward4hPct)}`}>{formatRatioPct(item.forward4hPct)}</td>
        <td className={`whitespace-nowrap px-2.5 py-2 font-mono ${resolveReturnClass(item.forward24hPct)}`}>{formatRatioPct(item.forward24hPct)}</td>
        <td className="whitespace-nowrap px-2.5 py-2 text-center">{renderCorrectBadge(item.correct24h)}</td>
        <td className="whitespace-nowrap px-2.5 py-2 font-mono text-gray-400">{formatStrongDistance(item.nearestStrongDistPct)}</td>
        <td className="max-w-[220px] truncate px-2.5 py-2 text-gray-400" title={item.interceptReason || ''}>
          {item.interceptReason || '—'}
        </td>
        <td className="whitespace-nowrap px-2.5 py-2">
          <button
            type="button"
            onClick={function handleDetailClick() { handleOpenDetail(item); }}
            className="text-[10px] text-cyan-400 hover:text-cyan-300"
          >
            详情
          </button>
        </td>
      </tr>
    );
  }

  // 注释：渲染明细表格
  // 时间：2026/12/9
  // 作者：郭翰林
  function renderTable() {
    const headers = ['时间', '币种', '信号', '置信度', '旧门槛', '新门槛', '综合', '1h', '4h', '24h', '24h方向', '强位距', '拦截原因', '操作'];
    if (loading) {
      return <div className="flex items-center gap-2 py-8 text-xs text-crypto-muted"><RefreshCw className="h-4 w-4 animate-spin" />加载中...</div>;
    }
    if (list.length === 0) {
      return <div className="py-10 text-center text-xs text-crypto-muted">暂无符合条件的影子决策记录</div>;
    }
    return (
      <div className="overflow-x-auto rounded-lg border border-crypto-border">
        <table className="w-full min-w-[1180px] text-[11px]">
          <thead className="bg-[#0b0e11] text-crypto-muted">
            <tr>
              {headers.map(function renderHeaderCell(header) {
                return <th key={header} className="whitespace-nowrap px-2.5 py-2 text-left font-medium">{header}</th>;
              })}
            </tr>
          </thead>
          <tbody>{list.map(renderRow)}</tbody>
        </table>
      </div>
    );
  }

  // 注释：渲染详情分组
  // 时间：2026/12/9
  // 作者：郭翰林
  function renderDetailSection(title: string, content?: string | null) {
    return (
      <div className="space-y-1">
        <div className="text-[11px] font-bold text-gray-300">{title}</div>
        <pre className="max-h-64 overflow-auto whitespace-pre-wrap break-words rounded-md border border-crypto-border bg-[#080a0d] p-2 text-[10px] leading-relaxed text-gray-400">
          {content && content.trim() ? content : '—'}
        </pre>
      </div>
    );
  }

  // 注释：渲染单条影子决策详情弹层
  // 时间：2026/12/9
  // 作者：郭翰林
  function renderDetailModal() {
    if (!detailOpen) {
      return null;
    }
    return (
      <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/70 p-4" onClick={handleCloseDetail}>
        <div
          className="max-h-[88vh] w-full max-w-4xl overflow-y-auto rounded-lg border border-crypto-border bg-[#0b0e11] p-4"
          onClick={handleStopPropagation}
        >
          <div className="mb-3 flex items-center justify-between border-b border-crypto-border pb-2">
            <span className="text-sm font-bold text-gray-200">影子决策详情</span>
            <button type="button" onClick={handleCloseDetail} className="text-gray-400 hover:text-gray-200">
              <X className="h-4 w-4" />
            </button>
          </div>
          {detailLoading ? <div className="py-6 text-center text-xs text-crypto-muted">详情加载中...</div> : null}
          {detailError ? <div className="py-6 text-center text-xs text-crypto-red">{detailError}</div> : null}
          {detail ? renderDetailBody(detail) : null}
        </div>
      </div>
    );
  }

  // 注释：渲染详情主体
  // 时间：2026/12/9
  // 作者：郭翰林
  function renderDetailBody(item: ShadowDecisionDetailResponse) {
    return (
      <div className="space-y-3">
        <div className="grid grid-cols-2 gap-2 text-[11px] sm:grid-cols-4">
          {renderDetailField('时间', formatTime(item.createTime))}
          {renderDetailField('币种', item.symbol)}
          {renderDetailField('方向', item.decision)}
          {renderDetailField('置信度', String(item.confidence))}
          {renderDetailField('市场体制', item.marketRegime || '--')}
          {renderDetailField('决策价', item.decisionPrice != null ? String(item.decisionPrice) : '--')}
          {renderDetailField('杠杆', item.leverage != null ? `${item.leverage}x` : '--')}
          {renderDetailField('强位距', formatStrongDistance(item.nearestStrongDistPct))}
          {renderDetailField('旧门槛', renderPassBadge(item.oldSpacePass))}
          {renderDetailField('新门槛', renderPassBadge(item.newSpacePass))}
          {renderDetailField('综合', renderPassBadge(item.overallPass))}
          {renderDetailField('1h/4h/24h', `${formatRatioPct(item.forward1hPct)} / ${formatRatioPct(item.forward4hPct)} / ${formatRatioPct(item.forward24hPct)}`)}
        </div>
        {renderDetailSection('拦截原因', item.interceptReason)}
        {renderDetailSection('模型推演理由', item.reasoning)}
        {renderDetailSection('风险提示', item.riskWarning)}
        {renderDetailSection('完整提示词 (Prompt)', item.prompt)}
        {renderDetailSection('大模型原始返回 (Raw Response)', item.rawResponse)}
        {renderDetailSection('多周期行情快照 (Market Context JSON)', item.marketContextJson)}
      </div>
    );
  }

  // 注释：渲染详情字段
  // 时间：2026/12/9
  // 作者：郭翰林
  function renderDetailField(label: string, value: React.ReactNode) {
    return (
      <div className="rounded-md border border-crypto-border bg-[#080a0d] px-2 py-1.5">
        <div className="text-[10px] text-crypto-muted">{label}</div>
        <div className="mt-0.5 font-mono text-[11px] text-gray-200">{value}</div>
      </div>
    );
  }

  return (
    <div className="space-y-3">
      {renderHeader()}
      {renderFilters()}
      {error ? (
        <div className="rounded-lg border border-red-900/60 bg-red-950/20 px-3 py-2 text-[11px] text-red-300">{error}</div>
      ) : null}
      {renderTable()}
      <Pagination
        pageNo={pageNo}
        pageSize={pageSize}
        total={total}
        onPageChange={handlePageChange}
        onPageSizeChange={handlePageSizeChange}
        disabled={loading}
      />
      {renderDetailModal()}
    </div>
  );
}
