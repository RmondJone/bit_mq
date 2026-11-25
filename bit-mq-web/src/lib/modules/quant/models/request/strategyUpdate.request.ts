export interface StrategyUpdateRequest {
  targetSymbols?: string;
  leverage?: number;
  isPaperMode?: number;
  maxActivePositions?: number;
  minMarginAmount?: number;
  llmProvider?: string;
  activeExchange?: string;
}
