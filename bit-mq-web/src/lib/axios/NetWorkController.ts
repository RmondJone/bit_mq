import { get, post } from './axios';
import { ApiResponse } from './types';
import { StrategyUpdateRequest } from '../modules/quant/models/request/strategyUpdate.request';
import { ClosePositionRequest } from '../modules/quant/models/request/closePosition.request';
import { OrderHistoryRequest } from '../modules/quant/models/request/orderHistory.request';
import { SaveExchangeAccountRequest } from '../modules/quant/models/request/saveExchangeAccount.request';
import { SaveSystemConfigRequest } from '../modules/quant/models/request/saveSystemConfig.request';
import { ResetPaperRequest } from '../modules/quant/models/request/resetPaper.request';
import { CheckLlmRequest } from '../modules/quant/models/request/checkLlm.request';
import { CheckExchangeRequest, SelectExchangeRequest } from '../modules/quant/models/request/checkExchange.request';
import { LlmDecisionPageRequest } from '../modules/quant/models/request/llmDecisionPage.request';

import { StrategyStatusResponse } from '../modules/quant/models/response/strategyStatus.response';
import { LivePositionResponse } from '../modules/quant/models/response/livePosition.response';
import { ExchangeAccountResponse } from '../modules/quant/models/response/exchangeAccount.response';
import { OrderHistoryResponse } from '../modules/quant/models/response/orderHistory.response';
import { SystemConfigListResponse } from '../modules/quant/models/response/systemConfig.response';
import { LlmDecisionResponse, LlmDecisionLogListResponse } from '../modules/quant/models/response/llmDecision.response';
import { LlmDecisionPageResponse } from '../modules/quant/models/response/llmDecisionPage.response';
import { CheckLlmResponse, CodePlanQuotaInfo } from '../modules/quant/models/response/checkLlm.response';
import { CheckExchangeResponse, ExchangeAccountInfo } from '../modules/quant/models/response/checkExchange.response';
import { MarketSymbolResponse } from '../modules/quant/models/response/marketSymbol.response';

export class NetWorkController {

  /// 注释：启动量化策略
  static async startStrategy(): Promise<ApiResponse<void>> {
    return post<void>('/api/strategy/start');
  }

  /// 注释：停止量化策略
  static async stopStrategy(): Promise<ApiResponse<void>> {
    return post<void>('/api/strategy/stop');
  }

  /// 注释：紧急急停 (Kill Switch) 一键全平持仓
  static async killSwitch(): Promise<ApiResponse<void>> {
    return post<void>('/api/strategy/killSwitch');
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
  static async getCurrentPosition(isPaper?: number): Promise<ApiResponse<LivePositionResponse | null>> {
    const url = isPaper !== undefined ? `/api/position/current?isPaper=${isPaper}` : '/api/position/current';
    return get<LivePositionResponse | null>(url);
  }

  /// 注释：获取当前全部活动持仓列表
  static async getCurrentPositions(isPaper?: number): Promise<ApiResponse<LivePositionResponse[]>> {
    const url = isPaper !== undefined ? `/api/position/list?isPaper=${isPaper}` : '/api/position/list';
    return get<LivePositionResponse[]>(url);
  }

  /// 注释：手动平仓指定持仓
  static async closePosition(request: ClosePositionRequest): Promise<ApiResponse<void>> {
    return post<void>('/api/position/close', request);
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

  /// 注释：重置模拟仓资金
  static async resetPaperTrading(request: ResetPaperRequest): Promise<ApiResponse<void>> {
    return post<void>('/api/exchange/resetPaper', request);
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
}
