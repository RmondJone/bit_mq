'use client';

import { useState } from 'react';
import { NetWorkController } from '@/lib/axios/NetWorkController';
import { StrategyStatusResponse } from '@/lib/modules/quant/models/response/strategyStatus.response';
import { useModal } from '@/components/common/ModalContext';

export type StrategyTargetStatus = 'RUNNING' | 'STOPPED';

interface UseStrategyToggleOptions {
  status: StrategyStatusResponse | null;
  onUpdateStatus?: (
    updater: (prev: StrategyStatusResponse | null) => StrategyStatusResponse | null
  ) => void;
  onRefresh?: () => void | Promise<void>;
}

// 切换后回查服务端状态的轮询间隔与最长等待时间
const CONFIRM_POLL_INTERVAL_MS = 600;
const CONFIRM_POLL_TIMEOUT_MS = 6000;

// 注释：延时等待指定毫秒
// 时间：2026/12/03
// 作者：郭翰林
function delay(ms: number): Promise<void> {
  return new Promise((resolve) => {
    window.setTimeout(resolve, ms);
  });
}

// 注释：轮询服务端策略状态，直到与目标状态一致或超时
// 时间：2026/12/03
// 作者：郭翰林
async function pollTargetStatus(target: StrategyTargetStatus): Promise<StrategyStatusResponse | null> {
  const deadline = Date.now() + CONFIRM_POLL_TIMEOUT_MS;

  while (Date.now() < deadline) {
    try {
      const res = await NetWorkController.getStrategyStatus();
      if (res?.code === 200 && res.data?.strategyStatus === target) {
        return res.data;
      }
    } catch (e) {
      // 单次查询失败不代表切换失败，继续下一轮核对
    }
    await delay(CONFIRM_POLL_INTERVAL_MS);
  }
  return null;
}

// 注释：策略启停切换 Hook（乐观更新 + 服务端状态核对，避免按钮回跳与长时间转圈）
// 时间：2026/12/03
// 作者：郭翰林
export function useStrategyToggle({ status, onUpdateStatus, onRefresh }: UseStrategyToggleOptions) {
  const modal = useModal();
  const [pendingTarget, setPendingTarget] = useState<StrategyTargetStatus | null>(null);
  const [isToggling, setIsToggling] = useState(false);

  const serverRunning = status?.strategyStatus === 'RUNNING';
  const isStatusReady = status !== null;
  // 切换请求进行中时以目标状态驱动力学展示，避免被回落数据抢先覆盖
  const displayRunning = pendingTarget ? pendingTarget === 'RUNNING' : serverRunning;

  // 注释：停止且仍有持仓时，必须让用户明确知晓自动托管将被关闭
  // 时间：2026/12/03
  // 作者：郭翰林
  async function confirmStopWithPositions(target: StrategyTargetStatus): Promise<boolean> {
    const activeCount = status?.activePositionsCount ?? 0;
    if (target !== 'STOPPED' || activeCount <= 0) {
      return true;
    }
    return modal.confirm({
      title: '停止量化策略',
      type: 'warning',
      content: `当前仍有 ${activeCount} 笔活动持仓。停止后系统将撤销交易所止盈止损条件单，并停止自动开仓、自动止盈与自动止损，现有仓位需您自行手动管理。`,
      confirmText: '停止并自主管理',
      cancelText: '继续运行',
    });
  }

  // 注释：结束切换挂起态
  // 时间：2026/12/03
  // 作者：郭翰林
  function clearPending() {
    setIsToggling(false);
    setPendingTarget(null);
  }

  // 注释：切换策略启停状态
  // 时间：2026/12/03
  // 作者：郭翰林
  async function handleToggle() {
    if (pendingTarget || !status) {
      return;
    }

    const target: StrategyTargetStatus = serverRunning ? 'STOPPED' : 'RUNNING';
    if (!(await confirmStopWithPositions(target))) {
      return;
    }

    const previousStatus = status;
    setPendingTarget(target);
    setIsToggling(true);
    onUpdateStatus?.((prev) =>
      prev
        ? {
            ...prev,
            strategyStatus: target,
            currentState: target === 'RUNNING' ? 'SCANNING' : 'STOPPED',
            stateDescription: target === 'RUNNING' ? '动量与大模型多币种巡检中' : '策略已暂停/停止',
          }
        : null
    );

    try {
      const res = target === 'RUNNING'
        ? await NetWorkController.startStrategy()
        : await NetWorkController.stopStrategy();

      // 业务异常由后端以非 200 业务码返回，属于明确失败，无需再等待核对
      if (res?.code !== 200) {
        if (previousStatus) {
          onUpdateStatus?.(() => previousStatus);
        }
        clearPending();
        await modal.error('操作失败: ' + (res?.message || '未知错误'), '策略状态切换异常');
        return;
      }

      // 请求已受理：立即结束转圈，保留目标状态展示，再回查服务端确认落地
      setIsToggling(false);
      const confirmed = await pollTargetStatus(target);
      if (confirmed) {
        onUpdateStatus?.(() => confirmed);
      }
    } catch (e: any) {
      // 超时或网络中断时请求可能已执行成功，先核对真实状态再决定是否报错
      setIsToggling(false);
      const verified = await pollTargetStatus(target);
      if (verified) {
        onUpdateStatus?.(() => verified);
      } else {
        if (previousStatus) {
          onUpdateStatus?.(() => previousStatus);
        }
        clearPending();
        await modal.error('操作失败: ' + (e?.message || '未知错误'), '策略状态切换异常');
        return;
      }
    } finally {
      clearPending();
      // 刷新持仓与决策快照，不阻塞按钮状态恢复
      void onRefresh?.();
    }
  }

  return {
    isToggling,
    isPending: pendingTarget !== null,
    isStatusReady,
    displayRunning,
    pendingTarget,
    handleToggle,
  };
}
