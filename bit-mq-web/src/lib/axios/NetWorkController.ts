import { get, post } from './axios';
import { ApiResponse } from './types';
import { StrategyUpdateRequest } from '../modules/quant/models/request/strategyUpdate.request';
import { ClosePositionRequest } from '../modules/quant/models/request/closePosition.request';
import { OrderHistoryRequest } from '../modules/quant/models/request/orderHistory.request';
import { SaveExchangeAccountRequest } from '../modules/quant/models/request/saveExchangeAccount.request';
import { SaveSystemConfigRequest } from '../modules/quant/models/request/saveSystemConfig.request';
import { CheckLlmRequest } from '../modules/quant/models/request/checkLlm.request';
import { CheckExchangeRequest, SelectExchangeRequest } from '../modules/quant/models/request/checkExchange.request';
import { LlmDecisionPageRequest } from '../modules/quant/models/request/llmDecisionPage.request';
import type { AuthSetupRequest } from '../modules/auth/models/request/authSetup.request';
import type { AuthLoginRequest, Auth2FaVerifyRequest } from '../modules/auth/models/request/authLogin.request';
import type { AuthLogoutRequest, AuthRefreshRequest } from '../modules/auth/models/request/authSession.request';
import type { UpdatePasswordRequest } from '../modules/auth/models/request/updatePassword.request';
import type {
  Auth2FaDisableRequest,
  Auth2FaEnableRequest,
  Auth2FaSetupRequest,
} from '../modules/auth/models/request/auth2fa.request';

import type { AuthStatusResponse } from '../modules/auth/models/response/authStatus.response';
import type { AuthLoginResponse, AuthTokenResponse } from '../modules/auth/models/response/authToken.response';
import type { AuthProfileResponse, TotpSetupResponse } from '../modules/auth/models/response/authProfile.response';

import { StrategyStatusResponse } from '../modules/quant/models/response/strategyStatus.response';
import { LivePositionResponse } from '../modules/quant/models/response/livePosition.response';
import { ExchangeAccountResponse } from '../modules/quant/models/response/exchangeAccount.response';
import { OrderHistoryResponse } from '../modules/quant/models/response/orderHistory.response';
import type { CostSummaryResponse } from '../modules/quant/models/response/costSummary.response';
import { SystemConfigListResponse } from '../modules/quant/models/response/systemConfig.response';
import { LlmDecisionResponse, LlmDecisionLogListResponse } from '../modules/quant/models/response/llmDecision.response';
import { LlmDecisionPageResponse } from '../modules/quant/models/response/llmDecisionPage.response';
import { CheckLlmResponse, CodePlanQuotaInfo } from '../modules/quant/models/response/checkLlm.response';
import { CheckExchangeResponse, ExchangeAccountInfo } from '../modules/quant/models/response/checkExchange.response';
import { MarketSymbolResponse } from '../modules/quant/models/response/marketSymbol.response';
import { PositionLlmTraceResponse } from '../modules/quant/models/response/positionLlmTrace.response';
import type { ShadowSummaryResponse } from '../modules/shadow/models/response/shadowSummary.response';
import type { ShadowDecisionListResponse } from '../modules/shadow/models/response/shadowDecision.response';
import type { ShadowDecisionPageRequest } from '../modules/shadow/models/request/shadowDecisionPage.request';
import type { ShadowDecisionPageResponse } from '../modules/shadow/models/response/shadowDecisionPage.response';
import type { ShadowDecisionDetailResponse } from '../modules/shadow/models/response/shadowDecisionDetail.response';

export class NetWorkController {

  /// 注释：策略启停与急停可能涉及交易所撤单/挂单等慢操作，单独放宽超时，避免误判失败
  private static readonly STRATEGY_ACTION_TIMEOUT_MS = 60000;

  /// 注释：手动市价平仓需依次完成下单、撤销止损单与结算对账，单独放宽超时，避免前端提前误判失败
  private static readonly MANUAL_CLOSE_TIMEOUT_MS = 60000;

  /// 注释：启动量化策略
  static async startStrategy(): Promise<ApiResponse<void>> {
    return post<void>('/api/strategy/start', undefined, {
      timeout: NetWorkController.STRATEGY_ACTION_TIMEOUT_MS,
    });
  }

  /// 注释：停止量化策略
  static async stopStrategy(): Promise<ApiResponse<void>> {
    return post<void>('/api/strategy/stop', undefined, {
      timeout: NetWorkController.STRATEGY_ACTION_TIMEOUT_MS,
    });
  }

  /// 注释：紧急急停 (Kill Switch) 一键全平持仓
  static async killSwitch(): Promise<ApiResponse<void>> {
    return post<void>('/api/strategy/killSwitch', undefined, {
      timeout: NetWorkController.STRATEGY_ACTION_TIMEOUT_MS,
    });
  }

  /// 注释：更新策略参数配置
  static async updateStrategyConfig(request: StrategyUpdateRequest): Promise<ApiResponse<void>> {
    return post<void>('/api/strategy/updateConfig', request);
  }

  /// 注释：获取策略综合运行状态
  static async getStrategyStatus(): Promise<ApiResponse<StrategyStatusResponse>> {
    return get<StrategyStatusResponse>('/api/strategy/status');
  }

  /// 注释：获取实时持仓回传数据
  static async getCurrentPosition(): Promise<ApiResponse<LivePositionResponse | null>> {
    return get<LivePositionResponse | null>('/api/position/current');
  }

  /// 注释：获取当前全部活动持仓列表
  static async getCurrentPositions(): Promise<ApiResponse<LivePositionResponse[]>> {
    return get<LivePositionResponse[]>('/api/position/list');
  }

  /// 注释：手动平仓指定持仓
  static async closePosition(request: ClosePositionRequest): Promise<ApiResponse<void>> {
    return post<void>('/api/position/close', request, {
      timeout: NetWorkController.MANUAL_CLOSE_TIMEOUT_MS,
    });
  }

  /// 注释：查询指定持仓开仓时的 LLM 提示词与分析返回内容
  static async getPositionLlmTrace(positionId: number): Promise<ApiResponse<PositionLlmTraceResponse>> {
    return get<PositionLlmTraceResponse>('/api/position/llmTrace', {
      params: { positionId },
    });
  }

  /// 注释：查询历史开仓和平仓订单
  static async getOrderHistory(request: OrderHistoryRequest): Promise<ApiResponse<OrderHistoryResponse>> {
    return post<OrderHistoryResponse>('/api/order/history', request);
  }

  /// 注释：获取交易所凭证列表
  static async getExchangeList(): Promise<ApiResponse<ExchangeAccountResponse[]>> {
    return get<ExchangeAccountResponse[]>('/api/exchange/list');
  }

  /// 注释：保存交易所凭证配置
  static async saveExchangeConfig(request: SaveExchangeAccountRequest): Promise<ApiResponse<void>> {
    return post<void>('/api/exchange/saveConfig', request);
  }

  /// 注释：切换当前唯一激活接入的实盘交易所
  static async selectActiveExchange(request: SelectExchangeRequest): Promise<ApiResponse<void>> {
    return post<void>('/api/exchange/select', request);
  }

  /// 注释：测试交易所 API 连通性并拉取账户余额与用户信息
  static async checkExchangeConfig(request: CheckExchangeRequest): Promise<ApiResponse<CheckExchangeResponse>> {
    return post<CheckExchangeResponse>('/api/exchange/check', request);
  }

  /// 注释：实时查询交易所账户余额与用户信息
  static async checkExchangeAccountInfo(request: CheckExchangeRequest): Promise<ApiResponse<ExchangeAccountInfo>> {
    return post<ExchangeAccountInfo>('/api/exchange/account-info', request);
  }

  /// 注释：获取系统所有动态配置 (脱敏)
  static async getSystemConfigs(): Promise<ApiResponse<SystemConfigListResponse>> {
    return get<SystemConfigListResponse>('/api/config/list');
  }

  /// 注释：保存或更新系统配置
  static async saveSystemConfig(request: SaveSystemConfigRequest): Promise<ApiResponse<void>> {
    return post<void>('/api/config/save', request);
  }

  /// 注释：手动触发大模型决策
  static async evaluateSymbol(request: ClosePositionRequest): Promise<ApiResponse<LlmDecisionResponse>> {
    return post<LlmDecisionResponse>('/api/brain/evaluate', request);
  }

  /// 注释：获取大模型思考日志
  static async getLlmDecisionHistory(): Promise<ApiResponse<LlmDecisionLogListResponse>> {
    return get<LlmDecisionLogListResponse>('/api/brain/history');
  }

  /// 注释：查询交易成本与换手汇总（只统计已平仓订单；days=0 表示全部历史）
  static async getCostSummary(limit = 5000, days = 7): Promise<ApiResponse<CostSummaryResponse>> {
    return get<CostSummaryResponse>('/api/order/cost-summary', { params: { limit, days } });
  }

  /// 注释：获取影子决策汇总统计（真实 LLM 信号的方向收益与新旧门禁对比）
  static async getShadowSummary(limit = 5000): Promise<ApiResponse<ShadowSummaryResponse>> {
    return get<ShadowSummaryResponse>('/api/shadow/summary', { params: { limit } });
  }

  /// 注释：获取最近的影子决策明细（首页面板只取 20 条）
  static async getShadowList(limit = 20): Promise<ApiResponse<ShadowDecisionListResponse>> {
    return get<ShadowDecisionListResponse>('/api/shadow/list', { params: { limit } });
  }

  /// 注释：多条件分页查询影子决策历史（轻量列，不含大文本）
  static async getShadowPage(request: ShadowDecisionPageRequest): Promise<ApiResponse<ShadowDecisionPageResponse>> {
    return post<ShadowDecisionPageResponse>('/api/shadow/page', request);
  }

  /// 注释：查询单条影子决策详情（含完整 prompt/raw/context，按需加载）
  static async getShadowDetail(id: number): Promise<ApiResponse<ShadowDecisionDetailResponse>> {
    return get<ShadowDecisionDetailResponse>('/api/shadow/detail', { params: { id } });
  }

  /// 注释：检测大模型是否可用及查询Code Plan额度
  static async checkLlmConfig(request: CheckLlmRequest): Promise<ApiResponse<CheckLlmResponse>> {
    return post<CheckLlmResponse>('/api/config/check-llm', request);
  }

  /// 注释：单独查询大模型额度与配额使用情况
  static async checkLlmQuota(request: CheckLlmRequest): Promise<ApiResponse<CodePlanQuotaInfo>> {
    return post<CodePlanQuotaInfo>('/api/config/check-quota', request);
  }

  /// 注释：获取全量可交易合约币种列表 (含 NVDAUSDT 等 500+ 合约)
  static async getMarketSymbols(): Promise<ApiResponse<MarketSymbolResponse[]>> {
    return get<MarketSymbolResponse[]>('/api/market/symbols');
  }

  /// 注释：多条件分页查询大模型决策历史
  static async getLlmDecisionHistoryPage(request: LlmDecisionPageRequest): Promise<ApiResponse<LlmDecisionPageResponse>> {
    return post<LlmDecisionPageResponse>('/api/brain/history/page', request);
  }

  /// 注释：查询系统初始化状态与当前登录态
  static async getAuthStatus(): Promise<ApiResponse<AuthStatusResponse>> {
    return get<AuthStatusResponse>('/api/auth/status');
  }

  /// 注释：首次进入强制初始化管理员用户名与密码
  static async setupInitialAuth(request: AuthSetupRequest): Promise<ApiResponse<AuthTokenResponse>> {
    return post<AuthTokenResponse>('/api/auth/setup', request);
  }

  /// 注释：管理员账号密码登录
  static async login(request: AuthLoginRequest): Promise<ApiResponse<AuthLoginResponse>> {
    return post<AuthLoginResponse>('/api/auth/login', request);
  }

  /// 注释：登录二次 2FA 动态码校验
  static async verifyLogin2Fa(request: Auth2FaVerifyRequest): Promise<ApiResponse<AuthTokenResponse>> {
    return post<AuthTokenResponse>('/api/auth/login/2fa', request);
  }

  /// 注释：使用 Refresh Token 滑动续签双令牌
  static async refreshAuthToken(request: AuthRefreshRequest): Promise<ApiResponse<AuthTokenResponse>> {
    return post<AuthTokenResponse>('/api/auth/refresh', request);
  }

  /// 注释：退出登录并吊销会话
  static async logout(request: AuthLogoutRequest): Promise<ApiResponse<void>> {
    return post<void>('/api/auth/logout', request);
  }

  /// 注释：获取当前管理员账户安全资料
  static async getAuthProfile(): Promise<ApiResponse<AuthProfileResponse>> {
    return get<AuthProfileResponse>('/api/auth/profile');
  }

  /// 注释：修改管理员用户名与登录密码
  static async updatePassword(request: UpdatePasswordRequest): Promise<ApiResponse<AuthTokenResponse>> {
    return post<AuthTokenResponse>('/api/auth/password/update', request);
  }

  /// 注释：发起 2FA 绑定并生成密钥与二维码 URI
  static async setup2Fa(request: Auth2FaSetupRequest): Promise<ApiResponse<TotpSetupResponse>> {
    return post<TotpSetupResponse>('/api/auth/2fa/setup', request);
  }

  /// 注释：校验 6 位动态码并正式开启 2FA
  static async enable2Fa(request: Auth2FaEnableRequest): Promise<ApiResponse<void>> {
    return post<void>('/api/auth/2fa/enable', request);
  }

  /// 注释：验证密码与动态码后关闭 2FA
  static async disable2Fa(request: Auth2FaDisableRequest): Promise<ApiResponse<void>> {
    return post<void>('/api/auth/2fa/disable', request);
  }
}
