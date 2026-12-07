'use client';

import { useEffect, useState } from 'react';
import { NetWorkController } from '@/lib/axios/NetWorkController';
import type { ShadowSummaryResponse } from '@/lib/modules/shadow/models/response/shadowSummary.response';
import type { ShadowDecisionItem } from '@/lib/modules/shadow/models/response/shadowDecision.response';

const POLL_INTERVAL_MS = 60000;

// 注释：LLM 影子评估数据 Hook（汇总 + 最近决策，60 秒静默轮询）
// 时间：2026/12/07
// 作者：郭翰林
export function useShadowEvaluation(refreshTrigger = 0) {
  const [summary, setSummary] = useState<ShadowSummaryResponse | null>(null);
  const [decisions, setDecisions] = useState<ShadowDecisionItem[]>([]);
  const [isLoading, setIsLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [lastUpdated, setLastUpdated] = useState('');

  // 注释：拉取影子汇总与最近决策
  async function loadData(showLoading: boolean) {
    if (showLoading) {
      setIsLoading(true);
    }
    try {
      const [summaryRes, listRes] = await Promise.all([
        NetWorkController.getShadowSummary(2000),
        NetWorkController.getShadowList(50),
      ]);
      if (summaryRes?.code !== 200 || !summaryRes.data) {
        throw new Error(summaryRes?.message || '影子汇总接口返回异常');
      }
      if (listRes?.code !== 200 || !listRes.data) {
        throw new Error(listRes?.message || '影子明细接口返回异常');
      }
      setSummary(summaryRes.data);
      setDecisions(listRes.data.list || []);
      setError(null);
      setLastUpdated(new Date().toLocaleTimeString('zh-CN', { hour12: false }));
    } catch (e) {
      setError(e instanceof Error ? e.message : '影子评估数据加载失败');
    } finally {
      if (showLoading) {
        setIsLoading(false);
      }
    }
  }

  useEffect(function startShadowPolling() {
    loadData(true);
    const timer = window.setInterval(function silentShadowPoll() {
      loadData(false);
    }, POLL_INTERVAL_MS);
    return function cleanupShadowPolling() {
      window.clearInterval(timer);
    };
  }, [refreshTrigger]);

  // 注释：手动刷新影子数据
  async function handleRefresh() {
    await loadData(true);
  }

  return {
    summary,
    decisions,
    isLoading,
    error,
    lastUpdated,
    handleRefresh,
  };
}
