'use client';

import { useRef, useState } from 'react';
import { NetWorkController } from '@/lib/axios/NetWorkController';

export type KillSwitchOutcome =
  | { type: 'closed'; successCount: number; failedCount: number; message: string }
  | { type: 'pending' }
  | { type: 'error'; message: string };

const CONFIRM_INTERVAL_MS = 1500;
const CONFIRM_TIMEOUT_MS = 30000;

// 注释：延时等待指定毫秒
// 时间：2026/12/3
// 作者：郭翰林
function delay(ms: number): Promise<void> {
  return new Promise((resolve) => {
    window.setTimeout(resolve, ms);
  });
}

// 注释：一键急停 Hook，负责快速受理与平仓结果确认轮询
// 时间：2026/12/3
// 作者：郭翰林
export function useKillSwitch() {
  const [isKilling, setIsKilling] = useState(false);
  const runningRef = useRef(false);

  // 注释：轮询策略状态，确认平仓是否结束
  // 时间：2026/12/3
  // 作者：郭翰林
  async function confirmClosingResult(): Promise<KillSwitchOutcome> {
    const deadline = Date.now() + CONFIRM_TIMEOUT_MS;
    let successCount = 0;
    let failedCount = 0;
    let message = '';

    while (Date.now() < deadline) {
      try {
        const res = await NetWorkController.getStrategyStatus();
        const status = res?.data;
        if (status) {
          successCount = status.closingSuccessCount ?? successCount;
          failedCount = status.closingFailedCount ?? failedCount;
          message = status.closingResult || message;
          const closing = status.closingInProgress === true;
          const positionCount = status.activePositionsCount ?? 0;
          if (!closing && positionCount === 0) {
            return { type: 'closed', successCount, failedCount, message };
          }
          if (!closing && failedCount > 0) {
            return { type: 'closed', successCount, failedCount, message };
          }
        }
      } catch (e) {
        // 轮询失败不代表平仓失败，继续下一轮确认
      }
      await delay(CONFIRM_INTERVAL_MS);
    }

    return { type: 'pending' };
  }

  // 注释：读取一次策略状态，判断急停请求是否已被受理
  // 时间：2026/12/3
  // 作者：郭翰林
  async function isRequestAccepted(): Promise<boolean> {
    try {
      const res = await NetWorkController.getStrategyStatus();
      const status = res?.data;
      if (!status) {
        return false;
      }
      if (status.closingInProgress === true) {
        return true;
      }
      return status.strategyStatus === 'STOPPED' && (status.activePositionsCount ?? 0) === 0;
    } catch (e) {
      return false;
    }
  }

  // 注释：执行急停并等待平仓结果确认
  // 时间：2026/12/3
  // 作者：郭翰林
  async function execute(): Promise<KillSwitchOutcome> {
    if (runningRef.current) {
      return { type: 'pending' };
    }
    runningRef.current = true;
    setIsKilling(true);

    try {
      await NetWorkController.killSwitch();
    } catch (e: any) {
      const requestErrorMessage = e?.message || '未知错误';
      const requestTimedOut = e?.isTimeout === true;
      // 超时/网络异常可能已下发成功，继续走确认流程；明确报错则快速核实是否已被受理
      if (!requestTimedOut && !(await isRequestAccepted())) {
        runningRef.current = false;
        setIsKilling(false);
        return { type: 'error', message: requestErrorMessage };
      }
    }

    try {
      return await confirmClosingResult();
    } finally {
      runningRef.current = false;
      setIsKilling(false);
    }
  }

  return { isKilling, execute };
}
