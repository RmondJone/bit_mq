export interface CodePlanQuotaInfo {
  /**
   * 套餐档位，例如 Pro, Lite, Max
   */
  planLevel?: string;

  /**
   * 5小时额度使用百分比 (0 - 100)
   */
  fiveHourPercentage: number;

  /**
   * 5小时额度总限额 Token
   */
  fiveHourTotal?: number;

  /**
   * 5小时已使用 Token
   */
  fiveHourUsed?: number;

  /**
   * 5小时下次重置时间戳 (毫秒)
   */
  fiveHourNextResetTime?: number;

  /**
   * 5小时重置倒计时字符串，例如 "1h 45m"
   */
  fiveHourResetCountdown?: string;

  /**
   * 周额度使用百分比 (0 - 100)
   */
  weeklyPercentage: number;

  /**
   * 周额度总限额 Token
   */
  weeklyTotal?: number;

  /**
   * 周额度已使用 Token
   */
  weeklyUsed?: number;

  /**
   * 周额度下次重置时间戳 (毫秒)
   */
  weeklyNextResetTime?: number;

  /**
   * 周额度重置倒计时字符串，例如 "3d 12h"
   */
  weeklyResetCountdown?: string;

  /**
   * 额度类型: CODE_PLAN (套餐模式), BALANCE (账户余额模式), UNSUPPORTED
   */
  quotaType?: string;

  /**
   * 账户余额描述 (按量付费用户，例如 "28.50 CNY")
   */
  balanceInfo?: string;

  /**
   * 额度查询是否成功
   */
  querySuccess?: boolean;

  /**
   * 额度查询状态提示
   */
  message?: string;
}

export interface CheckLlmResponse {
  /**
   * 模型是否连通且可用
   */
  available: boolean;

  /**
   * 厂商名称
   */
  provider: string;

  /**
   * 模型名称
   */
  modelName: string;

  /**
   * 实际测试 Base URL
   */
  baseUrl: string;

  /**
   * 握手往返耗时 (毫秒)
   */
  responseTimeMs: number;

  /**
   * 状态或报错描述文本
   */
  message: string;

  /**
   * 是否识别为 Code Plan 套餐
   */
  isCodePlan: boolean;

  /**
   * Code Plan 额度监控详情
   */
  codePlanInfo?: CodePlanQuotaInfo | null;
}
