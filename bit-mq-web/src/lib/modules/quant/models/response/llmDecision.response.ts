export interface LlmDecisionResponse {
  decision: string;
  targetSymbol: string;
  confidence: number;
  suggestedLeverage: number;
  reasoning: string;
  riskWarning: string;
  marketRegime: string;
  primaryProvider?: string;
  secondaryProvider?: string;
  isCrossValidated?: number;
  crossValidationDetail?: string;
  rawResponse?: string;
}

export interface LlmDecisionLogItem {
  id: number;
  provider: string;
  modelName: string;
  symbol: string;
  marketContextJson?: string;
  decision: string;
  confidence: number;
  reasoning: string;
  riskWarning: string;
  passedRiskGuard: number;
  riskInterceptReason?: string;
  llmPrompt?: string;
  llmRawResponse?: string;
  latencyMs: number;
  createTime: string;
}

export interface LlmDecisionLogListResponse {
  list: LlmDecisionLogItem[];
  total: number;
}
