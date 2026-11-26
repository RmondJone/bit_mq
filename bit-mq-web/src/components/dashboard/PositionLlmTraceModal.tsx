'use client';

import React, { useEffect, useState } from 'react';
import { NetWorkController } from '@/lib/axios/NetWorkController';
import { LivePositionResponse } from '@/lib/modules/quant/models/response/livePosition.response';
import { PositionLlmTraceResponse } from '@/lib/modules/quant/models/response/positionLlmTrace.response';
import { LlmTraceViewerData, LlmTraceViewerModal } from '@/components/common/LlmTraceViewerModal';

interface Props {
  position: LivePositionResponse | null;
  onClose: () => void;
}

// 注释：持仓开仓 LLM 提示词与分析返回内容查看弹窗组件
// 时间：2026/11/25
// 作者：郭翰林
export function PositionLlmTraceModal({ position, onClose }: Props) {
  const [traceData, setTraceData] = useState<PositionLlmTraceResponse | null>(null);
  const [loading, setLoading] = useState<boolean>(false);
  const [errorMsg, setErrorMsg] = useState<string>('');

  useEffect(() => {
    if (!position || !position.id) {
      setTraceData(null);
      setErrorMsg('');
      return;
    }

    let cancelled = false;
    async function loadTraceDetail(positionId: number) {
      setLoading(true);
      setErrorMsg('');
      try {
        const res = await NetWorkController.getPositionLlmTrace(positionId);
        if (!cancelled) {
          setTraceData(res?.data || null);
        }
      } catch (e: any) {
        if (!cancelled) {
          setErrorMsg(e?.message || '获取开仓 LLM 详情失败');
        }
      } finally {
        if (!cancelled) {
          setLoading(false);
        }
      }
    }

    loadTraceDetail(position.id);
    return function cleanup() {
      cancelled = true;
    };
  }, [position?.id]);

  // 注释：组装通用溯源弹窗数据
  function buildViewerData(): LlmTraceViewerData | null {
    if (!position) {
      return null;
    }
    const side = traceData?.side || position.side || 'LONG';
    const isLong = side === 'LONG';
    return {
      title: `${position.symbol} 开仓 LLM 提示词与分析返回`,
      badgeText: isLong ? '做多 LONG' : '做空 SHORT',
      badgeTone: isLong ? 'green' : 'red',
      provider: traceData?.llmProvider || position.llmProvider || 'Autonomous-Quant-Brain',
      confidence: traceData?.confidence ?? position.confidence,
      timeLabel: '开仓时间',
      timeValue: traceData?.openTime || position.openTime || '',
      llmPrompt: traceData?.llmPrompt,
      llmRawResponse: traceData?.llmRawResponse,
      fallbackReason: traceData?.openReason || position.openReason,
      promptEmptyText: '暂无该持仓的开仓提示词记录（可能为本次功能升级前开立的历史持仓）。',
      responseEmptyText: '暂无该持仓的 LLM 原始返回记录。',
    };
  }

  return (
    <LlmTraceViewerModal
      open={Boolean(position)}
      loading={loading}
      errorMsg={errorMsg}
      data={buildViewerData()}
      onClose={onClose}
    />
  );
}
