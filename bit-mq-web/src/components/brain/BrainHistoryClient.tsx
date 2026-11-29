'use client';

import React, { useState, useEffect } from 'react';
import Link from 'next/link';
import {
  BrainCircuit,
  Search,
  RotateCcw,
  ChevronLeft,
  ChevronRight,
  ChevronDown,
  ChevronUp,
  Clock,
  Activity,
  AlertOctagon,
  ShieldAlert,
  ShieldCheck,
  Code2,
  Calendar,
  Layers,
  ArrowLeft,
  MessageSquareCode,
} from 'lucide-react';
import { LlmDecisionLogItem } from '@/lib/modules/quant/models/response/llmDecision.response';
import { NetWorkController } from '@/lib/axios/NetWorkController';
import { LlmDecisionPageRequest } from '@/lib/modules/quant/models/request/llmDecisionPage.request';
import { SymbolSearchFilter } from '@/components/dashboard/SymbolSearchFilter';
import { DateTimeRangePicker } from '@/components/common/DateTimeRangePicker';
import { Pagination } from '@/components/common/Pagination';
import { LlmTraceViewerData, LlmTraceViewerModal } from '@/components/common/LlmTraceViewerModal';
import { CopyButton } from '@/components/common/CopyButton';

// 注释：LLM 决策历史全量分页与条件查询客户端核心交互组件
// 时间：2026/11/23
// 作者：郭翰林
export function BrainHistoryClient() {
  const [symbol, setSymbol] = useState('');
  const [decision, setDecision] = useState('');
  const [startTime, setStartTime] = useState('');
  const [endTime, setEndTime] = useState('');
  const [timePreset, setTimePreset] = useState<'all' | 'today' | '3days' | '7days'>('all');
  const [pageNo, setPageNo] = useState(1);
  const [pageSize, setPageSize] = useState(20);

  const [loading, setLoading] = useState(false);
  const [list, setList] = useState<LlmDecisionLogItem[]>([]);
  const [total, setTotal] = useState(0);
  const [expandedId, setExpandedId] = useState<number | null>(null);
  const [traceItem, setTraceItem] = useState<LlmDecisionLogItem | null>(null);

  useEffect(() => {
    fetchData(1, 20);
  }, []);

  // 注释：处理格式化日期时间为 yyyy-MM-dd HH:mm:ss
  function formatLocalDateTime(d: Date): string {
    const pad = (n: number) => (n < 10 ? '0' + n : String(n));
    const year = d.getFullYear();
    const month = pad(d.getMonth() + 1);
    const day = pad(d.getDate());
    const hours = pad(d.getHours());
    const minutes = pad(d.getMinutes());
    const seconds = pad(d.getSeconds());
    return `${year}-${month}-${day} ${hours}:${minutes}:${seconds}`;
  }

  // 注释：加载分页决策日志，支持传 overrides 覆盖即时变更参数
  async function fetchData(
    targetPage: number = pageNo,
    targetSize: number = pageSize,
    overrides?: {
      symbol?: string;
      decision?: string;
      startTime?: string;
      endTime?: string;
    }
  ) {
    setLoading(true);
    try {
      const curSymbol = overrides && 'symbol' in overrides ? overrides.symbol : symbol;
      const curDecision = overrides && 'decision' in overrides ? overrides.decision : decision;
      const curStartTime = overrides && 'startTime' in overrides ? overrides.startTime : startTime;
      const curEndTime = overrides && 'endTime' in overrides ? overrides.endTime : endTime;

      const req: LlmDecisionPageRequest = {
        symbol: curSymbol?.trim() || undefined,
        decision: curDecision?.trim() || undefined,
        startTime: curStartTime?.trim() || undefined,
        endTime: curEndTime?.trim() || undefined,
        pageNo: targetPage,
        pageSize: targetSize,
      };
      const res = await NetWorkController.getLlmDecisionHistoryPage(req);
      if (res?.data) {
        setList(res.data.list || []);
        setTotal(res.data.total || 0);
        setPageNo(res.data.pageNo || targetPage);
      }
    } catch (e) {
      console.error('获取LLM决策历史失败:', e);
    } finally {
      setLoading(false);
    }
  }

  // 注释：处理快捷时间范围选择切换 (自动触发重新检索)
  function handleTimePresetChange(preset: 'all' | 'today' | '3days' | '7days') {
    setTimePreset(preset);
    const now = new Date();
    let startStr = '';
    let endStr = '';

    if (preset === 'today') {
      const todayStart = new Date(now.getFullYear(), now.getMonth(), now.getDate(), 0, 0, 0);
      startStr = formatLocalDateTime(todayStart);
      endStr = formatLocalDateTime(now);
    } else if (preset === '3days') {
      const past = new Date(now.getTime() - 3 * 24 * 60 * 60 * 1000);
      startStr = formatLocalDateTime(past);
      endStr = formatLocalDateTime(now);
    } else if (preset === '7days') {
      const past = new Date(now.getTime() - 7 * 24 * 60 * 60 * 1000);
      startStr = formatLocalDateTime(past);
      endStr = formatLocalDateTime(now);
    }

    setStartTime(startStr);
    setEndTime(endStr);
    setPageNo(1);
    fetchData(1, pageSize, { startTime: startStr, endTime: endStr });
  }

  // 注释：处理币种变更 (自动触发重新检索)
  function handleSymbolChange(newSymbol: string) {
    setSymbol(newSymbol);
    setPageNo(1);
    fetchData(1, pageSize, { symbol: newSymbol });
  }

  // 注释：处理决策动作变更 (自动触发重新检索)
  function handleDecisionChange(newDecision: string) {
    setDecision(newDecision);
    setPageNo(1);
    fetchData(1, pageSize, { decision: newDecision });
  }

  // 注释：处理时间范围变更 (自动触发重新检索)
  function handleTimeRangeChange(newStart: string, newEnd: string) {
    setStartTime(newStart);
    setEndTime(newEnd);
    setTimePreset('all');
    setPageNo(1);
    fetchData(1, pageSize, { startTime: newStart, endTime: newEnd });
  }

  // 注释：处理搜索查询
  function handleSearch(e?: React.FormEvent) {
    if (e) e.preventDefault();
    setPageNo(1);
    fetchData(1, pageSize);
  }

  // 注释：处理重置过滤条件 (重置为每页20条并自动加载)
  function handleReset() {
    setSymbol('');
    setDecision('');
    setStartTime('');
    setEndTime('');
    setTimePreset('all');
    setPageNo(1);
    setPageSize(20);
    fetchData(1, 20, { symbol: '', decision: '', startTime: '', endTime: '' });
  }

  // 注释：处理切换展开/收起 JSON 快照
  function handleToggleExpand(id: number) {
    setExpandedId((prev) => (prev === id ? null : id));
  }

  // 注释：打开单条推演记录的 LLM 提示词与分析返回溯源弹窗
  function handleOpenTraceModal(item: LlmDecisionLogItem) {
    setTraceItem(item);
  }

  // 注释：关闭 LLM 提示词与分析返回溯源弹窗
  function handleCloseTraceModal() {
    setTraceItem(null);
  }

  // 注释：处理页码翻页跳转
  function handlePageChange(newPage: number) {
    if (newPage < 1 || loading) return;
    setPageNo(newPage);
    fetchData(newPage, pageSize);
    if (typeof window !== 'undefined') {
      window.scrollTo({ top: 0, behavior: 'smooth' });
    }
  }

  // 注释：处理每页条数切换
  function handlePageSizeChange(newSize: number) {
    setPageSize(newSize);
    setPageNo(1);
    fetchData(1, newSize);
  }

  const totalPages = Math.ceil(total / pageSize) || 1;

  // 注释：渲染页面顶栏与返回入口
  function renderHeaderBar() {
    return (
      <div className="flex flex-col sm:flex-row sm:items-center justify-between pb-4 border-b border-crypto-border gap-3">
        <div className="flex items-center gap-3">
          <Link
            href="/"
            className="flex items-center gap-1.5 px-3 py-1.5 rounded-lg bg-gray-800 hover:bg-gray-700 text-gray-300 hover:text-white text-xs border border-gray-700 transition-colors"
          >
            <ArrowLeft className="w-3.5 h-3.5" />
            <span>返回量化主控台</span>
          </Link>
          <div className="flex items-center gap-2">
            <BrainCircuit className="w-5 h-5 text-purple-400" />
            <h1 className="text-base sm:text-lg font-bold text-white">LLM 量化决策推演历史总览</h1>
          </div>
        </div>

        <div className="flex items-center gap-2 text-xs text-gray-400 font-mono">
          <span>共记录推演:</span>
          <span className="font-bold text-purple-300 bg-purple-950/60 px-2 py-0.5 rounded border border-purple-800/80">
            {total} 条
          </span>
        </div>
      </div>
    );
  }

  // 注释：渲染多维条件筛选工具栏
  function renderFilterBar() {
    return (
      <form onSubmit={handleSearch} className="bg-crypto-card border border-crypto-border rounded-xl p-4 space-y-3">
        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-3">
          {/* 币种过滤 (下拉选择与模糊过滤) */}
          <div>
            <label className="block text-xs text-gray-400 mb-1 font-mono">交易对币种</label>
            <SymbolSearchFilter
              value={symbol}
              onChange={handleSymbolChange}
              placeholder="全部币种流水 (ALL)"
              fullWidth
            />
          </div>

          {/* 决策结果过滤 */}
          <div>
            <label className="block text-xs text-gray-400 mb-1 font-mono">决策动作</label>
            <select
              value={decision}
              onChange={(e) => handleDecisionChange(e.target.value)}
              className="w-full bg-[#131722] border border-crypto-border rounded px-3 py-1.5 text-xs text-white focus:outline-none focus:border-purple-500 font-mono h-[34px]"
            >
              <option value="">全部决策动作 (ALL)</option>
              <option value="BUY_LONG">做多 (BUY_LONG)</option>
              <option value="SELL_SHORT">做空 (SELL_SHORT)</option>
              <option value="HOLD">观望防守 (HOLD)</option>
              <option value="CLOSE">平仓出场 (CLOSE)</option>
            </select>
          </div>

          {/* 时间范围选择控件 */}
          <div className="sm:col-span-2">
            <label className="block text-xs text-gray-400 mb-1 font-mono">推演时间范围</label>
            <DateTimeRangePicker
              startTime={startTime}
              endTime={endTime}
              onChange={handleTimeRangeChange}
              placeholder="选择起止时间范围 (全部流水)"
            />
          </div>
        </div>

        {/* 快捷时间预设与按钮操作组 */}
        <div className="flex flex-wrap items-center justify-between gap-3 pt-2 border-t border-gray-800">
          <div className="flex items-center gap-1.5 flex-wrap">
            <span className="text-[11px] text-gray-400 font-mono flex items-center gap-1">
              <Calendar className="w-3 h-3 text-gray-500" />
              快捷时间:
            </span>
            {(
              [
                { key: 'all', label: '全部' },
                { key: 'today', label: '今天' },
                { key: '3days', label: '近 3 天' },
                { key: '7days', label: '近 7 天' },
              ] as const
            ).map((item) => (
              <button
                key={item.key}
                type="button"
                onClick={() => handleTimePresetChange(item.key)}
                className={`px-2.5 py-1 rounded text-xs font-mono transition-colors ${
                  timePreset === item.key
                    ? 'bg-purple-900/60 text-purple-200 border border-purple-500 font-bold'
                    : 'bg-gray-800 text-gray-400 hover:text-gray-200 border border-gray-700'
                }`}
              >
                {item.label}
              </button>
            ))}
          </div>

          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={handleReset}
              className="flex items-center gap-1 px-3 py-1.5 rounded bg-gray-800 hover:bg-gray-700 text-gray-300 text-xs font-medium border border-gray-700 transition-colors"
            >
              <RotateCcw className="w-3.5 h-3.5" />
              <span>重置条件</span>
            </button>
            <button
              type="submit"
              disabled={loading}
              className="flex items-center gap-1 px-4 py-1.5 rounded bg-purple-600 hover:bg-purple-500 text-white text-xs font-bold transition-colors shadow-sm disabled:opacity-50"
            >
              <Search className="w-3.5 h-3.5" />
              <span>{loading ? '检索中...' : '筛选查询'}</span>
            </button>
          </div>
        </div>
      </form>
    );
  }

  // 注释：渲染单条推演记录底部交互栏（盘口快照 JSON 与 LLM 提示词/分析返回入口）
  function renderLogCardFooter(item: LlmDecisionLogItem, isExpanded: boolean) {
    let formattedContext = '';
    if (isExpanded && item.marketContextJson) {
      try {
        formattedContext = JSON.stringify(JSON.parse(item.marketContextJson), null, 2);
      } catch {
        formattedContext = item.marketContextJson;
      }
    }

    const hasTrace = Boolean(item.llmPrompt?.trim() || item.llmRawResponse?.trim());

    return (
      <div className="space-y-2 pt-1">
        <div className="flex flex-wrap items-center justify-between gap-2">
          {item.marketContextJson ? (
            <button
              type="button"
              onClick={() => handleToggleExpand(item.id)}
              className="flex items-center gap-1 text-[11px] text-gray-400 hover:text-purple-300 transition-colors font-mono"
            >
              <Code2 className="w-3.5 h-3.5" />
              <span>{isExpanded ? '收起指标盘口输入快照 (JSON)' : '查看指标盘口输入快照 (JSON)'}</span>
              {isExpanded ? <ChevronUp className="w-3 h-3" /> : <ChevronDown className="w-3 h-3" />}
            </button>
          ) : (
            <span />
          )}

          <button
            type="button"
            onClick={() => handleOpenTraceModal(item)}
            className="flex items-center gap-1.5 px-2.5 py-1 rounded bg-purple-950/60 hover:bg-purple-900/70 text-purple-200 border border-purple-700/60 text-[11px] font-mono transition-colors"
            title="查看发送给 LLM 的完整提示词与分析返回内容"
          >
            <MessageSquareCode className="w-3.5 h-3.5 text-purple-300" />
            <span>查看 LLM 提示词与分析返回</span>
            {!hasTrace && <span className="text-[10px] text-gray-400">(历史无提示词)</span>}
          </button>
        </div>

        {isExpanded && item.marketContextJson && (
          <div className="relative">
            <div className="flex justify-end mb-1.5">
              <CopyButton text={formattedContext} label="复制快照" />
            </div>
            <pre
              style={{ WebkitUserSelect: 'text', WebkitTouchCallout: 'default' }}
              className="p-3 rounded bg-[#07090c] border border-gray-800 text-[11px] text-green-400 font-mono max-h-60 overflow-y-auto leading-relaxed whitespace-pre-wrap break-words select-text"
            >
              {formattedContext}
            </pre>
          </div>
        )}
      </div>
    );
  }

  // 注释：渲染单个推演日志卡片
  function renderLogCard(item: LlmDecisionLogItem) {
    const isBuy = item.decision === 'BUY_LONG';
    const isSell = item.decision === 'SELL_SHORT';
    const isClose = item.decision === 'CLOSE';
    const isExpanded = expandedId === item.id;
    const isPassed = item.passedRiskGuard === 1;

    return (
      <div
        key={item.id}
        className="bg-crypto-card border border-crypto-border rounded-xl p-4 transition-all hover:border-purple-900/60 shadow-md space-y-3"
      >
        {/* 卡片头部 */}
        <div className="flex flex-wrap items-center justify-between gap-2 pb-2.5 border-b border-gray-800/80">
          <div className="flex items-center gap-2.5 flex-wrap">
            <span className="text-sm font-bold text-white font-mono">{item.symbol}</span>
            <span
              className={`px-2 py-0.5 rounded text-xs font-bold font-mono tracking-wide border ${
                isBuy
                  ? 'bg-crypto-green/20 text-crypto-green border-crypto-green/40'
                  : isSell
                  ? 'bg-crypto-red/20 text-crypto-red border-crypto-red/40'
                  : isClose
                  ? 'bg-orange-500/20 text-orange-300 border-orange-500/40'
                  : 'bg-yellow-500/20 text-yellow-300 border-yellow-500/40'
              }`}
            >
              {item.decision}
            </span>
            <span className="px-2 py-0.5 rounded text-[11px] font-mono bg-purple-950/60 border border-purple-800 text-purple-300">
              {item.provider}
            </span>
            <span className="text-xs font-mono text-gray-300">
              置信度:{' '}
              <span className={`font-bold ${item.confidence >= 80 ? 'text-crypto-green' : 'text-amber-400'}`}>
                {item.confidence}%
              </span>
            </span>
            <span className="text-[11px] text-gray-400 font-mono">
              耗时: {item.latencyMs ?? '--'} ms
            </span>
          </div>

          <div className="flex items-center gap-3">
            {/* 风控门禁标记 */}
            {isPassed ? (
              <span className="px-2 py-0.5 rounded text-[10px] font-semibold bg-green-950/50 text-green-300 border border-green-800 flex items-center gap-1">
                <ShieldCheck className="w-3 h-3 text-green-400" />
                风控通过
              </span>
            ) : (
              <span className="px-2 py-0.5 rounded text-[10px] font-semibold bg-amber-950/50 text-amber-300 border border-amber-800 flex items-center gap-1">
                <ShieldAlert className="w-3 h-3 text-amber-400" />
                门禁拦截
              </span>
            )}
            <span className="text-xs text-gray-400 font-mono flex items-center gap-1">
              <Clock className="w-3 h-3 text-gray-500" />
              {item.createTime?.replace('T', ' ')}
            </span>
          </div>
        </div>

        {/* 拦截说明 (若有) */}
        {!isPassed && item.riskInterceptReason && (
          <div className="p-2 rounded bg-amber-950/30 border border-amber-900/60 text-xs text-amber-300 flex items-center gap-1.5 font-mono">
            <AlertOctagon className="w-3.5 h-3.5 text-amber-400 flex-shrink-0" />
            <span>拦截原因: {item.riskInterceptReason}</span>
          </div>
        )}

        {/* 核心推演分析依据 */}
        <div className="space-y-1.5">
          <div className="flex items-center justify-between gap-2">
            <div className="flex items-center gap-1 text-xs font-semibold text-purple-300">
              <Activity className="w-3.5 h-3.5 text-purple-400" />
              <span>核心量化推演思维依据:</span>
            </div>
            {item.reasoning && (
              <CopyButton text={item.reasoning} label="复制原因" />
            )}
          </div>
          <div
            style={{ WebkitUserSelect: 'text', WebkitTouchCallout: 'default' }}
            className="p-3 rounded bg-black/40 border border-gray-800/80 text-xs text-gray-200 font-mono leading-relaxed whitespace-pre-wrap break-words select-text"
          >
            {item.reasoning}
          </div>
        </div>

        {/* 风险预警 */}
        {item.riskWarning && (
          <div
            style={{ WebkitUserSelect: 'text', WebkitTouchCallout: 'default' }}
            className="text-[11px] text-amber-300/90 flex items-start gap-1.5 bg-amber-950/20 p-2 rounded border border-amber-900/40 select-text"
          >
            <AlertOctagon className="w-3.5 h-3.5 flex-shrink-0 mt-0.5 text-amber-400" />
            <span>风险提示: {item.riskWarning}</span>
          </div>
        )}

        {renderLogCardFooter(item, isExpanded)}
      </div>
    );
  }

  // 注释：渲染列表主体 (含即时加载半透明遮罩与空状态提示)
  function renderListContent() {
    if (loading && list.length === 0) {
      return (
        <div className="text-center py-16 text-gray-400 text-xs font-mono">
          <div className="animate-spin w-6 h-6 border-2 border-purple-500 border-t-transparent rounded-full mx-auto mb-3" />
          正在检索大模型量化决策历史流水...
        </div>
      );
    }

    if (list.length === 0) {
      return (
        <div className="bg-crypto-card border border-crypto-border rounded-xl p-12 text-center text-gray-400 text-xs font-mono">
          <BrainCircuit className="w-10 h-10 text-gray-600 mx-auto mb-3" />
          <p>暂无符合当前筛选条件的推演决策历史</p>
          <button
            type="button"
            onClick={handleReset}
            className="mt-3 px-3 py-1 bg-gray-800 hover:bg-gray-700 text-purple-300 rounded text-xs transition-colors"
          >
            清空条件重新查看
          </button>
        </div>
      );
    }

    return (
      <div className="relative space-y-4 min-h-[200px]">
        {loading && (
          <div className="absolute inset-0 bg-[#0b0e11]/60 backdrop-blur-[2px] rounded-xl flex items-center justify-center z-10 transition-opacity">
            <div className="flex items-center gap-2 bg-[#131722]/95 border border-purple-800 px-4 py-2 rounded-lg shadow-xl text-purple-300 text-xs font-mono">
              <div className="animate-spin w-4 h-4 border-2 border-purple-400 border-t-transparent rounded-full" />
              <span>数据快速检索中...</span>
            </div>
          </div>
        )}
        {list.map((item) => renderLogCard(item))}
      </div>
    );
  }

  // 注释：渲染分页控制器 (支持智能省略折叠、页码直选跳转、每页20条)
  function renderPagination() {
    if (total === 0) return null;

    return (
      <Pagination
        pageNo={pageNo}
        pageSize={pageSize}
        total={total}
        pageSizeOptions={[10, 20, 50, 100]}
        onPageChange={handlePageChange}
        onPageSizeChange={handlePageSizeChange}
        disabled={loading}
      />
    );
  }

  // 注释：组装决策历史记录的 LLM 溯源弹窗数据
  function buildTraceViewerData(item: LlmDecisionLogItem | null): LlmTraceViewerData | null {
    if (!item) {
      return null;
    }
    const badgeTone =
      item.decision === 'BUY_LONG'
        ? 'green'
        : item.decision === 'SELL_SHORT'
        ? 'red'
        : item.decision === 'CLOSE'
        ? 'orange'
        : 'yellow';
    return {
      title: `${item.symbol} 推演 LLM 提示词与分析返回`,
      badgeText: item.decision,
      badgeTone,
      provider: item.modelName ? `${item.provider} (${item.modelName})` : item.provider,
      confidence: item.confidence,
      timeLabel: '推演时间',
      timeValue: item.createTime,
      llmPrompt: item.llmPrompt,
      llmRawResponse: item.llmRawResponse,
      fallbackReason: item.reasoning,
      promptEmptyText: '暂无该条推演记录的完整提示词（可能为本次功能升级前产生的历史记录）。',
      responseEmptyText: '暂无该条推演记录的 LLM 原始返回内容。',
    };
  }

  return (
    <div className="space-y-5">
      {renderHeaderBar()}
      {renderFilterBar()}
      {renderListContent()}
      {renderPagination()}
      <LlmTraceViewerModal
        open={Boolean(traceItem)}
        data={buildTraceViewerData(traceItem)}
        onClose={handleCloseTraceModal}
      />
    </div>
  );
}
