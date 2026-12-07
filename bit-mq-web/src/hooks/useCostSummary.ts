'use client';

import { useEffect, useState } from 'react';
import { NetWorkController } from '@/lib/axios/NetWorkController';
import type { CostSummaryResponse } from '@/lib/modules/quant/models/response/costSummary.response';

const POLL_INTERVAL_MS = 60000;

// 注释：交易成本与换手汇总 Hook（60 秒静默轮询）
// 时间：2026/12/07
// 作者：郭翰林
export function useCostSummary(refreshTrigger = 0) {
  const [summary, setSummary] = useState<CostSummaryResponse | null>(null);
  const [isLoading, setIsLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [lastUpdated, setLastUpdated] = useState('');

  // 注释：拉取成本汇总
  async function loadData(showLoading: boolean) {
    if (showLoading) {
      setIsLoading(true);
    }
    try {
      const res = await NetWorkController.getCostSummary(5000);
      if (res?.code !== 200 || !res.data) {
        throw new Error(res?.message || '成本汇总接口返回异常');
      }
      setSummary(res.data);
      setError(null);
      setLastUpdated(new Date().toLocaleTimeString('zh-CN', { hour12: false }));
    } catch (e) {
      setError(e instanceof Error ? e.message : '成本汇总加载失败');
    } finally {
      if (showLoading) {
        setIsLoading(false);
      }
    }
  }

  useEffect(function startCostPolling() {
    loadData(true);
    const timer = window.setInterval(function silentCostPoll() {
      loadData(false);
    }, POLL_INTERVAL_MS);
    return function cleanupCostPolling() {
      window.clearInterval(timer);
    };
  }, [refreshTrigger]);

  // 注释：手动刷新成本汇总
  async function handleRefresh() {
    await loadData(true);
  }

  return {
    summary,
    isLoading,
    error,
    lastUpdated,
    handleRefresh,
  };
}
