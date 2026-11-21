'use client';

import { useState, useEffect, useRef } from 'react';
import { StrategyStatusResponse } from '@/lib/modules/quant/models/response/strategyStatus.response';
import { LivePositionResponse } from '@/lib/modules/quant/models/response/livePosition.response';
import { NetWorkController } from '@/lib/axios/NetWorkController';

export interface TelemetryData {
  status: StrategyStatusResponse | null;
  position: LivePositionResponse | null;
  currentPrice: number;
  latestLlmDecision: string;
  llmConfidence: number;
  isConnected: boolean;
}

export function useQuantTelemetry() {
  const [data, setData] = useState<TelemetryData>({
    status: null,
    position: null,
    currentPrice: 67500.0,
    latestLlmDecision: 'HOLD',
    llmConfidence: 80,
    isConnected: false,
  });

  const wsRef = useRef<WebSocket | null>(null);

  useEffect(() => {
    let active = true;

    async function fetchInitialData() {
      try {
        const [statusRes, posRes] = await Promise.all([
          NetWorkController.getStrategyStatus(),
          NetWorkController.getCurrentPosition(),
        ]);
        if (active && statusRes?.data) {
          setData((prev) => ({
            ...prev,
            status: statusRes.data,
            position: posRes?.data || null,
          }));
        }
      } catch (err) {
        console.warn('初次加载数据错误:', err);
      }
    }

    fetchInitialData();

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

        ws.onopen = () => {
          if (active) setData((prev) => ({ ...prev, isConnected: true }));
        };

        ws.onmessage = (event) => {
          if (!active) return;
          try {
            const msg = JSON.parse(event.data);
            if (msg.type === 'TELEMETRY_TICK') {
              setData((prev) => ({
                ...prev,
                status: msg.status || prev.status,
                position: msg.position || null,
                currentPrice: msg.marketSnapshot?.currentPrice || prev.currentPrice,
                latestLlmDecision: msg.latestLlmDecision || prev.latestLlmDecision,
                llmConfidence: msg.llmConfidence || prev.llmConfidence,
                isConnected: true,
              }));
            }
          } catch (e) {
            console.error('WebSocket 消息解析异常:', e);
          }
        };

        ws.onclose = () => {
          if (active) {
            setData((prev) => ({ ...prev, isConnected: false }));
            setTimeout(connectWs, 3000);
          }
        };

        ws.onerror = () => {
          ws.close();
        };
      } catch (e) {
        if (active) setTimeout(connectWs, 3000);
      }
    }

    connectWs();

    return () => {
      active = false;
      if (wsRef.current) wsRef.current.close();
    };
  }, []);

  return data;
}
