export interface StrategyUpdateRequest {
  targetSymbols?: string;
  leverage?: number;
  isPaperMode?: number;
  llmProvider?: string;
}
