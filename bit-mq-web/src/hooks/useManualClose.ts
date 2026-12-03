'use client';

import { useRef, useState } from 'react';
import { NetWorkController } from '@/lib/axios/NetWorkController';

export type ManualCloseOutcome =
  | { type: 'closed' }
  | { type: 'pending'; message: string }
  | { type: 'failed'; message: string };

// 持仓确认轮询间隔与最长等待时间
const CLOSE_CONFIRM_INTERVAL_MS = 1500;
const CLOSE_CONFIRM_TIMEOUT_MS = 30000;
// 首次查询前的等待时间，避免与刚下发的平仓委托抢交易所接口
const CLOSE_CONFIRM_INITIAL_DELAY_MS = 1000;
// 轮询超时后，再给接口请求一点收尾时间以拿到明确结果
const CLOSE_REQUEST_SETTLE_MS = 1000;

// 注释：延时等待指定毫秒
// 时间：2026/12/03
// 作者：郭翰林
function delay(ms: number): Promise<void> {
  return new Promise((resolve) => {
    window.setTimeout(resolve, ms);
  });
}

// 注释：手动市价平仓 Hook
// 1. 点击后立即进入「平仓中」状态，给用户明确反馈；
// 2. 平仓请求与持仓列表轮询确认并行执行，以交易所仓位真正消失为准；
// 3. 请求超时不再误判为平仓失败，而是提示指令已下发、等待成交确认。
// 时间：2026/12/03
// 作者：郭翰林
export function useManualClose() {
  const [closingSymbol, setClosingSymbol] = useState<string | null>(null);
  const closingRef = useRef<string | null>(null);

  // 注释：轮询持仓列表，直到目标币种仓位消失
  // 时间：2026/12/03
  // 作者：郭翰林
  async function waitUntilClosed(symbol: string): Promise<boolean> {
    const deadline = Date.now() + CLOSE_CONFIRM_TIMEOUT_MS;
    await delay(CLOSE_CONFIRM_INITIAL_DELAY_MS);

    while (Date.now() < deadline) {
      try {
        const res = await NetWorkController.getCurrentPositions();
        const list = res?.data || [];
        if (!list.some((item) => item.symbol === symbol)) {
          return true;
        }
      } catch (e) {
        // 轮询失败不代表平仓失败，继续下一轮确认
      }
      await delay(CLOSE_CONFIRM_INTERVAL_MS);
    }
    return false;
  }

  // 注释：执行手动市价平仓并确认最终结果
  // 时间：2026/12/03
  // 作者：郭翰林
  async function closePosition(symbol: string): Promise<ManualCloseOutcome> {
    if (closingRef.current) {
      return { type: 'pending', message: '已有平仓指令正在处理中，请稍候' };
    }
    closingRef.current = symbol;
    setClosingSymbol(symbol);

    const requestState = {
      finished: false,
      ok: false,
      timedOut: false,
      message: '',
    };

    // 注释：后台发起平仓请求，不阻塞持仓轮询确认
    // 时间：2026/12/03
    // 作者：郭翰林
    const requestPromise = (async () => {
      try {
        const res = await NetWorkController.closePosition({ symbol });
        if (res?.code === 200) {
          requestState.ok = true;
        } else {
          requestState.message = res?.message || '交易所未接受平仓委托';
        }
      } catch (e: any) {
        requestState.timedOut = e?.isTimeout === true;
        requestState.message = e?.message || '网络请求失败';
      } finally {
        requestState.finished = true;
      }
    })();

    try {
      const closed = await waitUntilClosed(symbol);
      if (closed) {
        return { type: 'closed' };
      }

      await Promise.race([requestPromise, delay(CLOSE_REQUEST_SETTLE_MS)]);

      // 明确业务失败（非超时/网络异常）才提示失败，超时一律按处理中对待
      if (requestState.finished && !requestState.ok && !requestState.timedOut) {
        return { type: 'failed', message: requestState.message || '未知错误' };
      }
      return { type: 'pending', message: requestState.message };
    } finally {
      closingRef.current = null;
      setClosingSymbol(null);
    }
  }

  return {
    closingSymbol,
    isClosing: closingSymbol !== null,
    closePosition,
  };
}
