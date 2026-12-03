'use client';

import { useState, useEffect, useRef } from 'react';
import { StrategyStatusResponse } from '@/lib/modules/quant/models/response/strategyStatus.response';
import { LivePositionResponse } from '@/lib/modules/quant/models/response/livePosition.response';
import { LlmDecisionLogItem } from '@/lib/modules/quant/models/response/llmDecision.response';
import { NetWorkController } from '@/lib/axios/NetWorkController';
import { useAuth } from '@/components/auth/AuthProvider';
import { ensureValidAccessToken } from '@/lib/auth/tokenStorage';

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
  /** 策略状态是否已完成首次同步（用于避免首屏展示错误的启停状态） */
  isStatusLoaded: boolean;
  /** 持仓是否已完成首次同步（用于避免首屏误显示"当前无持仓"） */
  isPositionsLoaded: boolean;
}

export interface TelemetryData extends TelemetryState {
  refetch: () => Promise<void>;
  updateStatus: (updater: (prev: StrategyStatusResponse | null) => StrategyStatusResponse | null) => void;
}

const WS_CONNECT_RETRY_MS = 3000;
// WebSocket 断开时的兜底轮询间隔，保证面板不会长期停留在旧数据
const FALLBACK_POLL_INTERVAL_MS = 8000;

const INITIAL_STATE: TelemetryState = {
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
  isStatusLoaded: false,
  isPositionsLoaded: false,
};

// 模块级快照缓存：页面往返（如从 LLM 决策历史返回）时先复用上次数据，避免首屏短时空仓
let cachedTelemetryState: TelemetryState | null = null;

// 注释：解析 hook 的初始状态（优先复用上次会话快照，并重置连接态）
// 时间：2026/12/03
// 作者：郭翰林
function resolveInitialState(): TelemetryState {
  if (!cachedTelemetryState) {
    return INITIAL_STATE;
  }
  return { ...cachedTelemetryState, isConnected: false };
}

// 注释：将单条大模型决策日志映射为面板展示字段
// 时间：2026/12/03
// 作者：郭翰林
function mapDecisionLog(
  log: LlmDecisionLogItem
): Pick<
  TelemetryState,
  | 'latestLlmDecision'
  | 'llmConfidence'
  | 'latestLlmReasoning'
  | 'latestLlmProvider'
  | 'latestLlmModelName'
  | 'latestLlmSymbol'
  | 'latestLlmPassed'
  | 'latestLlmRiskWarning'
  | 'latestLlmTime'
> {
  return {
    latestLlmDecision: log.decision,
    llmConfidence: log.confidence,
    latestLlmReasoning: log.reasoning,
    latestLlmProvider: log.provider,
    latestLlmModelName: log.modelName,
    latestLlmSymbol: log.symbol,
    latestLlmPassed: log.passedRiskGuard,
    latestLlmRiskWarning: log.riskWarning,
    latestLlmTime: log.createTime?.replace('T', ' '),
  };
}

// 注释：量化面板实时遥测数据 Hook（HTTP 快照 + WebSocket 实时推送）
// 时间：2026/11/23
// 作者：郭翰林
export function useQuantTelemetry(): TelemetryData {
  const { isAuthenticated } = useAuth();
  const [data, setData] = useState<TelemetryState>(resolveInitialState);

  // 注释：将最新快照写入模块级缓存，供页面往返时复用
  // 时间：2026/12/03
  // 作者：郭翰林
  useEffect(() => {
    cachedTelemetryState = data;
  }, [data]);

  const wsRef = useRef<WebSocket | null>(null);
  const reconnectTimerRef = useRef<number | null>(null);
  // 请求序号：仅允许最新一次 refetch 的结果落地，防止慢响应覆盖新状态
  const refetchSeqRef = useRef(0);
  // 数据修订号：WebSocket 推送与本地状态变更都会推进它，用于丢弃在途的旧 HTTP 快照
  const dataRevisionRef = useRef(0);

  // 注释：并行拉取状态、持仓与最新决策，任一失败不影响其余数据落地
  // 时间：2026/12/03
  // 作者：郭翰林
  async function refetch(): Promise<void> {
    const seq = ++refetchSeqRef.current;
    const revisionAtStart = dataRevisionRef.current;

    // 注释：判断本次请求结果是否仍然有效（未被更新的请求或更实时的推送超越）
    function isStale(): boolean {
      return seq !== refetchSeqRef.current || dataRevisionRef.current !== revisionAtStart;
    }

    async function fetchStatus() {
      try {
        const res = await NetWorkController.getStrategyStatus();
        if (isStale() || !res?.data) {
          return;
        }
        const status = res.data;
        setData((prev) => ({ ...prev, status, isStatusLoaded: true }));
      } catch (err) {
        console.warn('拉取策略状态异常:', err);
      }
    }

    async function fetchPositions() {
      try {
        const res = await NetWorkController.getCurrentPositions();
        if (isStale()) {
          return;
        }
        const list = res?.data || [];
        setData((prev) => ({
          ...prev,
          positions: list,
          position: list.length > 0 ? list[0] : null,
          isPositionsLoaded: true,
        }));
      } catch (err) {
        console.warn('拉取活动持仓异常:', err);
      }
    }

    async function fetchLatestDecision() {
      try {
        const res = await NetWorkController.getLlmDecisionHistory();
        if (isStale()) {
          return;
        }
        const firstLog = res?.data?.list?.[0];
        if (!firstLog) {
          return;
        }
        const mapped = mapDecisionLog(firstLog);
        setData((prev) => ({
          ...prev,
          latestLlmDecision: mapped.latestLlmDecision || prev.latestLlmDecision,
          llmConfidence: mapped.llmConfidence ?? prev.llmConfidence,
          latestLlmReasoning: mapped.latestLlmReasoning || prev.latestLlmReasoning,
          latestLlmProvider: mapped.latestLlmProvider || prev.latestLlmProvider,
          latestLlmModelName: mapped.latestLlmModelName || prev.latestLlmModelName,
          latestLlmSymbol: mapped.latestLlmSymbol || prev.latestLlmSymbol,
          latestLlmPassed: mapped.latestLlmPassed ?? prev.latestLlmPassed,
          latestLlmRiskWarning: mapped.latestLlmRiskWarning || prev.latestLlmRiskWarning,
          latestLlmTime: mapped.latestLlmTime || prev.latestLlmTime,
        }));
      } catch (err) {
        console.warn('拉取最新大模型决策异常:', err);
      }
    }

    await Promise.allSettled([fetchStatus(), fetchPositions(), fetchLatestDecision()]);
  }

  // 注释：乐观更新本地策略状态
  // 时间：2026/11/23
  // 作者：郭翰林
  function updateStatus(updater: (prev: StrategyStatusResponse | null) => StrategyStatusResponse | null) {
    // 本地状态变更视为更新的一次修订，避免在途的旧 HTTP 快照把它覆盖回去
    dataRevisionRef.current += 1;
    setData((prev) => ({
      ...prev,
      status: updater(prev.status),
      isStatusLoaded: true,
    }));
  }

  useEffect(() => {
    if (!isAuthenticated) {
      if (reconnectTimerRef.current) {
        window.clearTimeout(reconnectTimerRef.current);
        reconnectTimerRef.current = null;
      }
      if (wsRef.current) {
        wsRef.current.close();
        wsRef.current = null;
      }
      setData((prev) => ({ ...prev, isConnected: false }));
      // 退出登录后清空快照缓存，避免下次登录展示上一个会话的数据
      cachedTelemetryState = null;
      return;
    }

    let active = true;
    let wsConnected = false;

    refetch();

    // 注释：WebSocket 断开期间的兜底轮询，避免面板长期停留在旧快照
    const fallbackPollTimer = window.setInterval(() => {
      if (active && !wsConnected) {
        refetch();
      }
    }, FALLBACK_POLL_INTERVAL_MS);

    // 注释：页面重新可见（切回标签页/窗口）时立即补拉一次，避免后台挂起期间数据陈旧
    function handleVisibilityChange() {
      if (active && document.visibilityState === 'visible') {
        refetch();
      }
    }
    document.addEventListener('visibilitychange', handleVisibilityChange);

    function getBaseTelemetryWsUrl(): string {
      if (process.env.NEXT_PUBLIC_WS_URL) {
        return process.env.NEXT_PUBLIC_WS_URL;
      }
      if (typeof window !== 'undefined') {
        const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
        return `${protocol}//${window.location.host}/ws/telemetry`;
      }
      return 'ws://localhost:3300/ws/telemetry';
    }

    function scheduleReconnect() {
      if (!active) {
        return;
      }
      if (reconnectTimerRef.current) {
        window.clearTimeout(reconnectTimerRef.current);
      }
      reconnectTimerRef.current = window.setTimeout(connectWs, WS_CONNECT_RETRY_MS);
    }

    async function connectWs() {
      if (!active) {
        return;
      }
      try {
        const token = await ensureValidAccessToken(false);
        if (!active) {
          return;
        }
        if (!token) {
          // 令牌尚未就绪（如登录态初始化中）时继续重试，保证实时流最终能连上
          scheduleReconnect();
          return;
        }
        const baseWsUrl = getBaseTelemetryWsUrl();
        const separator = baseWsUrl.includes('?') ? '&' : '?';
        const ws = new WebSocket(`${baseWsUrl}${separator}token=${encodeURIComponent(token)}`);
        wsRef.current = ws;

        ws.onopen = function handleWsOpen() {
          if (!active) {
            return;
          }
          wsConnected = true;
          setData((prev) => ({ ...prev, isConnected: true }));
        };

        ws.onmessage = function handleWsMessage(event) {
          if (!active) {
            return;
          }
          try {
            const msg = JSON.parse(event.data);
            if (msg.type !== 'TELEMETRY_TICK') {
              return;
            }
            // 标记收到了更实时的推送，使在途的 HTTP 快照失效
            dataRevisionRef.current += 1;
            applyTelemetryTick(msg);
          } catch (e) {
            console.error('WebSocket 消息解析异常:', e);
          }
        };

        ws.onclose = function handleWsClose() {
          if (!active) {
            return;
          }
          wsConnected = false;
          setData((prev) => ({ ...prev, isConnected: false }));
          scheduleReconnect();
        };

        ws.onerror = function handleWsError() {
          ws.close();
        };
      } catch (e) {
        scheduleReconnect();
      }
    }

    connectWs();

    return function cleanup() {
      active = false;
      wsConnected = false;
      window.clearInterval(fallbackPollTimer);
      document.removeEventListener('visibilitychange', handleVisibilityChange);
      if (reconnectTimerRef.current) {
        window.clearTimeout(reconnectTimerRef.current);
        reconnectTimerRef.current = null;
      }
      if (wsRef.current) {
        wsRef.current.close();
        wsRef.current = null;
      }
    };
  }, [isAuthenticated]);

  // 注释：将 WebSocket 推送的遥测快照合并进本地状态
  // 时间：2026/12/03
  // 作者：郭翰林
  function applyTelemetryTick(msg: any) {
    const incomingPos = msg.position as LivePositionResponse | null;
    const incomingPositions: LivePositionResponse[] = msg.positions || (incomingPos ? [incomingPos] : []);

    setData((prev) => {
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
        isStatusLoaded: true,
        isPositionsLoaded: true,
      };
    });
  }

  return {
    ...data,
    refetch,
    updateStatus,
  };
}
