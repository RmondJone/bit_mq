'use client';

import { useState, useEffect, useRef } from 'react';
import { StrategyStatusResponse } from '@/lib/modules/quant/models/response/strategyStatus.response';
import { LivePositionResponse } from '@/lib/modules/quant/models/response/livePosition.response';
import { NetWorkController } from '@/lib/axios/NetWorkController';

export interface TelemetryState {
  status: StrategyStatusResponse | null;
  position: LivePositionResponse | null;
  positions: LivePositionResponse[];
  currentPrice: number;
  latestLlmDecision: string;
  llmConfidence: number;
  latestLlmReasoning?: string;
  latestLlmProvider?: string;
  latestLlmModelName?: string;
  latestLlmSymbol?: string;
  latestLlmPassed?: number;
  latestLlmRiskWarning?: string;
  latestLlmTime?: string;
  isConnected: boolean;
}

export interface TelemetryData extends TelemetryState {
  refetch: () => Promise<void>;
  updateStatus: (updater: (prev: StrategyStatusResponse | null) => StrategyStatusResponse | null) => void;
}

export function useQuantTelemetry(): TelemetryData {
  const [data, setData] = useState<TelemetryState>({
    status: null,
    position: null,
    positions: [],
    currentPrice: 67500.0,
    latestLlmDecision: 'HOLD',
    llmConfidence: 75,
    latestLlmReasoning: '量化大脑自主感知市场行情中...',
    latestLlmProvider: 'DEEPSEEK',
    latestLlmModelName: 'deepseek-chat',
    latestLlmSymbol: 'BTCUSDT',
    latestLlmPassed: 1,
    isConnected: false,
  });

  const wsRef = useRef<WebSocket | null>(null);

  // 注释：主动拉取最新服务端状态与持仓信息
  // 时间：2026/11/23
  // 作者：郭翰林
  async function refetch() {
    try {
      const statusRes = await NetWorkController.getStrategyStatus();
      const isPaper = statusRes?.data?.isPaperMode;
      const [posRes, posListRes, historyRes] = await Promise.all([
        NetWorkController.getCurrentPosition(isPaper),
        NetWorkController.getCurrentPositions(isPaper),
        NetWorkController.getLlmDecisionHistory(),
      ]);
      if (statusRes?.data) {
        const firstLog = historyRes?.data?.list?.[0];
        const fetchedPositions = posListRes?.data || (posRes?.data ? [posRes.data] : []);
        setData((prev) => ({
          ...prev,
          status: statusRes.data,
          position: posRes?.data || null,
          positions: fetchedPositions,
          latestLlmDecision: firstLog?.decision || prev.latestLlmDecision,
          llmConfidence: firstLog?.confidence ?? prev.llmConfidence,
          latestLlmReasoning: firstLog?.reasoning || prev.latestLlmReasoning,
          latestLlmProvider: firstLog?.provider || prev.latestLlmProvider,
          latestLlmModelName: firstLog?.modelName || prev.latestLlmModelName,
          latestLlmSymbol: firstLog?.symbol || prev.latestLlmSymbol,
          latestLlmPassed: firstLog?.passedRiskGuard ?? prev.latestLlmPassed,
          latestLlmRiskWarning: firstLog?.riskWarning || prev.latestLlmRiskWarning,
          latestLlmTime: firstLog?.createTime?.replace('T', ' ') || prev.latestLlmTime,
        }));
      }
    } catch (err) {
      console.warn('拉取最新策略遥测数据异常:', err);
    }
  }

  // 注释：乐观更新本地状态
  // 时间：2026/11/23
  // 作者：郭翰林
  function updateStatus(updater: (prev: StrategyStatusResponse | null) => StrategyStatusResponse | null) {
    setData((prev) => ({
      ...prev,
      status: updater(prev.status),
    }));
  }

  useEffect(() => {
    let active = true;

    refetch();

    function getTelemetryWsUrl(): string {
      if (process.env.NEXT_PUBLIC_WS_URL) {
        return process.env.NEXT_PUBLIC_WS_URL;
      }
      if (typeof window !== 'undefined') {
        const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
        return `${protocol}//${window.location.host}/ws/telemetry`;
      }
      return 'ws://localhost:3300/ws/telemetry';
    }

    const wsUrl = getTelemetryWsUrl();
    function connectWs() {
      try {
        const ws = new WebSocket(wsUrl);
        wsRef.current = ws;

        ws.onopen = function handleWsOpen() {
          if (active) setData((prev) => ({ ...prev, isConnected: true }));
        };

        ws.onmessage = function handleWsMessage(event) {
          if (!active) return;
          try {
            const msg = JSON.parse(event.data);
            if (msg.type === 'TELEMETRY_TICK') {
              setData((prev) => {
                const incomingPos = msg.position;
                const incomingPositions: LivePositionResponse[] = msg.positions || (incomingPos ? [incomingPos] : []);

                let mergedPosition: LivePositionResponse | null = null;
                if (incomingPos) {
                  const isSamePos = prev.position && prev.position.id === incomingPos.id;
                  mergedPosition = {
                    ...incomingPos,
                    openReason: incomingPos.openReason || (isSamePos ? prev.position?.openReason : undefined),
                    llmProvider: incomingPos.llmProvider || (isSamePos ? prev.position?.llmProvider : undefined),
                    confidence: incomingPos.confidence ?? (isSamePos ? prev.position?.confidence : undefined),
                    marketRegime: incomingPos.marketRegime || (isSamePos ? prev.position?.marketRegime : undefined),
                    riskWarning: incomingPos.riskWarning || (isSamePos ? prev.position?.riskWarning : undefined),
                  };
                }

                return {
                  ...prev,
                  status: msg.status || prev.status,
                  position: mergedPosition,
                  positions: incomingPositions,
                  currentPrice: msg.marketSnapshot?.currentPrice || prev.currentPrice,
                  latestLlmDecision: msg.latestLlmDecision || prev.latestLlmDecision,
                  llmConfidence: msg.llmConfidence || prev.llmConfidence,
                  latestLlmReasoning: msg.latestLlmReasoning || prev.latestLlmReasoning,
                  latestLlmProvider: msg.latestLlmProvider || prev.latestLlmProvider,
                  latestLlmModelName: msg.latestLlmModelName || prev.latestLlmModelName,
                  latestLlmSymbol: msg.latestLlmSymbol || prev.latestLlmSymbol,
                  latestLlmPassed: msg.latestLlmPassed ?? prev.latestLlmPassed,
                  latestLlmRiskWarning: msg.latestLlmRiskWarning || prev.latestLlmRiskWarning,
                  latestLlmTime: msg.latestLlmTime || prev.latestLlmTime,
                  isConnected: true,
                };
              });
            }
          } catch (e) {
            console.error('WebSocket 消息解析异常:', e);
          }
        };

        ws.onclose = function handleWsClose() {
          if (active) {
            setData((prev) => ({ ...prev, isConnected: false }));
            setTimeout(connectWs, 3000);
          }
        };

        ws.onerror = function handleWsError() {
          ws.close();
        };
      } catch (e) {
        if (active) setTimeout(connectWs, 3000);
      }
    }

    connectWs();

    return function cleanup() {
      active = false;
      if (wsRef.current) wsRef.current.close();
    };
  }, []);

  return {
    ...data,
    refetch,
    updateStatus,
  };
}
