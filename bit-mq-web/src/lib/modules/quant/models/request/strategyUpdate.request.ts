export interface StrategyUpdateRequest {
  targetSymbols?: string;
  leverage?: number;
  maxActivePositions?: number;
  minMarginAmount?: number;
  hardStopLossPct?: number;
  llmProvider?: string;
  klineTimeframes?: string;
  activeExchange?: string;
}
